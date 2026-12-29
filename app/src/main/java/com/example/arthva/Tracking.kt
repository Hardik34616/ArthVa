package com.example.arthva

import android.Manifest
import android.app.NotificationManager
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.arthva.ui.theme.*
import kotlinx.coroutines.launch

@Composable
internal fun Tracking(owner: String) {
    val activity = checkNotNull(LocalActivity.current) as MainActivity
    val component = remember(activity) { ComponentName(activity, PaymentNotificationService::class.java) }
    val prefs = remember { activity.getSharedPreferences("permission_ui", Context.MODE_PRIVATE) }
    val permission = Manifest.permission.RECEIVE_SMS
    fun smsGranted() = activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    fun notificationGranted() = activity.getSystemService(NotificationManager::class.java)
        .isNotificationListenerAccessGranted(component)
    var sms by remember { mutableStateOf(false) }
    var managing by remember { mutableStateOf(false) }
    var choices by remember { mutableStateOf(CaptureRoute.approved(activity, owner)) }
    var contacts by remember { mutableStateOf(false) }
    val connected by listenerConnected.collectAsState()
    var granted by remember { mutableStateOf(notificationGranted()) }
    var notifications by remember { mutableStateOf(false) }
    var settingsOnly by remember { mutableStateOf(false) }
    var warning by remember { mutableStateOf<String?>(null) }
    fun refresh() {
        sms = smsGranted() && CaptureRoute.active(activity, CaptureRoute.SMS) == owner
        contacts = CaptureRoute.allowed(activity, CaptureRoute.CONTACTS) && CaptureRoute.active(activity, CaptureRoute.CONTACTS) == owner
        granted = notificationGranted()
        notifications = choices.isNotEmpty() && granted && CaptureRoute.active(activity, CaptureRoute.APPS) == owner
        if (notifications) CaptureRoute.reconnect(activity)
        settingsOnly = !smsGranted() && prefs.getInt("requests", 0) >= 2 && !activity.shouldShowRequestPermissionRationale(permission)
        warning = null
    }
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        prefs.edit().putInt("requests", prefs.getInt("requests", 0) + 1).apply()
        refresh()
    }
    val contactsRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) CaptureRoute.select(activity, CaptureRoute.CONTACTS, owner)
        refresh()
        if (!it) warning = "Contacts access is off. You can still categorize a payment manually."
    }
    fun launch(vararg intents: Intent) {
        for (intent in intents) {
            try {
                activity.startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                // Some vendors expose only the general notification access list.
            } catch (_: SecurityException) {
                // Restricted devices may block a settings page.
            }
        }
        warning = "Settings are unavailable on this device. You can continue without access."
    }

    fun openNotificationSettings() {
        launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString()),
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    PermissionCard(R.drawable.sms, "Banking SMS",
        "Detect credits and debits in new bank messages. Android grants access to all incoming SMS.",
        sms, settingsOnly) {
        if (!sms) CaptureRoute.select(activity, CaptureRoute.SMS, owner)
        if (!sms && smsGranted()) refresh()
        else if (sms || settingsOnly) {
            launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + activity.packageName)))
        } else request.launch(permission)
    }
    if (settingsOnly && !sms) Note("Check Permissions in app settings. Some devices restrict SMS access.")
    Spacer(Modifier.height(16.dp))
    val redactedOwners by NotificationTrace.redactedOwners.collectAsState()
    val sawRedacted = owner in redactedOwners
    LaunchedEffect(owner) { NotificationTrace.load(activity, owner) }
    PermissionCard(R.drawable.bell, "Payment notifications",
        when {
            notifications -> (if (connected) "Connected to " else "Waiting for Android to connect to ") +
                choices.map { TransactionParser.apps[it] ?: it }.joinToString() + ". Only alerts in your notification shade are detectable."
            granted && choices.isEmpty() -> "Android access is on. Select payment apps to start tracking."
            else -> "Choose Google Pay, PhonePe, Paytm or other apps, then allow notification access."
        }, notifications, false) { managing = true }
    if (sawRedacted) {
        Note("Android hid the contents of an alert. Keep Banking SMS enabled for an independent payment source.", true)
    }
    if (activity.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
        var diagnostics by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        TextButton({ diagnostics = true }) { Text("Notification diagnostics") }
        if (diagnostics) {
            val entries by NotificationTrace.entries.collectAsState()
            AlertDialog(onDismissRequest = { diagnostics = false }, containerColor = Color.White,
                title = { Text("Notification diagnostics", fontFamily = GoogleSans, fontSize = 20.sp) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Note("Android access · " + if (granted) "Granted" else "Denied")
                        Note("Listener · " + if (connected) "Connected" else "Disconnected")
                        Note("Profile routing · " + if (notifications) "Active" else "Off")
                        Note("Approved · " + choices.map { TransactionParser.apps[it] ?: it }.joinToString().ifEmpty { "None" })
                        if (sawRedacted) Note("Android redacted at least one notification (sensitive content hidden).", true)
                        val rows = entries.filter { it.first == owner }
                        if (rows.isEmpty()) Note("No eligible alerts this session. Only alerts posted to Android can be read.")
                        rows.forEach { Note(it.second) }
                    }
                }, confirmButton = { TextButton({ diagnostics = false }) { Text("Done") } },
                dismissButton = {
                    TextButton({
                        refresh()
                        scope.launch { PaymentNotificationService.rescan(activity) }
                    }) { Text("Check connection") }
                })
        }
    }
    if (managing) {
        PaymentAppPicker(owner, choices, { managing = false }, if (granted) ::openNotificationSettings else null) { picked ->
            choices = picked
            managing = false
            refresh()
            if (picked.isNotEmpty() && !notificationGranted()) openNotificationSettings()
        }
    }
    Spacer(Modifier.height(16.dp))
    PermissionCard(R.drawable.person, "Contacts",
        "Match new transfers to saved contacts on this device. Your address book stays private.",
        contacts, false, activeLabel = "Turn off") {
        if (contacts) CaptureRoute.disable(activity, CaptureRoute.CONTACTS, owner)
        else if (CaptureRoute.allowed(activity, CaptureRoute.CONTACTS))
            CaptureRoute.select(activity, CaptureRoute.CONTACTS, owner)
        else contactsRequest.launch(Manifest.permission.READ_CONTACTS)
        refresh()
    }
    warning?.let { Note(it) }
    Spacer(Modifier.height(16.dp))
    Row {
        Icon(painterResource(R.drawable.shield), null, Modifier.size(18.dp), Emerald)
        Spacer(Modifier.width(8.dp))
        Text("Access is optional. Enabling a source routes new alerts to this profile until logout. ArthVa processes alerts on this device and stores only transaction details. OTPs and unrelated notifications are discarded.",
            color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun PermissionCard(icon: Int, title: String, description: String, granted: Boolean,
                           settings: Boolean, activeLabel: String = "Manage", click: () -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, if (granted) AccentGreen else Hairline)) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(icon), null, Modifier.size(21.dp), Emerald)
                Spacer(Modifier.width(10.dp))
                Text(title, fontSize = 17.sp)
            }
            Note(description)
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (granted) "Access granted" else "Off for this profile", Modifier.weight(1f),
                    fontSize = 14.sp, color = if (granted) AccentGreen else Muted)
                OutlinedButton(onClick = click, shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color(0xFFACD6C1))) {
                    Text(if (granted) activeLabel else if (settings) "Open settings" else "Enable",
                        fontFamily = GoogleSans, fontSize = 15.sp, color = AccentGreen)
                }
            }
        }
    }
}

@Composable
internal fun PaymentAppPicker(owner: String, choices: Set<String>, dismiss: () -> Unit,
                              settings: (() -> Unit)? = null, saved: (Set<String>) -> Unit) {
    val activity = checkNotNull(LocalActivity.current)
    fun save(packages: Set<String>) {
        CaptureRoute.configure(activity, owner, packages)
        saved(packages)
    }
    val apps = remember(activity) { CaptureRoute.paymentApps(activity) }
    var picked by remember(owner) { mutableStateOf(choices.intersect(apps.keys)) }
    AlertDialog(onDismissRequest = { dismiss() }, containerColor = Color.White,
        title = { Text("Payment apps", fontFamily = GoogleSans) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Note("Arthu checks your notification shade on device. Select trusted apps only. Other apps are filtered by package before reading their text. Hidden alerts can’t be read.")
                TextButton({ picked = if (picked.size == apps.size) emptySet() else apps.keys.toSet() }) {
                    Text(if (picked.size == apps.size) "Clear selection" else "Select all payment apps")
                }
                apps.forEach { (pkg, label) ->
                    val checked = pkg in picked
                    Row(Modifier.fillMaxWidth().toggleable(checked) {
                        picked = if (checked) picked - pkg else picked + pkg
                    }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked, null)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(label, fontFamily = GoogleSans)
                            if (!TransactionParser.supported(pkg)) Note(pkg)
                        }
                    }
                }
                if (settings != null) TextButton(settings) { Text("Android notification settings") }
            }
        }, confirmButton = {
            TextButton({ save(picked) }, enabled = picked.isNotEmpty()) { Text("Save and enable") }
        }, dismissButton = {
            TextButton({ save(emptySet()) }) { Text("Turn off") }
        })
}
