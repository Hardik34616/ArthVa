package com.example.arthva

import android.content.Context
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Per-profile, Keystore-encrypted merchant -> Category memory.
 * Learns from user category edits and optional AI classification of unknown merchants.
 */
internal object MerchantMemory {
    private val cache = ConcurrentHashMap<String, Map<String, Category>>()

    fun normalizeKey(label: String): String =
        label.lowercase(Locale.ROOT).trim().replace(Regex("""\s+"""), " ")

    private fun file(context: Context, owner: String) =
        PrivateFile(context.applicationContext, "merchant-memory-v1-$owner")

    fun load(context: Context, owner: String): Map<String, Category> {
        cache[owner]?.let { return it }
        val loaded = runCatching {
            val f = file(context, owner)
            if (!f.exists()) emptyMap()
            else {
                val json = JSONObject(f.read().decodeToString())
                buildMap {
                    json.keys().forEach { k ->
                        runCatching { Category.valueOf(json.getString(k)) }.getOrNull()?.let { put(k, it) }
                    }
                }
            }
        }.getOrDefault(emptyMap())
        cache[owner] = loaded
        return loaded
    }

    fun remember(context: Context, owner: String, label: String, category: Category) {
        val key = normalizeKey(label)
        if (key.length < 2 || category == Category.Income) return
        rememberAll(context, owner, mapOf(key to category))
    }

    fun rememberAll(context: Context, owner: String, updates: Map<String, Category>) {
        if (updates.isEmpty()) return
        val current = load(context, owner).toMutableMap()
        var changed = false
        updates.forEach { (raw, cat) ->
            val key = normalizeKey(raw)
            if (key.length >= 2 && cat != Category.Income && current[key] != cat) {
                current[key] = cat
                changed = true
            }
        }
        if (!changed) return
        // Bound size so storage remains small and fast.
        val trimmed = if (current.size > 400) current.entries.toList().takeLast(400).associate { it.key to it.value } else current
        runCatching {
            val obj = JSONObject()
            trimmed.forEach { (k, v) -> obj.put(k, v.name) }
            file(context, owner).write(obj.toString().toByteArray())
        }
        cache[owner] = trimmed
    }

    fun classify(context: Context, owner: String, label: String, credit: Boolean): Category {
        if (credit) return Category.Income
        val override = load(context, owner)[normalizeKey(label)]
        return override ?: Category.classify(label, false)
    }

    fun evict(owner: String) {
        cache.remove(owner)
    }
}
