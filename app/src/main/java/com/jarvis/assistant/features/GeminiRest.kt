package com.jarvis.assistant.features

import android.util.Base64
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.audio.PcmPlayer
import com.jarvis.assistant.data.Persona
import com.jarvis.assistant.live.FenrirPreview
import java.net.HttpURLConnection
import java.net.URL

/**
 * One-shot Gemini REST calls with the user's own key: text answers
 * (translation), image seeing (screen),
 * and speaking a line in a persona's OWN voice only (Fenrir/Aoede/
 * Leda/Kore/Puck). No phone TTS, no custom or substitute voice ever.
 * Blocking: background thread only. Key in header, never in URL.
 */
object GeminiRest {
    private const val MODEL = "gemini-2.5-flash"

    @Volatile var lastError: String? = null
        private set

    private fun post(apiKey: String, model: String, body: JsonObject): JsonObject? {
        if (apiKey.isBlank()) return null
        val url = URL(
            "https://generativelanguage.googleapis.com/v1beta/models/" +
                "$model:generateContent"
        )
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 45000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-goog-api-key", apiKey)
        }
        return try {
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.readText()
                val msg = runCatching {
                    val e = JsonParser.parseString(err ?: "").asJsonObject
                        .getAsJsonObject("error")
                    ((e?.get("status")?.asString ?: "") + " " +
                        (e?.get("message")?.asString ?: "")).trim()
                }.getOrNull().orEmpty()
                lastError = ("HTTP " + code + " " + msg).trim().take(180)
                android.util.Log.w("JarvisVoice", lastError ?: "")
                null
            } else JsonParser.parseString(
                conn.inputStream.bufferedReader().readText()
            ).asJsonObject
        } catch (t: Throwable) {
            lastError = "network: " + (t.message ?: t.javaClass.simpleName)
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun textOf(json: JsonObject?): String? = runCatching {
        json?.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
            ?.getAsJsonObject("content")?.getAsJsonArray("parts")
            ?.mapNotNull { it.asJsonObject.get("text")?.asString }
            ?.joinToString(" ")?.trim()?.ifBlank { null }
    }.getOrNull()

    fun ask(apiKey: String, prompt: String): String? {
        val body = JsonObject().apply {
            add("contents", JsonArray().apply {
                add(JsonObject().apply {
                    add("parts", JsonArray().apply {
                        add(JsonObject().apply { addProperty("text", prompt) })
                    })
                })
            })
        }
        return textOf(post(apiKey, MODEL, body))
    }

    /** Describe an image (JPEG/PNG bytes) in Hindi, short. */
    fun describeImage(apiKey: String, image: ByteArray, mime: String, prompt: String): String? {
        val body = JsonObject().apply {
            add("contents", JsonArray().apply {
                add(JsonObject().apply {
                    add("parts", JsonArray().apply {
                        add(JsonObject().apply { addProperty("text", prompt) })
                        add(JsonObject().apply {
                            add("inlineData", JsonObject().apply {
                                addProperty("mimeType", mime)
                                addProperty(
                                    "data",
                                    Base64.encodeToString(image, Base64.NO_WRAP)
                                )
                            })
                        })
                    })
                })
            })
        }
        return textOf(post(apiKey, MODEL, body))
    }

    /**
     * Speak [text] in [persona]'s own voice and wait until done.
     * Direction prefix keeps each assistant's own tone. Returns true
     * only if audio really played. Blocking.
     */
    fun speak(apiKey: String, persona: Persona, text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty() || apiKey.isBlank()) return false
        val direction = if (persona == Persona.JARVIS) {
            "Say slowly, clearly, cheerfully, with small pauses, short sentences: "
        } else persona.clipDirection
        var pcm = runCatching {
            FenrirPreview.generatePcm(apiKey, direction + clean, persona.voiceName)
        }.getOrNull()
        if (pcm == null) { // slow internet: one retry, shorter text
            Thread.sleep(600L)
            pcm = runCatching {
                FenrirPreview.generatePcm(apiKey, direction + clean.take(140), persona.voiceName)
            }.getOrNull()
        }
        if (pcm == null) return false
        val player = PcmPlayer(onLevel = {}, onPlaybackStateChanged = {})
        return try {
            player.start()
            player.enqueue(pcm)
            player.awaitDrain(30_000L)
            true
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { player.stop() }
        }
    }
}
