package com.example.arthva

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AuthStep { Base, SignupCode, Forgot, RecoveryCode, Reset, Unlock, Changed, Retry }

class ProfileViewModel(app: Application) : AndroidViewModel(app) {
    var profile by mutableStateOf<FinancialProfile?>(null)
        private set
    var stage by mutableStateOf(Stage.Occupation)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var repository: ProfileRepository? = null

    private var store: TransactionStore? = null
    private var observation: Job? = null
    private val _transactions = MutableStateFlow<List<Payment>>(emptyList())
    val transactions = _transactions.asStateFlow()
    val owner get() = checkNotNull(store).owner

    private val auth = SupabaseAuth(app)
    private var active: AuthSession? = null
    private var recovery: AuthSession? = null
    private var renewal: Job? = null
    var step by mutableStateOf(AuthStep.Base)
        private set
    var address by mutableStateOf("")
        private set
    var resendAt by mutableLongStateOf(0L)
        private set
    var restoring by mutableStateOf(true)
        private set

    var aiSettings by mutableStateOf(AiSettings())
        private set
    var aiBrief by mutableStateOf<CachedBrief?>(null)
        private set
    var aiBriefBusy by mutableStateOf(false)
        private set
    var aiCategorizeStatus by mutableStateOf<String?>(null)
        private set
    var aiCategorizeBusy by mutableStateOf(false)
        private set
    var testingProvider by mutableStateOf<AiProvider?>(null)
        private set
    var providerTests by mutableStateOf<Map<AiProvider, ProviderTestResult>>(emptyMap())
        private set
    var chatMessages by mutableStateOf<List<ArthuMessage>>(emptyList())
        private set
    var chatBusy by mutableStateOf(false)
        private set


    fun clearError() { error = null }

    private fun perform(task: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try { task() }
            catch (failure: AuthError) {
                error = if (failure.code == "network") "Couldn’t reach ArthVa. Check your connection and try again."
                    else authMessage(failure.code)
            }
            catch (failure: AccountError) { error = failure.message }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { error = "Couldn’t access your local profile. Please try again." }
            finally { busy = false }
        }
    }

    private fun cooldown() {
        resendAt = android.os.SystemClock.elapsedRealtime() + 60_000L
    }

    fun authenticate(email: String, password: String, name: String?) = perform {
        address = email.trim().lowercase()
        if (name != null) {
            auth.register(address, password, name.trim())
            cooldown()
            step = AuthStep.SignupCode
        } else {
            val session = try { auth.login(address, password) } catch (e: AuthError) {
                if (e.code != "email_not_confirmed") throw e
                step = AuthStep.SignupCode
                error = "Verify your email to continue. Use the latest signup code or request another."
                return@perform
            }
            enter(session)
        }
    }

    fun forgot(email: String) {
        if (busy) return
        val input = email.trim()
        if (android.util.Patterns.EMAIL_ADDRESS.matcher(input).matches()) {
            recover(input)
        } else {
            address = input
            step = AuthStep.Forgot
        }
    }

    private var resetRecipient = ""
    private var resetDeadline = 0L

    fun recover(email: String) = perform {
        address = email.trim().lowercase()
        if (address == resetRecipient && android.os.SystemClock.elapsedRealtime() < resetDeadline) {
            resendAt = resetDeadline
        } else {
            auth.send(address, true)
            cooldown()
            resetRecipient = address
            resetDeadline = resendAt
        }
        step = AuthStep.RecoveryCode
    }

    fun resend() = perform {
        if (android.os.SystemClock.elapsedRealtime() < resendAt) return@perform
        val reset = step == AuthStep.RecoveryCode
        auth.send(address, reset)
        cooldown()
        if (reset) resetDeadline = resendAt
    }

    fun verify(code: String) = perform {
        val reset = step == AuthStep.RecoveryCode
        val verified = auth.verify(address, code, reset)
        if (reset) {
            // Recovery credentials stay in memory and never open a financial profile.
            recovery = verified
            step = AuthStep.Reset
        } else enter(verified)
    }

    fun resetPassword(password: String) = perform {
        val token = checkNotNull(recovery)
        try { auth.updatePassword(token, password) } catch (e: AuthError) {
            if (e.code in listOf("401", "403", "bad_jwt", "session_not_found")) {
                recovery = null
                step = AuthStep.Forgot
                throw AccountError("Reset access expired. Request a new code.")
            }
            throw e
        }
        recovery = null
        resetDeadline = 0L
        // Finish global revocation before allowing a new password login.
        try { auth.revoke(token, all = true) } catch (_: AuthError) {
            error = "Password updated. Couldn’t confirm sign-out on other devices."
        }
        step = AuthStep.Changed
    }

    private fun revoke(token: AuthSession) {
        viewModelScope.launch {
            try { auth.revoke(token) } catch (_: AuthError) {
                // Local credentials have already been removed. Remote revocation requires connectivity.
            }
        }
    }

    fun cancelAuth() {
        if (busy) return
        recovery?.let { revoke(it) }
        recovery = null
        when (step) {
            AuthStep.Unlock, AuthStep.Retry -> logout()
            AuthStep.RecoveryCode, AuthStep.Reset -> step = AuthStep.Forgot
            else -> step = AuthStep.Base
        }
    }

    fun restore() = perform {
        try {
            val token = withContext(Dispatchers.IO) { auth.load() } ?: return@perform
            resume(token)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            if (step != AuthStep.Base || (e is AuthError && e.code == "session_expired")) throw e
            step = AuthStep.Retry
            throw e
        } finally { restoring = false }
    }

    private val expiredCodes = setOf("refresh_token_not_found", "refresh_token_already_used",
        "session_not_found", "session_expired", "invalid_grant", "email_not_confirmed", "401", "403", "400")

    init { restore() }

    private suspend fun resume(token: AuthSession) {
        val session = if (token.expires > System.currentTimeMillis() / 1000 + 60) token else {
            try { auth.refresh(token) } catch (e: AuthError) {
                if (e.code in expiredCodes) {
                    clearSession()
                    throw AuthError("session_expired")
                }
                step = AuthStep.Retry
                throw e
            }
        }
        enter(session)
    }

    private suspend fun enter(session: AuthSession) {
        withContext(Dispatchers.IO) { auth.remember(session) }
        active = session
        address = session.email
        scheduleRenewal(session)
        try {
            val repo = ProfileRepository(getApplication(), session.uid, session.email)
            if (repo.needsUnlock()) step = AuthStep.Unlock else openProfile(repo, null)
        } catch (e: Exception) {
            step = AuthStep.Retry
            throw e
        }
    }

    private fun scheduleRenewal(token: AuthSession) {
        renewal?.cancel()
        renewal = viewModelScope.launch {
            kotlinx.coroutines.delay((token.expires * 1000 - System.currentTimeMillis() - 45000).coerceAtLeast(1000))
            while (busy) kotlinx.coroutines.delay(250)
            if (active !== token) return@launch
            perform {
                try {
                    val fresh = auth.refresh(token)
                    withContext(Dispatchers.IO) { auth.remember(fresh) }
                    active = fresh
                    scheduleRenewal(fresh)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    if (e is AuthError && e.code in expiredCodes) {
                        clearSession()
                        throw AuthError("session_expired")
                    }
                    lockProfile()
                    step = AuthStep.Retry
                    throw e
                }
            }
        }
    }

    fun unlock(password: String?) = perform {
        val token = checkNotNull(active)
        openProfile(ProfileRepository(getApplication(), token.uid, token.email), password)
    }

    private suspend fun openProfile(repo: ProfileRepository, oldPassword: String?) {
        val db = TransactionStore(TransactionDatabase.get(getApplication()), repo.owner)
        val initial = withContext(Dispatchers.IO) { repo.open(checkNotNull(active).name, db, oldPassword) }
        bindTransactions(db)
        repository = repo
        val app = getApplication<Application>()
        aiSettings = withContext(Dispatchers.IO) { AiSettingsStore.load(app, db.owner) }
        aiBrief = withContext(Dispatchers.IO) { BriefCache.load(app, db.owner) }
        withContext(Dispatchers.IO) { MerchantMemory.load(app, db.owner) }
        chatMessages = emptyList()
        providerTests = emptyMap()
        aiCategorizeStatus = null
        CaptureRoute.login(app, db.owner)
        stage = initial.resumeAt
        profile = initial
        step = AuthStep.Base
    }

    var refreshing by mutableStateOf(false)
        private set

    fun refreshLedger() {
        val db = store ?: return
        if (refreshing || busy) return
        refreshing = true
        viewModelScope.launch {
            val started = android.os.SystemClock.elapsedRealtime()
            try {
                PaymentNotificationService.rescan(getApplication())
                val rows = db.snapshot()
                if (store === db) observeRows(db, rows)
                val remaining = 350L - (android.os.SystemClock.elapsedRealtime() - started)
                if (remaining > 0) kotlinx.coroutines.delay(remaining)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (store === db) error = "Couldn’t refresh activity. Pull down to retry."
            } finally { refreshing = false }
        }
    }

    internal suspend fun bindTransactions(db: TransactionStore) {
        observeRows(db, db.snapshot())
    }

    private fun observeRows(db: TransactionStore, rows: List<Payment>) {
        observation?.cancel()
        this.store = db
        _transactions.value = rows
        observation = viewModelScope.launch {
            db.observe().catch {
                error = "Couldn’t refresh your transactions. Please log in again."
            }.collect { if (this@ProfileViewModel.store === db) _transactions.value = it }
        }
    }

    fun advance(changes: FinancialProfile, previousBalance: Long?) {
        val editing = changes.completed
        val target = if (editing) Stage.Profile else Stage.entries[stage.ordinal + 1]
        val original = profile ?: return
        val reconcile = stage == Stage.Money && previousBalance != changes.balance
        val updated = changes.copy(
            resumeAt = if (editing) Stage.Dashboard else target,
            ledger = emptyList(),
            balance = if (reconcile) changes.balance else original.balance,
            balanceSince = if (reconcile) System.currentTimeMillis() else original.balanceSince
        )
        perform {
            withContext(Dispatchers.IO) { checkNotNull(repository).save(updated) }
            profile = updated
            stage = target
        }
    }

    fun write(payment: Payment, editing: Boolean, done: () -> Unit) {
        val db = store ?: return
        perform {
            if (editing) db.edit(payment) else db.add(payment)
            if (editing && !payment.credit) {
                withContext(Dispatchers.IO) {
                    MerchantMemory.remember(getApplication(), db.owner, payment.label, payment.category)
                }
            }
            done()
        }
    }

    fun saveAiSettings(updated: AiSettings) {
        val db = store ?: return
        aiSettings = updated
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { AiSettingsStore.save(getApplication(), db.owner, updated) }
        }
    }

    fun testAiProvider(provider: AiProvider, key: String, model: String) {
        if (testingProvider != null) return
        testingProvider = provider
        viewModelScope.launch {
            try {
                val res = ArthuLlmClient.testConnection(provider, key, model)
                providerTests = providerTests + (provider to res)
            } finally {
                testingProvider = null
            }
        }
    }

    fun clearChat() {
        chatMessages = emptyList()
    }

    fun askArthu(engine: FinanceEngine, question: String) {
        val trimmed = question.trim()
        if (trimmed.isEmpty() || chatBusy) return
        val prior = chatMessages
        val userMsg = ArthuMessage(fromUser = true, text = trimmed)
        chatMessages = prior + userMsg
        chatBusy = true
        viewModelScope.launch {
            try {
                val reply = ArthuLlmClient.chat(aiSettings, engine, prior, trimmed)
                chatMessages = chatMessages + ArthuMessage(
                    fromUser = false,
                    text = reply.text,
                    providerBadge = reply.providerBadge,
                    toolsUsed = reply.toolsUsed,
                    suggestSimulator = reply.suggestSimulator
                )
            } catch (_: Exception) {
                chatMessages = chatMessages + ArthuMessage(
                    fromUser = false,
                    text = engine.answer(trimmed),
                    providerBadge = "Offline fallback"
                )
            } finally {
                chatBusy = false
            }
        }
    }

    fun refreshAiBrief(engine: FinanceEngine) {
        val db = store ?: return
        if (aiBriefBusy || !aiSettings.isReady()) return
        aiBriefBusy = true
        viewModelScope.launch {
            try {
                val brief = ArthuLlmClient.generateBrief(aiSettings, engine)
                if (brief != null && store === db) {
                    aiBrief = brief
                    withContext(Dispatchers.IO) { BriefCache.save(getApplication(), db.owner, brief) }
                } else {
                    error = "Couldn’t generate AI brief right now. Check your API key in Profile → ArthVa Intelligence."
                }
            } finally {
                aiBriefBusy = false
            }
        }
    }

    fun categorizeUnknownMerchants() {
        val db = store ?: return
        if (aiCategorizeBusy || !aiSettings.isReady()) return
        val unknowns = _transactions.value
            .filter { !it.credit && it.category == Category.Other && it.review.isEmpty() }
            .map { it.label }
            .distinct()
        if (unknowns.isEmpty()) {
            aiCategorizeStatus = "All expenses are already categorized."
            return
        }
        aiCategorizeBusy = true
        aiCategorizeStatus = null
        viewModelScope.launch {
            try {
                val result = ArthuLlmClient.classifyMerchants(aiSettings, unknowns)
                if (result == null || store !== db) {
                    aiCategorizeStatus = "Couldn’t classify merchants right now. Check your API key."
                    return@launch
                }
                val (providerName, mapping) = result
                val updatedCount = db.applyMerchantCategories(mapping)
                withContext(Dispatchers.IO) {
                    MerchantMemory.rememberAll(getApplication(), db.owner, mapping)
                }
                aiCategorizeStatus = "Categorized $updatedCount transaction${if (updatedCount == 1) "" else "s"} using $providerName."
            } finally {
                aiCategorizeBusy = false
            }
        }
    }

    fun seedDemoData() {
        val db = store ?: return
        val original = profile ?: return
        perform {
            val today = java.time.LocalDate.now()
            val zone = java.time.ZoneId.systemDefault()
            val now = System.currentTimeMillis()
            fun demoRow(daysAgo: Long, label: String, amountPaise: Long, cat: Category, tag: String): Payment {
                val d = today.minusDays(daysAgo)
                val ts = d.atTime(13, 15).atZone(zone).toInstant().toEpochMilli()
                return Payment(
                    date = d,
                    label = label,
                    amount = amountPaise,
                    category = cat,
                    id = "demo-$tag-$daysAgo",
                    recordedAt = now - 10_000L,
                    adjusted = false,
                    reference = "DEMO${daysAgo}${tag.hashCode().let { kotlin.math.abs(it) % 9999 }}",
                    evidence = mapOf("Demo Statement" to "demo-$tag-$daysAgo"),
                    receivedAt = ts,
                    parsedTime = ts
                )
            }
            val entries = buildList {
                // Monthly salary (3 cycles)
                listOf(65L, 35L, 5L).forEach { add(demoRow(it, "Acme Corp Salary", 5200000L, Category.Income, "sal")) }
                // Monthly rent
                listOf(63L, 33L, 3L).forEach { add(demoRow(it, "Greenwood Rent", -1400000L, Category.Home, "rent")) }
                // Broadband bill
                listOf(60L, 30L, 2L).forEach { add(demoRow(it, "Airtel Broadband", -99900L, Category.Bills, "wifi")) }
                // Netflix price hike (₹499 -> ₹499 -> ₹649)
                add(demoRow(62L, "Netflix", -49900L, Category.Leisure, "nf"))
                add(demoRow(32L, "Netflix", -49900L, Category.Leisure, "nf"))
                add(demoRow(2L, "Netflix", -64900L, Category.Leisure, "nf"))
                // Regular groceries & travel
                for (d in 6L..84L step 7L) {
                    add(demoRow(d, "Blinkit", -68000L - (d % 3) * 9000L, Category.Grocery, "blk"))
                    add(demoRow(d + 2, "Uber Ride", -26000L - (d % 4) * 4500L, Category.Travel, "ubr"))
                }
                // Swiggy weekend spike in last 30 days
                listOf(55L, 48L, 41L).forEach { add(demoRow(it, "Swiggy", -39000L, Category.Food, "swg")) }
                listOf(22L, 18L, 14L, 11L, 8L, 5L, 2L, 1L).forEachIndexed { idx, d ->
                    add(demoRow(d, "Swiggy", -68000L - idx * 4500L, Category.Food, "swg2-$idx"))
                }
                // Small-payment leakage under ₹200 in last 7 days
                listOf(0L, 1L, 2L, 3L, 4L, 5L, 6L).forEachIndexed { idx, d ->
                    add(demoRow(d, "Tapri Chai", -6000L - (idx % 3) * 2500L, Category.Food, "chai-$idx"))
                }
                // Uncategorized merchants (ideal for AI batch categorization!)
                add(demoRow(4L, "Nykaa Fashion", -185000L, Category.Other, "unk1"))
                add(demoRow(9L, "Cult Fit Studio", -150000L, Category.Other, "unk2"))
                add(demoRow(12L, "Zudio Apparel", -129900L, Category.Other, "unk3"))
                add(demoRow(15L, "1mg Diagnostics", -89000L, Category.Other, "unk4"))
                // One unusually large expense
                add(demoRow(7L, "Croma Electronics", -749900L, Category.Shopping, "big1"))
            }
            db.seedDemo(entries)
            val updated = original.copy(
                ledger = emptyList(),
                income = 5200000L,
                expenses = 1600000L,
                commitments = 1564800L,
                balance = 4250000L,
                balanceSince = now,
                resumeAt = Stage.Dashboard
            )
            withContext(Dispatchers.IO) { checkNotNull(repository).save(updated) }
            profile = updated
            stage = Stage.Dashboard
        }
    }

    fun importStatement(entries: List<Payment>, newBalance: Long?, done: (Int) -> Unit) {
        val db = store ?: return
        val original = profile ?: return
        perform {
            val now = System.currentTimeMillis()
            val prepared = entries.map { item ->
                item.copy(
                    recordedAt = if (newBalance != null) now else now + 1L,
                    adjusted = if (newBalance != null) false else item.adjusted
                )
            }
            val added = db.importStatement(prepared)
            val overrides = prepared.filter { !it.credit && it.category != Category.Other && it.category != Category.classify(it.label, false) }
                .associate { it.label to it.category }
            if (overrides.isNotEmpty()) {
                withContext(Dispatchers.IO) { MerchantMemory.rememberAll(getApplication(), db.owner, overrides) }
            }
            if (newBalance != null) {
                val updated = original.copy(
                    ledger = emptyList(),
                    balance = newBalance,
                    balanceSince = now
                )
                withContext(Dispatchers.IO) { checkNotNull(repository).save(updated) }
                profile = updated
            }
            done(added)
        }
    }

    fun resolve(id: String, target: String?, done: () -> Unit) {
        val db = store ?: return
        perform { db.resolve(id, target); done() }
    }

    fun delete(payment: Payment, done: () -> Unit) {
        val db = store ?: return
        perform {
            db.remove(payment.id)
            done()
        }
    }

    fun navigate(target: Stage) {
        if (!busy) stage = target
    }

    fun back() {
        if (busy) return
        when {
            stage == Stage.Profile -> navigate(Stage.Dashboard)
            profile?.completed == true && stage != Stage.Dashboard -> navigate(Stage.Profile)
            stage == Stage.Occupation || stage == Stage.Dashboard -> logout()
            else -> navigate(Stage.entries[stage.ordinal - 1])
        }
    }

    fun logout() {
        if (busy) return
        val token = active
        clearSession()
        token?.let { revoke(it) }
    }

    private fun clearSession() {
        lockProfile()
        auth.clear()
        step = AuthStep.Base
        address = ""
    }

    private fun lockProfile() {
        renewal?.cancel()
        active = null
        CaptureRoute.logout(getApplication())
        observation?.cancel()
        store?.let { MerchantMemory.evict(it.owner) }
        store = null
        _transactions.value = emptyList()
        aiSettings = AiSettings()
        aiBrief = null
        chatMessages = emptyList()
        providerTests = emptyMap()
        aiCategorizeStatus = null
        repository = null
        profile = null
    }
}
