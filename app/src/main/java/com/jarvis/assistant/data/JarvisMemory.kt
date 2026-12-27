package com.jarvis.assistant.data

import android.content.Context
import org.json.JSONArray

/**
 * Long-term memory saved on the phone: things Ashik Bhaiya told Jarvis to
 * remember, plus learned procedures (for example the steps to open IMO and
 * send a message). Loaded into the prompt at every session start, so a task
 * learned once is remembered next time and small mistakes get self-corrected.
 */
class JarvisMemory(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun all(): List<String> {
        val raw = prefs.getString(KEY_ITEMS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    /** Save one memory. Returns true if it was new. */
    fun remember(text: String): Boolean {
        val item = text.trim().take(MAX_ITEM_CHARS)
        if (item.isEmpty()) return false
        val items = all().toMutableList()
        if (items.any { it.equals(item, ignoreCase = true) }) return false
        items.add(item)
        while (items.size > MAX_ITEMS) items.removeAt(0)
        save(items)
        return true
    }

    /** Delete memories containing [query] (or all when query is blank/"all"). Returns count removed. */
    fun forget(query: String): Int {
        val q = query.trim()
        val items = all()
        val kept = if (q.isEmpty() || q.equals("all", ignoreCase = true) || q == "সব") {
            emptyList()
        } else {
            items.filterNot { it.contains(q, ignoreCase = true) }
        }
        val removed = items.size - kept.size
        if (removed > 0) save(kept)
        return removed
    }

    private fun save(items: List<String>) {
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        prefs.edit().putString(KEY_ITEMS, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "jarvis_memory"
        private const val KEY_ITEMS = "items"
        private const val MAX_ITEMS = 60
        private const val MAX_ITEM_CHARS = 300
    }
}
