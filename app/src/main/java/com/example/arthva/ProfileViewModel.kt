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
        CaptureRoute.login(getApplication(), db.owner)
        stage = initial.resumeAt
        profile = initial
        step = AuthStep.Base
    }

    internal suspend fun bindTransactions(db: TransactionStore) {
        val rows = db.snapshot()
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
            done()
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
        store = null
        _transactions.value = emptyList()
        repository = null
        profile = null
    }
}
