package com.example.arthva

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

enum class AiProvider(
    val title: String,
    val shortTitle: String,
    val endpoint: String,
    val defaultModel: String,
    val keyHint: String
) {
    Groq(
        "Groq",
        "Groq",
        "https://api.groq.com/openai/v1/chat/completions",
        "openai/gpt-oss-120b",
        "gsk_..."
    ),
    GoogleAi(
        "Google AI (Gemini)",
        "Gemini",
        "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
        "gemini-3.5-flash-lite",
        "AQ.... or AIza..."
    ),
    OpenRouter(
        "OpenRouter",
        "OpenRouter",
        "https://openrouter.ai/api/v1/chat/completions",
        "openrouter/free",
        "sk-or-v1-..."
    )
}

enum class ArthuLanguage(val title: String, val localeTag: String, val instruction: String) {
    English("English", "en-IN", "Reply in clear, concise Indian English using ₹."),
    Hindi("हिंदी", "hi-IN", "Reply naturally in Hindi (Devanagari script) using ₹ for amounts."),
    Marathi("मराठी", "mr-IN", "Reply naturally in Marathi (Devanagari script) using ₹ for amounts.")
}

data class AiSettings(
    val enabled: Boolean = false,
    val preferred: AiProvider = AiProvider.Groq,
    val language: ArthuLanguage = ArthuLanguage.English,
    val apiKeys: Map<AiProvider, String> = emptyMap(),
    val models: Map<AiProvider, String> = emptyMap()
) {
    fun keyFor(provider: AiProvider): String = apiKeys[provider]?.trim().orEmpty()
    fun modelFor(provider: AiProvider): String =
        models[provider]?.trim()?.takeIf { it.isNotEmpty() } ?: provider.defaultModel
    fun hasAnyKey(): Boolean = AiProvider.entries.any { keyFor(it).isNotEmpty() }
    fun isReady(): Boolean = enabled && hasAnyKey()

    fun orderedConfigured(): List<AiProvider> {
        val all = listOf(preferred) + AiProvider.entries.filter { it != preferred }
        return all.filter { keyFor(it).isNotEmpty() }
    }

    fun maskedKey(provider: AiProvider): String {
        val k = keyFor(provider)
        return when {
            k.isEmpty() -> "Not set"
            k.length <= 8 -> "••••"
            else -> "${k.take(4)}••••${k.takeLast(4)}"
        }
    }

    internal fun encode(): ByteArray = JSONObject().apply {
        put("enabled", enabled)
        put("preferred", preferred.name)
        put("language", language.name)
        put("keys", JSONObject().apply {
            AiProvider.entries.forEach { p ->
                val v = keyFor(p)
                if (v.isNotEmpty()) put(p.name, v)
            }
        })
        put("models", JSONObject().apply {
            AiProvider.entries.forEach { p ->
                val v = models[p]?.trim().orEmpty()
                if (v.isNotEmpty()) put(p.name, v)
            }
        })
    }.toString().toByteArray()

    companion object {
        internal fun decode(bytes: ByteArray): AiSettings = with(JSONObject(bytes.decodeToString())) {
            val keysObj = optJSONObject("keys")
            val modelsObj = optJSONObject("models")
            val keys = buildMap {
                AiProvider.entries.forEach { p ->
                    keysObj?.optString(p.name)?.trim()?.takeIf { it.isNotEmpty() }?.let { put(p, it) }
                }
            }
            val models = buildMap {
                AiProvider.entries.forEach { p ->
                    modelsObj?.optString(p.name)?.trim()?.takeIf { it.isNotEmpty() }?.let { put(p, it) }
                }
            }
            AiSettings(
                enabled = optBoolean("enabled", false),
                preferred = runCatching { AiProvider.valueOf(optString("preferred")) }.getOrDefault(AiProvider.Groq),
                language = runCatching { ArthuLanguage.valueOf(optString("language")) }.getOrDefault(ArthuLanguage.English),
                apiKeys = keys,
                models = models
            )
        }
    }
}

internal object AiSettingsStore {
    private fun file(context: Context, owner: String) =
        PrivateFile(context.applicationContext, "ai-settings-v1-$owner")

    fun load(context: Context, owner: String): AiSettings = runCatching {
        val f = file(context, owner)
        if (!f.exists()) AiSettings() else AiSettings.decode(f.read())
    }.getOrDefault(AiSettings())

    fun save(context: Context, owner: String, settings: AiSettings) {
        file(context, owner).write(settings.encode())
    }
}

data class CachedBrief(
    val text: String,
    val providerTitle: String,
    val createdAt: Long,
    val fingerprint: String
) {
    internal fun encode(): ByteArray = JSONObject()
        .put("text", text)
        .put("provider", providerTitle)
        .put("createdAt", createdAt)
        .put("fingerprint", fingerprint)
        .toString().toByteArray()

    companion object {
        internal fun decode(bytes: ByteArray): CachedBrief = with(JSONObject(bytes.decodeToString())) {
            CachedBrief(getString("text"), getString("provider"), getLong("createdAt"), getString("fingerprint"))
        }
    }
}

internal object BriefCache {
    private fun file(context: Context, owner: String) =
        PrivateFile(context.applicationContext, "ai-brief-v1-$owner")

    fun load(context: Context, owner: String): CachedBrief? = runCatching {
        val f = file(context, owner)
        if (!f.exists()) null else CachedBrief.decode(f.read()).takeIf {
            it.text.isNotBlank() && !it.text.equals("null", ignoreCase = true)
        }
    }.getOrNull()

    fun save(context: Context, owner: String, brief: CachedBrief) {
        if (brief.text.isBlank() || brief.text.equals("null", ignoreCase = true)) return
        runCatching { file(context, owner).write(brief.encode()) }
    }
}

data class ArthuMessage(
    val id: String = java.util.UUID.randomUUID().toString(),
    val fromUser: Boolean,
    val text: String,
    val providerBadge: String? = null,
    val toolsUsed: List<String> = emptyList(),
    val suggestSimulator: Boolean = false
)

data class ArthuReply(
    val text: String,
    val providerBadge: String,
    val toolsUsed: List<String> = emptyList(),
    val suggestSimulator: Boolean = false,
    val usedCloud: Boolean = false
)

data class ProviderTestResult(
    val ok: Boolean,
    val message: String,
    val latencyMs: Long = 0L
)

internal class LlmHttpException(val status: Int, message: String) : IOException(message)

/**
 * Multi-provider OpenAI-compatible LLM client supporting Groq, Google AI (Gemini), and OpenRouter.
 * Executes tool calls locally via ArthuTools so every rupee figure comes directly from FinanceEngine.
 * Never hardcodes, persists in plaintext, or logs API keys.
 */
internal object ArthuLlmClient {

    private fun postJson(provider: AiProvider, apiKey: String, payload: JSONObject, probe: Boolean = false): JSONObject {
        return requestJson(provider, apiKey, provider.endpoint, payload, probe)
    }

    private fun requestJson(
        provider: AiProvider, apiKey: String, endpoint: String, payload: JSONObject?, probe: Boolean
    ): JSONObject {
        val conn = URL(endpoint).openConnection() as HttpsURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.requestMethod = if (payload == null) "GET" else "POST"
            conn.connectTimeout = if (probe) 6_000 else 15_000
            conn.readTimeout = if (probe) 12_000 else 35_000
            conn.useCaches = false
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer $apiKey")
            if (provider == AiProvider.OpenRouter) {
                conn.setRequestProperty("HTTP-Referer", "https://arthva.local")
                conn.setRequestProperty("X-Title", "ArthVa")
            }
            if (payload != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            }

            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val safeMsg = runCatching {
                    val trimmed = body.trim()
                    when {
                        trimmed.startsWith("[") -> JSONArray(trimmed).optJSONObject(0)?.optJSONObject("error")?.optString("message")
                        trimmed.startsWith("{") -> JSONObject(trimmed).let { obj ->
                            obj.optJSONObject("error")?.optString("message")
                                ?: obj.optString("message").takeIf { it.isNotBlank() && !it.equals("null", true) }
                        }
                        else -> trimmed
                    }
                }.getOrNull().orEmpty().replace(apiKey, "[redacted]").take(240)
                throw LlmHttpException(status, if (safeMsg.isNotBlank()) "HTTP $status: $safeMsg" else "HTTP $status")
            }
            return JSONObject(body)
        } finally {
            conn.disconnect()
        }
    }

    private fun extractContent(message: JSONObject?): String? {
        if (message == null || message.isNull("content")) return null
        val text = message.optString("content", "").trim()
        return text.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }

    suspend fun testConnection(provider: AiProvider, apiKey: String, model: String): ProviderTestResult =
        withContext(Dispatchers.IO) {
            val cleanKey = apiKey.trim()
            if (cleanKey.isEmpty()) return@withContext ProviderTestResult(false, "Enter an API key first.")
            val cleanModel = model.trim().ifEmpty { provider.defaultModel }
            val start = android.os.SystemClock.elapsedRealtime()
            try {
                // The free router can queue a generation indefinitely. Check the key directly.
                if (provider == AiProvider.OpenRouter && cleanModel == provider.defaultModel) {
                    val response = requestJson(provider, cleanKey, "https://openrouter.ai/api/v1/key", null, probe = true)
                    val elapsed = android.os.SystemClock.elapsedRealtime() - start
                    return@withContext if (response.optJSONObject("data")?.optString("label").orEmpty().isNotBlank()) {
                        ProviderTestResult(true, "API key verified · ${elapsed} ms", elapsed)
                    } else {
                        ProviderTestResult(false, "Couldn’t verify the OpenRouter key.", elapsed)
                    }
                }
                val payload = JSONObject()
                    .put("model", cleanModel)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Reply with OK.")))
                    .put("max_tokens", 128)
                    .put("temperature", 0)
                val res = postJson(provider, cleanKey, payload, probe = true)
                val content = extractContent(res.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message"))
                val elapsed = android.os.SystemClock.elapsedRealtime() - start
                if (content != null) {
                    ProviderTestResult(true, "Connected · ${elapsed} ms", elapsed)
                } else {
                    ProviderTestResult(false, "Empty response from ${provider.title}.", elapsed)
                }
            } catch (e: LlmHttpException) {
                ProviderTestResult(false, when (e.status) {
                    401, 403 -> "Access denied. Check your API key and model permissions."
                    402 -> "This model needs available credits."
                    400, 404 -> "Check the model ID and provider settings."
                    429 -> "Rate limit reached. Wait a little and retry."
                    in 500..599 -> "Provider unavailable. Try again shortly."
                    else -> "Connection failed (HTTP ${e.status})."
                })
            } catch (_: java.net.SocketTimeoutException) {
                ProviderTestResult(false, "Provider timed out. Tap Retry.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ProviderTestResult(false, "Couldn’t reach ${provider.title}. Check internet and model ID.")
            }
        }

    suspend fun chat(
        settings: AiSettings,
        engine: FinanceEngine,
        history: List<ArthuMessage>,
        question: String
    ): ArthuReply = withContext(Dispatchers.IO) {
        if (!settings.isReady()) {
            return@withContext ArthuReply(engine.answer(question), "Offline engine", usedCloud = false)
        }
        val providers = settings.orderedConfigured()
        val systemPrompt = buildSystemPrompt(engine, settings.language)

        var lastError = ""
        for (provider in providers) {
            val key = settings.keyFor(provider)
            val model = settings.modelFor(provider)
            // First try native multi-turn tool calling; if a provider/model rejects tools, retry with grounded snapshot.
            val withTools = runCatching {
                runToolLoop(provider, key, model, systemPrompt, history, question, engine)
            }
            if (withTools.isSuccess) return@withContext withTools.getOrThrow()

            val ex = withTools.exceptionOrNull()
            lastError = ex?.message.orEmpty()
            // Avoid redundant snapshot retry on auth failure; move straight to the next provider.
            if (ex is LlmHttpException && ex.status in listOf(401, 403, 429)) continue

            val fallback = runCatching {
                runSnapshotReply(provider, key, model, systemPrompt, history, question, engine)
            }
            if (fallback.isSuccess) return@withContext fallback.getOrThrow()
            lastError = fallback.exceptionOrNull()?.message ?: lastError
        }

        val note = if (lastError.isNotBlank()) "\n\n(Switched to offline mode: ${lastError.take(80)})" else ""
        ArthuReply(engine.answer(question) + note, "Offline fallback", usedCloud = false)
    }

    private fun buildSystemPrompt(engine: FinanceEngine, language: ArthuLanguage): String =
        """
        You are Arthu, ArthVa's warm, sharp, privacy-first personal finance copilot for Indian users.
        User context: name=${engine.profile.name}, occupation=${engine.profile.occupation ?: "unspecified"}, goals=${engine.profile.goals.joinToString { it.title }.ifBlank { "general financial health" }}, today=${engine.today}.
        Rules:
        1. ALWAYS call the provided local tools to fetch real account data before quoting balances, spending, merchants, bills, forecasts, or what-if results.
        2. NEVER invent numbers, transactions, or account details. If a tool returns empty data, say so clearly and suggest adding a transaction or uploading a statement.
        3. Format INR amounts using ₹ with Indian grouping when helpful. Be concise, personal, and actionable (one direct answer followed by at most three short, separate bullets starting with "• ").
        4. Do NOT use Markdown formatting (no **bold**, *italics*, # headings, code fences, or tables). Write clean plain text.
        5. Mention practical risks (cash shortfall, bill price hikes, spending spikes) when relevant.
        6. ${language.instruction}
        """.trimIndent()

    private fun buildBaseMessages(systemPrompt: String, history: List<ArthuMessage>, question: String): JSONArray =
        JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemPrompt))
            history.takeLast(8).forEach { msg ->
                put(JSONObject()
                    .put("role", if (msg.fromUser) "user" else "assistant")
                    .put("content", msg.text))
            }
            put(JSONObject().put("role", "user").put("content", question))
        }

    private fun runToolLoop(
        provider: AiProvider,
        apiKey: String,
        model: String,
        systemPrompt: String,
        history: List<ArthuMessage>,
        question: String,
        engine: FinanceEngine
    ): ArthuReply {
        val messages = buildBaseMessages(systemPrompt, history, question)
        val tools = ArthuTools.declarations()
        val toolsUsed = linkedSetOf<String>()

        repeat(4) {
            val payload = JSONObject()
                .put("model", model)
                .put("messages", messages)
                .put("tools", tools)
                .put("tool_choice", "auto")
                .put("temperature", 0.3)
                .put("max_tokens", 1400)
            val res = postJson(provider, apiKey, payload)
            val message = res.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                ?: throw IOException("Malformed AI response")
            val calls = message.optJSONArray("tool_calls")
            if (calls == null || calls.length() == 0) {
                val content = extractContent(message) ?: throw IOException("Empty AI response")
                return ArthuReply(
                    text = content,
                    providerBadge = provider.shortTitle,
                    toolsUsed = toolsUsed.map(ArthuTools::readableLabel),
                    suggestSimulator = "simulate_plan" in toolsUsed || "run_forecast" in toolsUsed,
                    usedCloud = true
                )
            }
            messages.put(JSONObject()
                .put("role", "assistant")
                .put("content", if (message.isNull("content")) JSONObject.NULL else message.opt("content"))
                .put("tool_calls", calls))

            for (i in 0 until calls.length()) {
                val call = calls.getJSONObject(i)
                val callId = call.optString("id", "call_$i")
                val fn = call.getJSONObject("function")
                val fnName = fn.getString("name")
                val rawArgs = fn.optString("arguments", "{}")
                toolsUsed.add(fnName)
                val output = ArthuTools.execute(engine, fnName, rawArgs)
                messages.put(JSONObject()
                    .put("role", "tool")
                    .put("tool_call_id", callId)
                    .put("content", output))
            }
        }
        throw IOException("Tool loop limit reached")
    }

    private fun runSnapshotReply(
        provider: AiProvider,
        apiKey: String,
        model: String,
        systemPrompt: String,
        history: List<ArthuMessage>,
        question: String,
        engine: FinanceEngine
    ): ArthuReply {
        val snapshot = ArthuTools.buildCompactSnapshot(engine)
        val groundedPrompt = "$systemPrompt\n\nVerified local account snapshot (JSON, exact INR):\n$snapshot"
        val messages = buildBaseMessages(groundedPrompt, history, question)
        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.3)
            .put("max_tokens", 1200)
        val res = postJson(provider, apiKey, payload)
        val content = extractContent(res.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message"))
            ?: throw IOException("Empty AI response")
        return ArthuReply(
            text = content,
            providerBadge = provider.shortTitle,
            toolsUsed = listOf("account snapshot"),
            suggestSimulator = question.contains("what if", true) || question.contains("afford", true),
            usedCloud = true
        )
    }

    suspend fun generateBrief(settings: AiSettings, engine: FinanceEngine): CachedBrief? =
        withContext(Dispatchers.IO) {
            if (!settings.isReady()) return@withContext null
            val snapshot = ArthuTools.buildCompactSnapshot(engine)
            val prompt = """
                Write exactly three separate lines using ONLY the verified JSON below. Each line is one short sentence of at most 24 words.
                Do not include headings, a greeting or a conclusion. Use at most two relevant figures per line, with ₹ and Indian digit grouping. Never invent missing values.
                Bullet 1: Cash-flow health & safe-to-spend status.
                Bullet 2: Biggest spending driver, recurring bill, or anomaly to watch.
                Bullet 3: One concrete, realistic action for the next 7 days tailored to their occupation and goals.
                No markdown formatting (no **bold**, *italics*, # headings, tables, or fluff). Start each bullet with "• ". ${settings.language.instruction}

                Verified JSON:
                $snapshot
            """.trimIndent()
            for (provider in settings.orderedConfigured()) {
                val res = runCatching {
                    val payload = JSONObject()
                        .put("model", settings.modelFor(provider))
                        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                        .put("temperature", 0.35)
                        .put("max_tokens", 1024)
                    postJson(provider, settings.keyFor(provider), payload)
                }.getOrNull() ?: continue
                val text = extractContent(res.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message"))
                    ?: continue
                return@withContext CachedBrief(
                    text = text,
                    providerTitle = provider.shortTitle,
                    createdAt = System.currentTimeMillis(),
                    fingerprint = briefFingerprint(engine, settings.language)
                )
            }
            null
        }

    fun briefFingerprint(engine: FinanceEngine, language: ArthuLanguage): String =
        "${engine.today}|${engine.balance ?: "n"}|${engine.history.size}|${engine.last(30).totals().spent}|${language.name}"

    suspend fun classifyMerchants(
        settings: AiSettings,
        merchants: List<String>
    ): Pair<String, Map<String, Category>>? = withContext(Dispatchers.IO) {
        if (!settings.isReady() || merchants.isEmpty()) return@withContext null
        val allowed = Category.entries.filter { it != Category.Income && it != Category.Contacts }.map { it.name }
        val batch = merchants.distinct().take(25)
        val prompt = """
            Classify each Indian merchant/payee name into one category from: ${allowed.joinToString(", ")}.
            Reply with ONLY a valid JSON object mapping each exact input name to one category name.
            No prose or markdown fences.
            Names: ${JSONArray(batch)}
        """.trimIndent()
        for (provider in settings.orderedConfigured()) {
            val res = runCatching {
                val payload = JSONObject()
                    .put("model", settings.modelFor(provider))
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                    .put("temperature", 0)
                    .put("max_tokens", 900)
                postJson(provider, settings.keyFor(provider), payload)
            }.getOrNull() ?: continue
            val raw = extractContent(res.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message"))
                ?: continue
            val jsonSlice = raw.substringAfter('{', "").substringBeforeLast('}', "")
            if (jsonSlice.isBlank()) continue
            val parsed = runCatching { JSONObject("{$jsonSlice}") }.getOrNull() ?: continue
            val mapped = buildMap {
                batch.forEach { name ->
                    val catRaw = parsed.optString(name).trim()
                    val cat = Category.entries.firstOrNull {
                        it.name.equals(catRaw, true) && it != Category.Income && it != Category.Contacts
                    }
                    if (cat != null && cat != Category.Other) put(name, cat)
                }
            }
            if (mapped.isNotEmpty()) return@withContext provider.shortTitle to mapped
        }
        null
    }
}
