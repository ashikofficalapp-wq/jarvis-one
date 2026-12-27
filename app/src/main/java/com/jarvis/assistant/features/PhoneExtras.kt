package com.jarvis.assistant.features

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Live search (web results the assistant then speaks itself) and
 * phone file/photo finding (MediaStore search + open).
 */
object PhoneExtras {

    /** Web search snippets, plain text for the model to speak. */
    fun liveSearch(query: String): String {
        val q = query.trim()
        if (q.isEmpty()) return "search query khali hai"
        val encoded = URLEncoder.encode(q, "UTF-8")
        val urls = listOf(
            "https://html.duckduckgo.com/html/?q=$encoded",
            "https://lite.duckduckgo.com/lite/?q=$encoded"
        )
        for (url in urls) {
            val html = fetch(url) ?: continue
            val snippets = Regex(
                "class=\"result__snippet\"[^>]*>(.*?)</a>",
                RegexOption.DOT_MATCHES_ALL
            ).findAll(html).map { clean(it.groupValues[1]) }
                .filter { it.length > 20 }.take(5).toList()
            val titles = Regex(
                "class=\"result__a\"[^>]*>(.*?)</a>",
                RegexOption.DOT_MATCHES_ALL
            ).findAll(html).map { clean(it.groupValues[1]) }
                .filter { it.isNotBlank() }.take(5).toList()
            if (snippets.isNotEmpty() || titles.isNotEmpty()) {
                return buildString {
                    append("Live search results for: ").append(q).append("\n")
                    titles.zip(snippets).forEachIndexed { i, pair ->
                        append(i + 1).append(". ").append(pair.first)
                            .append(" - ").append(pair.second).append("\n")
                    }
                    if (titles.isEmpty()) append(snippets.joinToString("\n"))
                    append("\nSpeak the result yourself in Hindi, short.")
                }
            }
            // Lite layout fallback: strip tags, keep readable lines.
            val lines = clean(html).lines()
                .map { it.trim() }.filter { it.length > 40 }.take(6)
            if (lines.isNotEmpty()) {
                return "Live search results for: $q\n" +
                    lines.joinToString("\n") +
                    "\nSpeak the result yourself in Hindi, short."
            }
        }
        return "search nahi ho paya, internet check karo"
    }

    private fun fetch(url: String): String? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 20000
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"
            )
        }
        try {
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.bufferedReader().readText()
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun clean(html: String): String = html
        .replace(Regex("<script.*?</script>", RegexOption.DOT_MATCHES_ALL), " ")
        .replace(Regex("<style.*?</style>", RegexOption.DOT_MATCHES_ALL), " ")
        .replace(Regex("<[^>]+>"), " ")
        .replace("&amp;", "&").replace("&quot;", "\"")
        .replace("&#x27;", "'").replace("&lt;", "<").replace("&gt;", ">")
        .replace(Regex("[ \\t]+"), " ")

    data class FoundFile(val name: String, val uri: Uri, val kind: String)

    /** Find photos/files on the phone by name words. */
    fun findFiles(context: Context, query: String, limit: Int = 8): List<FoundFile> {
        val words = query.lowercase().split(Regex("\\s+"))
            .filter { it.length >= 2 }
        val out = mutableListOf<FoundFile>()
        val collections = listOf(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "photo",
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "video",
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to "audio",
            MediaStore.Files.getContentUri("external") to "file"
        )
        for ((collection, kind) in collections) {
            if (out.size >= limit) break
            runCatching {
                val projection = arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME
                )
                val selection = if (words.isEmpty()) null
                    else words.joinToString(" AND ") {
                        "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
                    }
                val args = if (words.isEmpty()) null
                    else words.map { "%$it%" }.toTypedArray()
                context.contentResolver.query(
                    collection, projection, selection, args,
                    "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
                )?.use { cursor ->
                    val idIdx = cursor.getColumnIndexOrThrow(
                        MediaStore.MediaColumns._ID
                    )
                    val nameIdx = cursor.getColumnIndexOrThrow(
                        MediaStore.MediaColumns.DISPLAY_NAME
                    )
                    while (cursor.moveToNext() && out.size < limit) {
                        val name = cursor.getString(nameIdx) ?: continue
                        if (out.any { it.name == name }) continue
                        out.add(
                            FoundFile(
                                name,
                                ContentUris.withAppendedId(
                                    collection, cursor.getLong(idIdx)
                                ),
                                kind
                            )
                        )
                    }
                }
            }
        }
        return out
    }

    fun openFile(context: Context, file: FoundFile): Boolean = runCatching {
        val type = context.contentResolver.getType(file.uri) ?: "*/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(file.uri, type)
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_ACTIVITY_NEW_TASK
            )
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}
