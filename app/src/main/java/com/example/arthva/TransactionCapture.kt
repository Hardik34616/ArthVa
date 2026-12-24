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
    fun approved(context: Context, owner: String) =
        prefs(context).getStringSet("apps.$owner", emptySet()).orEmpty().intersect(TransactionParser.apps.keys)
    fun configure(context: Context, owner: String, packages: Set<String>) {
        val current = approved(context, owner)
        prefs(context).edit {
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
    fun logout(context: Context) { prefs(context).edit { remove("session") } }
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
private suspend fun capture(context: Context, channel: String, owner: String, event: Payment?, pkg: String? = null) {
    if (event == null || CaptureRoute.active(context, channel) != owner || !CaptureRoute.allowed(context, channel)) return
    if (pkg != null && pkg !in CaptureRoute.approved(context, owner)) return
    val classified = matchContact(context, owner, event)
    if (CaptureRoute.active(context, channel) == owner && CaptureRoute.allowed(context, channel))
        TransactionStore(TransactionDatabase.get(context), owner).ingest(classified)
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

internal fun parseNotification(pkg: String, notification: Notification, time: Long, key: String): Payment? {
    if (!TransactionParser.supported(pkg) || notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
    val extras = notification.extras ?: return null
    fun field(key: String) = extras.getCharSequence(key)?.toString()?.trim().orEmpty()
    val title = field(Notification.EXTRA_TITLE).ifBlank { field(Notification.EXTRA_TITLE_BIG) }
    val expanded = field(Notification.EXTRA_BIG_TEXT)
    val ordinary = field(Notification.EXTRA_TEXT)
    val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString(" ").orEmpty()
    val messages = androidx.core.os.BundleCompat.getParcelableArray(extras, Notification.EXTRA_MESSAGES, android.os.Bundle::class.java)
        ?.filterIsInstance<android.os.Bundle>()?.lastOrNull()?.getCharSequence("text")?.toString().orEmpty()
    val text = listOf(title, expanded, ordinary, lines, messages, field(Notification.EXTRA_SUB_TEXT))
        .filter { it.isNotBlank() }.distinct().filterNot {
            it == ordinary && expanded.isNotEmpty() && expanded != ordinary &&
                (it.endsWith("…") || it.endsWith("..."))
        }.joinToString(" ").trim()
    return TransactionParser.notification(pkg, text, time, key)
}

internal val listenerConnected = kotlinx.coroutines.flow.MutableStateFlow(false)

class PaymentNotificationService : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        listenerConnected.value = true
        runCatching { activeNotifications }.getOrNull()?.forEach { onNotificationPosted(it) }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        listenerConnected.value = false
        CaptureRoute.reconnect(this)
    }

    override fun onDestroy() {
        listenerConnected.value = false
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        if (!TransactionParser.supported(pkg) || sbn.user != android.os.Process.myUserHandle()) return
        val owner = CaptureRoute.active(this, CaptureRoute.APPS) ?: return
        if (pkg !in CaptureRoute.approved(this, owner) || sbn.postTime < CaptureRoute.since(this, owner, pkg)) return
        val notification = sbn.notification
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val app = applicationContext
        val time = sbn.postTime
        val key = sbn.key
        captureScope.launch {
            try {
                capture(app, CaptureRoute.APPS, owner, parseNotification(pkg, notification, time, key), pkg)
            } catch (_: Exception) {
                // Do not log notification contents, even in debug builds.
            }
        }
    }
}
