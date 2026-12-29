package com.example.arthva

import android.Manifest
import androidx.core.content.edit
import android.app.Notification
import android.app.NotificationManager
import android.content.*
import android.content.pm.PackageManager
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

// The device permissions are global. Per-channel ownership prevents silently assigning a
// previous user's alerts to a second account on the same device.
object CaptureRoute {
    fun needsAppSelection(context: Context, owner: String) =
        active(context, APPS) == owner && approved(context, owner).isEmpty() && allowed(context, APPS)

    fun reconnect(context: Context) {
        val owner = active(context, APPS) ?: return
        if (!listenerConnected.value && approved(context, owner).isNotEmpty() && allowed(context, APPS)) {
            runCatching {
                NotificationListenerService.requestRebind(ComponentName(context, PaymentNotificationService::class.java))
            }
        }
    }

    const val CONTACTS = "contacts"
    // Discover additional installed UPI handlers without querying unrelated packages.
    fun paymentApps(context: Context): Map<String, String> {
        val manager = context.packageManager
        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("upi://pay"))
        val handlers = manager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .filter { it.activityInfo.exported }
            .associate { it.activityInfo.packageName to it.loadLabel(manager).toString().take(48) }
        return TransactionParser.apps + (handlers - TransactionParser.apps.keys)
    }
    fun approved(context: Context, owner: String) =
        prefs(context).getStringSet("apps.$owner", emptySet()).orEmpty()
    fun configure(context: Context, owner: String, packages: Set<String>) {
        val current = approved(context, owner)
        prefs(context).edit(commit = true) {
            putStringSet("apps.$owner", packages.toSet())
            packages.forEach { if (it !in current || active(context, APPS) != owner)
                putLong("since.$owner.$it", System.currentTimeMillis()) }
            if (packages.isEmpty()) {
                if (active(context, APPS) == owner) remove(APPS)
            } else putString(APPS, owner)
        }
        reconnect(context)
    }
    fun since(context: Context, owner: String, pkg: String) = maxOf(
        prefs(context).getLong("since.$owner.$pkg", 0L), prefs(context).getLong("signedIn", 0L))
    const val SMS = "sms"
    const val APPS = "notifications"
    private fun prefs(context: Context) = context.getSharedPreferences("private_capture", Context.MODE_PRIVATE)
    fun migrate(context: Context, previous: String, owner: String) {
        val settings = prefs(context)
        settings.edit(commit = true) {
            for (channel in listOf(SMS, APPS, CONTACTS)) {
                if (settings.getString(channel, null) == previous) putString(channel, owner)
            }
            putStringSet("apps.$owner", approved(context, previous))
        }
    }
    fun login(context: Context, owner: String) {
        val settings = prefs(context)
        val changed = settings.getString("session", null) != owner
        settings.edit {
            putString("session", owner)
            if (changed) putLong("signedIn", System.currentTimeMillis())
        }
        reconnect(context)
    }
    fun logout(context: Context) {
        prefs(context).edit(commit = true) { remove("session") }
        NotificationTrace.clear(context)
    }
    fun select(context: Context, channel: String, owner: String) {
        prefs(context).edit { putString(channel, owner) }
    }
    fun disable(context: Context, channel: String, owner: String) {
        if (active(context, channel) == owner) prefs(context).edit { remove(channel) }
    }
    fun active(context: Context, channel: String): String? {
        val settings = prefs(context)
        return settings.getString("session", null)?.takeIf { it.length == 36 && settings.getString(channel, null) == it }
    }
    fun allowed(context: Context, channel: String) = when (channel) {
        CONTACTS -> context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        SMS -> context.checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
        APPS -> context.getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(context, PaymentNotificationService::class.java))
        else -> false
    }
}

private val captureScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
private suspend fun capture(context: Context, channel: String, owner: String, event: Payment?, pkg: String? = null): String {
    if (event == null || CaptureRoute.active(context, channel) != owner || !CaptureRoute.allowed(context, channel)) return "Access changed"
    if (pkg != null && pkg !in CaptureRoute.approved(context, owner)) return "App disabled"
    val contactMatched = matchContact(context, owner, event)
    val classified = if (!contactMatched.credit && contactMatched.category == Category.Other) {
        contactMatched.copy(category = MerchantMemory.classify(context, owner, contactMatched.label, false))
    } else contactMatched
    return if (CaptureRoute.active(context, channel) == owner && CaptureRoute.allowed(context, channel) &&
        (pkg == null || pkg in CaptureRoute.approved(context, owner)))
        TransactionStore(TransactionDatabase.get(context), owner).ingest(classified)
    else "Tracking disabled"
}

internal fun parseSmsIntent(intent: Intent): Payment? {
    if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return null
    val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return null
    val first = parts.firstOrNull() ?: return null
    val sender = first.originatingAddress ?: return null
    if (TransactionParser.bank(sender) == null || parts.any { it.originatingAddress != sender }) return null
    val text = parts.joinToString("") { it.messageBody.orEmpty() }
    val timestamp = first.timestampMillis.takeIf { it > 0 } ?: System.currentTimeMillis()
    return TransactionParser.sms(sender, text, timestamp)
}

class BankingSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val owner = CaptureRoute.active(context, CaptureRoute.SMS) ?: return
        if (!CaptureRoute.allowed(context, CaptureRoute.SMS)) return
        val pending = goAsync()
        val app = context.applicationContext
        captureScope.launch {
            try {
                capture(app, CaptureRoute.SMS, owner, parseSmsIntent(intent))
            } catch (_: Exception) {
                // Discard malformed alerts. Never log the message or exception payload.
            } finally { pending.finish() }
        }
    }
}

internal fun isSystemRedacted(text: String): Boolean {
    val clean = text.replace(Regex("""\p{Cf}"""), "").trim()
    if (clean.isEmpty()) return false
    val systemText = runCatching {
        val res = android.content.res.Resources.getSystem()
        val id = res.getIdentifier("redacted_notification_message", "string", "android")
        if (id != 0) res.getString(id) else null
    }.getOrNull()
    return (systemText != null && systemText.isNotBlank() && clean.contains(systemText, ignoreCase = true)) ||
        clean.contains("Sensitive notification content hidden", ignoreCase = true) ||
        clean.contains("Contents hidden", ignoreCase = true)
}

internal fun parseNotification(pkg: String, notification: Notification, time: Long, key: String,
                               verifiedHandler: Boolean = false,
                               onRedacted: () -> Unit = {},
                               report: (String) -> Unit = {}): Payment? {
    if ((!verifiedHandler && !TransactionParser.supported(pkg)) || notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
    val extras = notification.extras ?: return null
    fun field(name: String) = extras.getCharSequence(name)?.toString()?.trim().orEmpty()
    val title = field(Notification.EXTRA_TITLE)
    val bigTitle = field(Notification.EXTRA_TITLE_BIG)
    val expanded = field(Notification.EXTRA_BIG_TEXT)
    val ordinary = field(Notification.EXTRA_TEXT)
    val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        ?.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
        ?.joinToString(" ").orEmpty()
    val lastMessage = androidx.core.os.BundleCompat.getParcelableArray(
        extras, Notification.EXTRA_MESSAGES, android.os.Bundle::class.java
    )?.filterIsInstance<android.os.Bundle>()?.lastOrNull()
    val messageText = lastMessage?.getCharSequence("text")?.toString()?.trim().orEmpty()
    val messageSender = lastMessage?.let { bundle ->
        bundle.getCharSequence("sender")?.toString()?.trim()?.takeIf(String::isNotEmpty)
            ?: androidx.core.os.BundleCompat.getParcelable(bundle, "sender_person", android.app.Person::class.java)
                ?.name?.toString()?.trim()?.takeIf(String::isNotEmpty)
    }.orEmpty()
    val messages = listOf(messageSender, messageText)
        .filter { it.isNotBlank() }
        .distinct()
        .joinToString(" ")
        .trim()
    val conversationTitle = field(Notification.EXTRA_CONVERSATION_TITLE)
    val sub = field(Notification.EXTRA_SUB_TEXT)
    val summary = field(Notification.EXTRA_SUMMARY_TEXT)
    val info = field(Notification.EXTRA_INFO_TEXT)
    val ticker = notification.tickerText?.toString()?.trim().orEmpty()
    val effectiveTitle = when {
        bigTitle.isNotBlank() && (title.isBlank() || bigTitle.contains(title, ignoreCase = true)) -> bigTitle
        title.isNotBlank() && bigTitle.isNotBlank() && !title.contains(bigTitle, ignoreCase = true) -> "$title $bigTitle"
        else -> title.ifBlank { bigTitle }
    }
    val showOrdinary = ordinary.isNotBlank() && !(expanded.isNotBlank() && expanded != ordinary &&
        (ordinary.endsWith("…") || ordinary.endsWith("...") || expanded.contains(ordinary, ignoreCase = true)))
    val parts = linkedMapOf("title" to title, "bigTitle" to bigTitle, "bigText" to expanded,
        "text" to ordinary, "lines" to lines, "message" to messages,
        "conversation" to conversationTitle, "subText" to sub,
        "summary" to summary, "info" to info, "ticker" to ticker)
    val ordered = listOfNotNull(
        effectiveTitle.takeIf { it.isNotBlank() },
        expanded.takeIf { it.isNotBlank() },
        ordinary.takeIf { showOrdinary },
        lines.takeIf { it.isNotBlank() },
        messages.takeIf { it.isNotBlank() },
        conversationTitle.takeIf { it.isNotBlank() },
        sub.takeIf { it.isNotBlank() },
        summary.takeIf { it.isNotBlank() },
        info.takeIf { it.isNotBlank() },
        ticker.takeIf { it.isNotBlank() }
    ).distinct()
    val text = ordered.joinToString(" ").trim()
    if (Regex("""(?i)\b(?:o[\s.-]?t[\s.-]?p|one[- ]?time|verification code|passcode|password|(?:upi|atm|login)\s*pin|mpin|auth(?:entication)? code|cvv)\b""")
            .containsMatchIn(text.replace(Regex("""\p{Cf}"""), ""))) return null
    val fields = parts.filterValues { it.isNotBlank() }.keys.joinToString()
    val redacted = isSystemRedacted(text)
    if (redacted) {
        onRedacted()
        report("$fields · Redacted by Android (sensitive content hidden)")
        return null
    }
    val bodyCandidates = listOfNotNull(
        expanded.takeIf { it.isNotBlank() },
        ordinary.takeIf { showOrdinary },
        messages.takeIf { it.isNotBlank() },
        ticker.takeIf { it.isNotBlank() },
        effectiveTitle.takeIf { it.isNotBlank() }
    ).distinct()
    val payment = if (TransactionParser.rejected(text) || NotificationFields.isIgnored(text)) null else {
        TransactionParser.notification(pkg, text, time, key, approvedHandler = verifiedHandler)
            ?: bodyCandidates.firstNotNullOfOrNull { candidate ->
                TransactionParser.notification(pkg, candidate, time, key, fullContext = text, approvedHandler = verifiedHandler)
            }
    }?.let { parsed ->
        val fallbackLabel = listOf(title, bigTitle, conversationTitle, messageSender)
            .firstNotNullOfOrNull { TransactionParser.cleanCounterparty(it) }
        if (parsed.genericLabel && fallbackLabel != null)
            parsed.copy(label = fallbackLabel, category = Category.classify(fallbackLabel, parsed.credit))
        else parsed
    }
    val hasCustomLayout = fields.isEmpty() &&
        (@Suppress("DEPRECATION") (notification.contentView != null || notification.bigContentView != null))
    val reason = when {
        payment != null -> if (payment.amount > 0) "Parsed credit" else "Parsed debit"
        hasCustomLayout -> "Custom layout (no readable text extras)"
        fields.isEmpty() -> "No readable fields"
        TransactionParser.rejected(text) || NotificationFields.isIgnored(text) -> TransactionParser.rejectionReason(text)
        !Regex("""(?i)₹|₨|rs\.?|inr|rupees""").containsMatchIn(text) -> "Missing currency"
        else -> "No confirmed payment or incomplete amount"
    }
    report("${fields.ifEmpty { "none" }} · $reason")
    return payment
}

internal object NotificationTrace {
    private const val PREFS = "debug_notification_trace"
    val entries = kotlinx.coroutines.flow.MutableStateFlow<List<Pair<String,String>>>(emptyList())
    val redactedOwners = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())
    private val timeFormat = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")

    private fun isDebuggable(context: Context) =
        context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0

    @Synchronized fun load(context: Context, owner: String) {
        if (!isDebuggable(context) || CaptureRoute.active(context, CaptureRoute.APPS) != owner) return
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("lines.$owner", null)?.split("\n")?.filter { it.isNotBlank() }.orEmpty()
        if (saved.isNotEmpty()) entries.value = saved.map { owner to it }
    }

    @Synchronized fun markRedacted(owner: String) {
        redactedOwners.value = redactedOwners.value + owner
    }

    @Synchronized fun clear(context: Context) {
        entries.value = emptyList()
        redactedOwners.value = emptySet()
        if (isDebuggable(context)) context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    @Synchronized fun record(context: Context, owner: String, pkg: String, result: String) {
        if (!isDebuggable(context) || CaptureRoute.active(context, CaptureRoute.APPS) != owner) return
        val stamp = java.time.LocalTime.now().format(timeFormat)
        val line = "[$stamp] ${TransactionParser.apps[pkg] ?: "UPI"} ($pkg) · $result"
        val updated = (listOf(line) + entries.value.filter { it.first == owner }.map { it.second }).take(10)
        entries.value = updated.map { owner to it }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit { putString("lines.$owner", updated.joinToString("\n")) }
        android.util.Log.d("ArthVaTrace", line)
    }
}

internal val listenerConnected = kotlinx.coroutines.flow.MutableStateFlow(false)

class PaymentNotificationService : NotificationListenerService() {
    companion object {
        @Volatile private var activeInstance: java.lang.ref.WeakReference<PaymentNotificationService>? = null

        suspend fun rescan(context: Context) {
            val owner = CaptureRoute.active(context, CaptureRoute.APPS) ?: return
            if (!CaptureRoute.allowed(context, CaptureRoute.APPS) ||
                CaptureRoute.approved(context, owner).isEmpty()) return
            var service = activeInstance?.get()
            if (service == null) {
                CaptureRoute.reconnect(context)
                withTimeoutOrNull(1500) {
                    listenerConnected.first { it && activeInstance?.get() != null }
                }
                service = activeInstance?.get() ?: return
            }
            service.scanActiveAwait("Refresh")
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = java.lang.ref.WeakReference(this)
        listenerConnected.value = true
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
            android.util.Log.d("ArthVaTrace", "Listener connected")
        if (CaptureRoute.active(this, CaptureRoute.APPS) == null) return
        runCatching { activeNotifications }.getOrNull()?.forEach { process(it, "Reconnect") }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (activeInstance?.get() === this) activeInstance = null
        listenerConnected.value = false
        CaptureRoute.reconnect(this)
    }

    override fun onDestroy() {
        if (activeInstance?.get() === this) activeInstance = null
        listenerConnected.value = false
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = process(sbn, "Posted")

    private suspend fun scanActiveAwait(origin: String) {
        val list = withContext(Dispatchers.IO) { runCatching { activeNotifications }.getOrNull() } ?: return
        coroutineScope {
            list.mapNotNull { prepareJob(it, origin) }.map { task ->
                async(Dispatchers.IO) { task() }
            }.awaitAll()
        }
    }

    private fun process(sbn: StatusBarNotification, origin: String) {
        val task = prepareJob(sbn, origin) ?: return
        captureScope.launch { task() }
    }

    private fun prepareJob(sbn: StatusBarNotification, origin: String): (suspend () -> Unit)? {
        val pkg = sbn.packageName
        if (sbn.user != android.os.Process.myUserHandle()) return null
        val owner = CaptureRoute.active(this, CaptureRoute.APPS) ?: return null
        if (pkg !in CaptureRoute.approved(this, owner) || !CaptureRoute.allowed(this, CaptureRoute.APPS)) return null
        val additional = !TransactionParser.supported(pkg)
        if (additional && pkg !in CaptureRoute.paymentApps(this)) return null
        if (sbn.postTime < CaptureRoute.since(this, owner, pkg)) {
            NotificationTrace.record(this, owner, pkg, "$origin · Before approval or login")
            return null
        }
        val notification = sbn.notification
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) {
            NotificationTrace.record(this, owner, pkg, "$origin · Group summary")
            return null
        }
        val app = applicationContext
        val time = sbn.postTime
        val key = sbn.key
        return {
            var result = ""
            try {
                val event = parseNotification(pkg, notification, time, key,
                    verifiedHandler = additional,
                    onRedacted = { NotificationTrace.markRedacted(owner) }) { result = it }
                if (event != null || result.isNotBlank()) {
                    val status = if (event == null) "Skipped" else capture(app, CaptureRoute.APPS, owner, event, pkg)
                    NotificationTrace.record(app, owner, pkg, "$origin · $result · $status")
                }
            } catch (_: Exception) {
                val reason = if (result.isEmpty()) "Unreadable alert" else "$result · Database write failed"
                NotificationTrace.record(app, owner, pkg, "$origin · $reason")
            }
        }
    }
}
