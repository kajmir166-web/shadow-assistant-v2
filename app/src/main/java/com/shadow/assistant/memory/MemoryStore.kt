package com.shadow.assistant.memory

import android.content.Context
import com.shadow.assistant.data.SecureStore
import org.json.JSONArray
import org.json.JSONObject

data class MemoryItem(val id: Long, val text: String, val createdAt: Long)

/**
 * Local long-term memory: short facts the user asked SHADOW to remember. Stored on the device only, encrypted with
 * the Keystore key, and fully reviewable / editable / deletable from Settings.
 * (Lightweight JSON store, not Room: see the feature report.)
 */
class MemoryStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("shadow_memory", Context.MODE_PRIVATE)

    companion object {
        const val MAX_ITEMS = 100
        const val MAX_LEN = 300
    }

    @Synchronized
    fun all(): List<MemoryItem> {
        val raw = SecureStore.decrypt(prefs.getString("items", "") ?: "")
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                MemoryItem(o.getLong("id"), o.getString("text"), o.optLong("t", 0L))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    @Synchronized
    private fun save(items: List<MemoryItem>) {
        val arr = JSONArray()
        items.forEach { arr.put(JSONObject().put("id", it.id).put("text", it.text).put("t", it.createdAt)) }
        prefs.edit().putString("items", SecureStore.encrypt(arr.toString())).apply()
    }

    /** Returns null when the text is blank or the memory is full. Duplicates are ignored. */
    @Synchronized
    fun add(text: String): MemoryItem? {
        val t = text.trim().take(MAX_LEN)
        if (t.isEmpty()) return null
        val items = all()
        if (items.any { it.text.equals(t, ignoreCase = true) }) return items.first { it.text.equals(t, ignoreCase = true) }
        if (items.size >= MAX_ITEMS) return null
        val item = MemoryItem(System.currentTimeMillis(), t, System.currentTimeMillis())
        save(items + item)
        return item
    }

    @Synchronized
    fun update(id: Long, text: String) {
        val t = text.trim().take(MAX_LEN)
        if (t.isEmpty()) return
        save(all().map { if (it.id == id) it.copy(text = t) else it })
    }

    @Synchronized fun delete(id: Long) = save(all().filter { it.id != id })
    @Synchronized fun clear() = prefs.edit().remove("items").apply()

    /** Newest facts first, capped so the prompt stays small. */
    fun promptBlock(maxItems: Int = 20, maxChars: Int = 1500): String {
        val sb = StringBuilder()
        for (m in all().sortedByDescending { it.createdAt }.take(maxItems)) {
            val line = "- ${m.text}\n"
            if (sb.length + line.length > maxChars) break
            sb.append(line)
        }
        return sb.toString().trim()
    }
}
