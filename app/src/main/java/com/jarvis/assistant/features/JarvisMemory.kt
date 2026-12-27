package com.jarvis.assistant.features

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File

/**
 * Auto memory: EVERY conversation line is saved on the phone by
 * itself (no "mone rakho" needed), plus Teach mode facts the user
 * teaches. Later sessions get the relevant saved lines back, so a
 * slip can be corrected from what was really said, never invented.
 */
object JarvisMemory {
    private fun file(context: Context) = File(context.filesDir, "jarvis_memory.jsonl")
    private fun teachFile(context: Context) = File(context.filesDir, "jarvis_teach.jsonl")

    @Synchronized
    fun save(context: Context, who: String, text: String) {
        val clean = text.trim()
        if (clean.length < 2) return
        runCatching {
            val obj = JsonObject().apply {
                addProperty("t", System.currentTimeMillis())
                addProperty("who", who)
                addProperty("text", clean.take(600))
            }
            // Transcription fragments arrive partial-then-full: replace a
            // same-speaker last line that this line extends, instead of
            // saving every fragment as a separate memory.
            val f = file(context)
            val last = if (f.exists()) f.readLines().lastOrNull() else null
            val lastObj = last?.let { runCatching {
                JsonParser.parseString(it).asJsonObject }.getOrNull() }
            val lastText = lastObj?.get("text")?.asString.orEmpty()
            val lastWho = lastObj?.get("who")?.asString.orEmpty()
            if (lastWho == who && lastText.isNotBlank() &&
                (clean.startsWith(lastText) || lastText.startsWith(clean))
            ) {
                if (clean.length > lastText.length) {
                    val lines = f.readLines().dropLast(1) + obj.toString()
                    f.writeText(lines.joinToString("\n") + "\n")
                }
            } else {
                f.appendText(obj.toString() + "\n")
            }
            trim(f, 6000)
        }
    }

    @Synchronized
    fun teach(context: Context, fact: String): Boolean {
        val clean = fact.trim()
        if (clean.length < 2) return false
        return runCatching {
            val obj = JsonObject().apply {
                addProperty("t", System.currentTimeMillis())
                addProperty("text", clean.take(600))
            }
            teachFile(context).appendText(obj.toString() + "\n")
            trim(teachFile(context), 500)
            true
        }.getOrDefault(false)
    }

    private fun trim(f: File, maxLines: Int) {
        runCatching {
            if (!f.exists() || f.length() < 900_000) return
            val lines = f.readLines()
            if (lines.size > maxLines) {
                f.writeText(lines.takeLast(maxLines).joinToString("\n") + "\n")
            }
        }
    }

    private fun readLines(f: File): List<Pair<String, String>> {
        if (!f.exists()) return emptyList()
        return runCatching {
            f.readLines().mapNotNull { line ->
                runCatching {
                    val o = JsonParser.parseString(line).asJsonObject
                    (o.get("who")?.asString ?: "teach") to
                        (o.get("text")?.asString ?: "")
                }.getOrNull()
            }.filter { it.second.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    /** Saved lines relevant to [query] (token overlap), newest first. */
    fun recall(context: Context, query: String, limit: Int = 8): List<String> {
        val tokens = query.lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 }.toSet()
        val all = readLines(file(context)) + readLines(teachFile(context))
        if (tokens.isEmpty()) return all.takeLast(limit).map { "${it.first}: ${it.second}" }
        return all.mapIndexed { idx, entry ->
            val lower = entry.second.lowercase()
            val overlap = tokens.count { lower.contains(it) }
            // Overlap wins; recency breaks ties so the latest correct
            // statement beats an older slip.
            entry to (overlap * 1000 + idx)
        }.filter { it.second >= 1000 }
            .sortedByDescending { it.second }
            .distinctBy { it.first.second.lowercase() }
            .take(limit)
            .map { "${it.first.first}: ${it.first.second}" }
    }

    /** Context block injected into the live system prompt. */
    fun promptContext(context: Context): String {
        val taught = readLines(teachFile(context)).takeLast(40)
            .map { "- ${it.second}" }
        val recent = readLines(file(context)).takeLast(40)
            .map { "- ${it.first}: ${it.second}" }
        if (taught.isEmpty() && recent.isEmpty()) return ""
        return buildString {
            append("\nAUTO MEMORY (saved on phone, every conversation auto-saves; ")
            append("user never needs to say mone rakho). Use these saved words ")
            append("to remember and to gently correct a slip with what was ")
            append("really said before. Never invent a memory not listed here; ")
            append("if it is not here, say you do not remember that part.\n")
            if (taught.isNotEmpty()) {
                append("Taught by Ashik Bhaiya (Teach mode, always obey):\n")
                append(taught.joinToString("\n")).append("\n")
            }
            if (recent.isNotEmpty()) {
                append("Recent saved conversation:\n")
                append(recent.joinToString("\n")).append("\n")
            }
        }
    }
}
