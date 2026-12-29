package com.example.arthva

import android.content.pm.ApplicationInfo
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import kotlinx.coroutines.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.arthva.ui.theme.Emerald
import com.example.arthva.ui.theme.GoogleSans
import com.example.arthva.ui.theme.Muted

@Composable
internal fun ColumnScope.ArthuIntelligenceScreen(model: ProfileViewModel) {
    val context = LocalContext.current
    val settings = model.aiSettings
    val isDebug = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    var confirmDemo by remember { mutableStateOf(false) }

    Intro(
        "ArthVa",
        "Intelligence",
        R.drawable.arthu_shield,
        "Connect your own free AI keys for Arthu, smart briefs & merchant tagging."
    )

    // Master consent toggle
    Column(Modifier.fillMaxWidth().padding(3.dp).aiFrame().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                Copy("Enable Cloud AI", 17, DarkInk, FontWeight.Medium)
                Copy(
                    when {
                        !settings.enabled -> "Using local offline engine. Turn on to leverage your saved keys."
                        !settings.hasAnyKey() -> "Add at least one API key below to activate Cloud AI."
                        else -> "Active · Primary: ${settings.preferred.shortTitle} with automatic fallback."
                    },
                    13, Slate
                )
            }
            Switch(
                checked = settings.enabled,
                onCheckedChange = { model.saveAiSettings(settings.copy(enabled = it)) }
            )
        }
    }

    Space(16)
    Copy("Preferred provider", 15, DarkInk, FontWeight.Medium)
    Space(7)
    Options(
        labels = AiProvider.entries.map { it.shortTitle },
        selected = settings.preferred.ordinal
    ) { idx ->
        model.saveAiSettings(settings.copy(preferred = AiProvider.entries[idx]))
    }
    Note("If the primary provider hits a rate limit or error, ArthVa automatically tries your other saved keys, then falls back offline.")

    Space(16)
    Copy("Copilot & voice language", 15, DarkInk, FontWeight.Medium)
    Space(7)
    Options(
        labels = ArthuLanguage.entries.map { it.title },
        selected = settings.language.ordinal
    ) { idx ->
        model.saveAiSettings(settings.copy(language = ArthuLanguage.entries[idx]))
    }

    Space(20)
    Copy("API keys (stored encrypted on device)", 15, DarkInk, FontWeight.Medium)
    Space(8)

    AiProvider.entries.forEach { provider ->
        ProviderKeyCard(
            provider = provider,
            savedKey = settings.keyFor(provider),
            maskedKey = settings.maskedKey(provider),
            savedModel = settings.modelFor(provider),
            onSave = { newKey, newModel ->
                val updatedKeys = settings.apiKeys.toMutableMap().apply {
                    if (newKey.isBlank()) remove(provider) else put(provider, newKey.trim())
                }
                val updatedModels = settings.models.toMutableMap().apply {
                    if (newModel.isBlank() || newModel.trim() == provider.defaultModel) remove(provider)
                    else put(provider, newModel.trim())
                }
                val autoEnable = settings.enabled || newKey.isNotBlank()
                model.saveAiSettings(settings.copy(enabled = autoEnable, apiKeys = updatedKeys, models = updatedModels))
            },
            onClear = {
                val updatedKeys = settings.apiKeys.toMutableMap().apply { remove(provider) }
                model.saveAiSettings(settings.copy(apiKeys = updatedKeys))
            }
        )
        Space(12)
    }

    Row(Modifier.padding(top = 4.dp)) {
        Icon(painterResource(R.drawable.shield), null, Modifier.size(18.dp), Emerald)
        Spacer(Modifier.width(8.dp))
        Text(
            "Keys are AES-GCM encrypted with Android Keystore inside no-backup storage and are never hardcoded or logged. Only sanitized summaries and tool outputs are sent—never raw SMS, account tails, UTRs, or phone numbers.",
            color = Muted, fontSize = 13.sp, lineHeight = 18.sp
        )
    }

    if (isDebug) {
        Space(20)
        Surface(
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, Hairline),
            color = Color.White
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Copy("Debug demo dataset", 16, DarkInk, FontWeight.Medium)
                Note("Adds 90 days of sample Indian UPI transactions (recurring bills, a price hike, spending spikes, micro-spends, and an uncategorized merchant) so you can test every AI feature immediately.")
                Space(8)
                OutlinedButton(
                    onClick = { confirmDemo = true },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color(0xFFACD6C1))
                ) {
                    Text("Load 90-day demo data", fontFamily = GoogleSans, color = AccentGreen)
                }
            }
        }
    }

    if (confirmDemo) {
        AlertDialog(
            onDismissRequest = { confirmDemo = false },
            containerColor = Color.White,
            title = { Copy("Load demo transactions?", 21, weight = FontWeight.Medium) },
            text = { Copy("This adds realistic sample entries to this account and sets a demo starting balance of ₹42,500 (existing entries stay intact).") },
            confirmButton = {
                TextButton({
                    confirmDemo = false
                    model.seedDemoData()
                }) { Copy("Load demo data", 15, Forest, FontWeight.Medium) }
            },
            dismissButton = {
                TextButton({ confirmDemo = false }) { Copy("Cancel", 15, Slate) }
            }
        )
    }

    Space(20)
}

@Composable
internal fun ProviderKeyCard(
    provider: AiProvider,
    savedKey: String,
    maskedKey: String,
    savedModel: String,
    onSave: (key: String, model: String) -> Unit,
    onClear: () -> Unit,
    timeoutMillis: Long = 15_000L,
    probe: suspend (AiProvider, String, String) -> ProviderTestResult = ArthuLlmClient::testConnection
) {
    var keyInput by remember(savedKey) { mutableStateOf(savedKey) }
    var modelInput by remember(savedModel) { mutableStateOf(savedModel) }
    var reveal by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<ProviderTestResult?>(null) }
    val configured = savedKey.isNotEmpty()
    val dirty = keyInput.trim() != savedKey || modelInput.trim().ifEmpty { provider.defaultModel } != savedModel

    fun checkConnection() {
        if (testing || keyInput.isBlank()) return
        focus.clearFocus()
        val key = keyInput.trim()
        val id = modelInput.trim().ifEmpty { provider.defaultModel }
        testing = true
        testResult = null
        // Await from a sibling coroutine so blocking I/O can't extend the UI deadline.
        val request = scope.async(Dispatchers.IO) {
            try {
                probe(provider, key, id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ProviderTestResult(false, "Couldn’t test the connection. Try again.")
            }
        }
        scope.launch {
            try {
                testResult = withContext(Dispatchers.Default) {
                    withTimeoutOrNull(timeoutMillis) { request.await() }
                } ?: ProviderTestResult(false, "No reply yet. Check your connection and retry.")
            } finally {
                request.cancel()
                testing = false
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, if (configured) AccentGreen else Hairline),
        color = Color.White
    ) {
        Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Copy(provider.title, 16, DarkInk, FontWeight.Medium, Modifier.weight(1f))
                Text(
                    when {
                        testing -> "Testing…"
                        testResult?.ok == true -> "✓ Connected"
                        testResult != null -> "Check failed"
                        dirty -> "Not saved"
                        configured -> "Saved · $maskedKey"
                        else -> "Not set"
                    },
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = when (testResult?.ok) { true -> AccentGreen; false -> Danger; null -> Muted },
                    fontFamily = GoogleSans,
                    fontSize = 12.sp
                )
            }

            // API key field
            BasicTextField(
                value = keyInput,
                onValueChange = { if (it.length <= 260) { keyInput = it; testResult = null } },
                readOnly = testing,
                singleLine = true,
                textStyle = TextStyle(color = DarkInk, fontFamily = GoogleSans, fontSize = 14.sp),
                cursorBrush = SolidColor(Forest),
                visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
                    .semantics { contentDescription = "${provider.title} API key" }
                    .clip(RoundedCornerShape(12.dp))
                    .background(Mist)
                    .border(1.dp, Rule, RoundedCornerShape(12.dp)),
                decorationBox = { inner ->
                    Row(
                        Modifier.heightIn(min = 48.dp).padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.weight(1f)) {
                            if (keyInput.isEmpty()) Copy("Paste API key (${provider.keyHint})", 13, Slate)
                            inner()
                        }
                        IconButton({ reveal = !reveal }) {
                            Icon(
                                painterResource(if (reveal) R.drawable.eye_off else R.drawable.eye),
                                if (reveal) "Hide key" else "Show key",
                                Modifier.size(18.dp),
                                tint = Slate
                            )
                        }
                    }
                }
            )

            // Model ID field
            BasicTextField(
                value = modelInput,
                onValueChange = { if (it.length <= 120) { modelInput = it; testResult = null } },
                readOnly = testing,
                singleLine = true,
                textStyle = TextStyle(color = DarkInk, fontFamily = GoogleSans, fontSize = 13.sp),
                cursorBrush = SolidColor(Forest),
                modifier = Modifier.fillMaxWidth()
                    .semantics { contentDescription = "${provider.title} model" }
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White)
                    .border(1.dp, Rule, RoundedCornerShape(12.dp)),
                decorationBox = { inner ->
                    Row(
                        Modifier.heightIn(min = 42.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Copy("Model  ", 12, Slate)
                        Box(Modifier.weight(1f)) { inner() }
                    }
                }
            )

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { onSave(keyInput, modelInput) },
                    enabled = !testing && dirty && keyInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = Emerald, contentColor = Color.White),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text("Save", fontFamily = GoogleSans, fontSize = 14.sp)
                }
                OutlinedButton(
                    onClick = ::checkConnection,
                    enabled = !testing && keyInput.isNotBlank(),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0xFFACD6C1)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    if (testing) CircularProgressIndicator(Modifier.size(14.dp), color = AccentGreen, strokeWidth = 2.dp)
                    else Text(if (testResult?.ok == false) "Retry" else "Test", fontFamily = GoogleSans, fontSize = 14.sp, color = AccentGreen)
                }
                Spacer(Modifier.weight(1f))
                if (configured) {
                    TextButton(enabled = !testing, onClick = {
                        testResult = null
                        keyInput = ""
                        onClear()
                    }) {
                        Text("Clear", fontFamily = GoogleSans, fontSize = 13.sp, color = Danger)
                    }
                }
            }

            testResult?.let { res ->
                Text(
                    if (res.ok && dirty) "${res.message} · Tap Save to use this key." else res.message,
                    fontFamily = GoogleSans,
                    fontSize = 12.sp,
                    color = if (res.ok) AccentGreen else Danger,
                    lineHeight = 16.sp
                )
            }
        }
    }
}
