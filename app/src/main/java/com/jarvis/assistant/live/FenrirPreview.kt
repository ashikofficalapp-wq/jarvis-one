package com.jarvis.assistant.live

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Base64
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.data.JarvisConstants
import java.net.HttpURLConnection
import java.net.URL

/**
 * Online Fenrir generation with the user's own key (gemini TTS model,
 * Fenrir voice only). The style preview plays its line from memory;
 * [FenrirClipCache] reuses [generatePcm] to cache the wake greeting
 * and common local announcements as Fenrir PCM on the phone, so wake
 * answers instantly offline with no other voice ever. The API key
 * travels in the x-goog-api-key header, never in the URL.
 */
object FenrirPreview {

    private const val MIN_PCM_BYTES = 1000

    /** Plain reason for the last voice failure (HTTP status/message),
     *  shown to the user instead of a generic internet guess. */
    @Volatile var lastError: String? = null
        private set

    private fun noteError(code: Int, body: String?) {
        val msg = runCatching {
            val e = JsonParser.parseString(body ?: "").asJsonObject
                .getAsJsonObject("error")
            val status = e?.get("status")?.asString ?: ""
            val message = e?.get("message")?.asString ?: ""
            (status + " " + message).trim()
        }.getOrNull().orEmpty()
        lastError = ("HTTP " + code + " " + msg).trim().take(180)
        android.util.Log.w("JarvisVoice", lastError ?: "")
    }

    /** Blocking; call from a background thread. True only if audio played. */
    fun previewStyle(apiKey: String, style: String): Boolean {
        if (apiKey.isBlank()) return false
        val safeStyle = if (style in JarvisConstants.FENRIR_STYLES) style else "Fun"
        val phrase = JarvisConstants.fenrirStyleDirection(safeStyle) +
            JarvisConstants.FENRIR_PREVIEW_LINE_HINDI
        val pcm = runCatching { generatePcm(apiKey, phrase) }.getOrNull() ?: return false
        return playPcm(pcm)
    }

    /** Blocking; background thread only. 24 kHz mono 16-bit PCM for
     *  [phrase] in [voiceName] (persona voices only; anything else
     *  falls back to Fenrir), or null on any failure. */
    internal fun generatePcm(
        apiKey: String,
        phrase: String,
        voiceName: String = JarvisConstants.DEFAULT_VOICE
    ): ByteArray? {
        val safeVoice = JarvisConstants.ALL_VOICES.firstOrNull {
            it.equals(voiceName.trim(), ignoreCase = true)
        } ?: JarvisConstants.DEFAULT_VOICE
        // Direction prefix ("Say in a fun tone: ...") is style, not
        // transcript, on the new model: split it out.
        val colon = phrase.indexOf(": ")
        val style = if (phrase.startsWith("Say ") && colon in 1..90)
            phrase.substring(4, colon).removePrefix("in a ").trim() else null
        val text = if (style != null) phrase.substring(colon + 2).trim() else phrase
        // 1) Current model: gemini-3.8-flash-tts, Interactions API.
        runCatching { generateInteractions(apiKey, text, style, safeVoice) }
            .getOrNull()?.let { lastError = null; return it }
        // 2) Preview models, generateContent AUDIO (shutdown
        //    2027-01-30; still answering, quota may differ).
        for (model in listOf(
            "gemini-3.1-flash-tts-preview", "gemini-2.5-flash-preview-tts"
        )) {
            runCatching { generateLegacy(apiKey, phrase, safeVoice, model) }
                .getOrNull()?.let { lastError = null; return it }
        }
        return null
    }

    private fun postJson(apiKey: String, url: String, body: String): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 45000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-goog-api-key", apiKey)
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.readText()
            if (code !in 200..299) { noteError(code, text); return null }
            return text
        } catch (t: Throwable) {
            lastError = "network: " + (t.message ?: t.javaClass.simpleName)
            android.util.Log.w("JarvisVoice", lastError ?: "")
            return null
        } finally { conn.disconnect() }
    }

    /** gemini-3.8-flash-tts via POST /v1beta/interactions.
     *  Audio base64 in steps[].content[].data, WAV by default. */
    private fun generateInteractions(
        apiKey: String, text: String, style: String?, voice: String
    ): ByteArray? {
        val content = JsonObject().apply {
            addProperty("type", "text")
            addProperty("text", text)
            if (!style.isNullOrBlank()) add("annotations", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("type", "speech_metadata")
                    addProperty("style", style)
                })
            })
        }
        val body = JsonObject().apply {
            addProperty("model", "gemini-3.8-flash-tts")
            add("input", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("type", "user_input")
                    add("content", JsonArray().apply { add(content) })
                })
            })
            add("response_format", JsonObject().apply {
                addProperty("type", "audio")
            })
            add("generation_config", JsonObject().apply {
                add("speech_config", JsonArray().apply {
                    add(JsonObject().apply { addProperty("voice", voice) })
                })
            })
        }.toString()
        val json = postJson(apiKey,
            "https://generativelanguage.googleapis.com/v1beta/interactions",
            body) ?: return null
        val root = JsonParser.parseString(json).asJsonObject
        var b64: String? = null
        var mime = ""
        root.getAsJsonArray("steps")?.forEach { step ->
            step.asJsonObject.getAsJsonArray("content")?.forEach { c ->
                val o = c.asJsonObject
                if (o.has("data")) {
                    b64 = o.get("data").asString
                    mime = o.get("mime_type")?.asString
                        ?: o.get("mimeType")?.asString ?: ""
                }
            }
        }
        if (b64 == null) {
            b64 = root.getAsJsonObject("output_audio")?.get("data")?.asString
        }
        val raw = Base64.decode(b64 ?: return null, Base64.DEFAULT)
        val pcm = wavToPcm(raw)
        if (pcm == null) lastError = "audio format bujhlam na: " + mime
        return if (pcm != null && pcm.size > MIN_PCM_BYTES) pcm else null
    }

    /** WAV (RIFF) -> raw 16-bit PCM; raw PCM passes through. */
    private fun wavToPcm(raw: ByteArray): ByteArray? {
        if (raw.size < 44 || raw[0] != 'R'.code.toByte() ||
            raw[1] != 'I'.code.toByte()) {
            return if (raw.size % 2 == 0) raw else null
        }
        var off = 12
        while (off + 8 <= raw.size) {
            val id = String(raw, off, 4, Charsets.US_ASCII)
            val size = (raw[off + 4].toInt() and 0xff) or
                ((raw[off + 5].toInt() and 0xff) shl 8) or
                ((raw[off + 6].toInt() and 0xff) shl 16) or
                ((raw[off + 7].toInt() and 0xff) shl 24)
            if (id == "data") {
                val end = minOf(raw.size, off + 8 + size)
                val pcm = raw.copyOfRange(off + 8, end)
                return if (pcm.size % 2 == 0) pcm
                    else pcm.copyOf(pcm.size - 1)
            }
            off += 8 + size + (size % 2)
        }
        return null
    }

    private fun generateLegacy(
        apiKey: String, phrase: String, voice: String, model: String
    ): ByteArray? {
        val body = JsonObject().apply {
            add("contents", JsonArray().apply {
                add(JsonObject().apply {
                    add("parts", JsonArray().apply {
                        add(JsonObject().apply { addProperty("text", phrase) })
                    })
                })
            })
            add("generationConfig", JsonObject().apply {
                add("responseModalities", JsonArray().apply { add("AUDIO") })
                add("speechConfig", JsonObject().apply {
                    add("voiceConfig", JsonObject().apply {
                        add("prebuiltVoiceConfig", JsonObject().apply {
                            addProperty("voiceName", voice)
                        })
                    })
                })
            })
        }.toString()
        val json = postJson(apiKey,
            "https://generativelanguage.googleapis.com/v1beta/models/" +
                model + ":generateContent", body) ?: return null
        val b64 = JsonParser.parseString(json).asJsonObject
            .getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
            ?.getAsJsonObject("content")?.getAsJsonArray("parts")
            ?.firstOrNull { it.asJsonObject.has("inlineData") }
            ?.asJsonObject?.getAsJsonObject("inlineData")
            ?.get("data")?.asString ?: return null
        val pcm = Base64.decode(b64, Base64.DEFAULT)
        return if (pcm.size > MIN_PCM_BYTES && pcm.size % 2 == 0) pcm else null
    }

    /** Play Fenrir PCM (24 kHz mono 16-bit) from memory. */
    private fun playPcm(pcm: ByteArray): Boolean {
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(24000)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                )
                .setBufferSizeInBytes(pcm.size)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
        }.getOrNull() ?: return false
        return try {
            if (track.state != AudioTrack.STATE_INITIALIZED) return false
            if (track.write(pcm, 0, pcm.size) < pcm.size) return false
            track.play()
            Thread.sleep((pcm.size / 48L) + 300L)
            true
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }
}
