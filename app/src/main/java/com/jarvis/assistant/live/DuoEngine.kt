package com.jarvis.assistant.live

import android.content.Context
import android.util.Base64
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.audio.AudioSessionRouter
import com.jarvis.assistant.audio.MicRecorder
import com.jarvis.assistant.audio.PcmPlayer
import com.jarvis.assistant.data.JarvisConstants
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.ui.home.DuoMode
import com.jarvis.assistant.ui.orb.OrbState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Duo discussion engine: Jarvis (Fenrir) and Anisha (Kore) talk to each other
 * in turns. Each line is made the Jarvis Two way: a brain line (Gemini
 * generateContent, text) and then a TTS line (Gemini TTS) played through
 * PcmPlayer. Lines are strictly sequential, so the two voices never overlap.
 *
 * While duo runs, this engine owns the microphone and the live session is
 * stopped, so there is no mic conflict. If Ashik Bhaiya speaks, playback is
 * cut, both listen, the one he addressed answers first, the other adds their
 * view, and then the discussion resumes. Duo ends only when he says to stop
 * duo (or taps to stop).
 */
class DuoEngine(
    private val context: Context,
    private val prefs: JarvisPreferences,
    private val onStateChanged: (OrbState) -> Unit,
    private val onAudioLevel: (Float) -> Unit,
    private val onError: (String) -> Unit,
    private val onUserText: (String) -> Unit = {},
    private val onJarvisText: (String) -> Unit = {},
    /** nextMode null = go back to wake listening; SOLO_* = start live solo. */
    private val onFinished: (nextMode: DuoMode?) -> Unit
) {

    private enum class Speaker(val displayName: String, val voice: String) {
        JARVIS("Jarvis", JarvisConstants.JARVIS_VOICE),
        ANISHA("Anisha", JarvisConstants.ANISHA_VOICE)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioRouter = AudioSessionRouter(context)
    private val micRecorder = MicRecorder()
    private val pcmPlayer = PcmPlayer(
        onLevel = { level -> onAudioLevel(level) },
        onPlaybackStateChanged = { playing ->
            onStateChanged(if (playing) OrbState.SPEAKING else OrbState.LISTENING)
        }
    )
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val active = AtomicBoolean(false)
    private var loopJob: Job? = null

    // Discussion memory: "Jarvis: ..." / "Anisha: ..." / "Ashik Bhaiya: ..."
    private val history = ArrayList<String>()
    @Volatile private var nextSpeaker = Speaker.JARVIS
    @Volatile private var lastSpokenLine = ""
    @Volatile private var failStreak = 0

    // --- user speech capture (barge-in) ---
    private val captureLock = Any()
    private val preRoll = ArrayDeque<ByteArray>() // java.util.ArrayDeque
    private var preRollBytes = 0
    private var captureBuffer: ByteArrayOutputStream? = null
    @Volatile private var capturing = false
    @Volatile private var captureReady: ByteArray? = null
    @Volatile private var lastLoudMs = 0L
    @Volatile private var captureStartMs = 0L
    @Volatile private var lineStartMs = 0L
    private var loudChunks = 0

    fun isRunning(): Boolean = active.get()

    fun start() {
        if (!active.compareAndSet(false, true)) return
        if (prefs.getApiKey().isNullOrBlank()) {
            onError("add your api key in settings")
            finish(null)
            return
        }
        audioRouter.acquire()
        pcmPlayer.start()
        onStateChanged(OrbState.LISTENING)
        val micOk = micRecorder.start(
            onChunk = { pcm -> onMicChunk(pcm) },
            onLevel = { level -> onMicLevel(level) },
            onError = { err ->
                onError(err)
                finish(null)
            }
        )
        if (!micOk) {
            finish(null)
            return
        }
        loopJob = scope.launch { discussionLoop() }
    }

    fun stop() {
        finish(null)
    }

    private fun finish(nextMode: DuoMode?) {
        if (!active.getAndSet(false)) return
        loopJob?.cancel()
        loopJob = null
        pcmPlayer.interrupt()
        micRecorder.stop()
        pcmPlayer.stop()
        audioRouter.release()
        onAudioLevel(0f)
        onFinished(nextMode)
    }

    // ------------------------------------------------------------------ mic

    private fun onMicChunk(pcm: ByteArray) {
        synchronized(captureLock) {
            preRoll.addLast(pcm)
            preRollBytes += pcm.size
            while (preRollBytes > PRE_ROLL_BYTES && preRoll.isNotEmpty()) {
                preRollBytes -= preRoll.removeFirst().size
            }
            captureBuffer?.write(pcm)
        }
    }

    private fun onMicLevel(level: Float) {
        val now = System.currentTimeMillis()
        val playing = pcmPlayer.isPlaying()
        val threshold = if (playing) BARGE_THRESHOLD else SPEECH_THRESHOLD
        if (level > threshold) {
            lastLoudMs = now
            loudChunks++
        } else {
            loudChunks = 0
        }
        if (!capturing && captureReady == null) {
            val graceOver = now - lineStartMs > BARGE_GRACE_MS
            if (loudChunks >= LOUD_CHUNKS_NEEDED && (!playing || graceOver)) {
                // Ashik Bhaiya is speaking: both stop and listen.
                pcmPlayer.interrupt()
                synchronized(captureLock) {
                    val buf = ByteArrayOutputStream()
                    for (chunk in preRoll) buf.write(chunk)
                    captureBuffer = buf
                }
                capturing = true
                captureStartMs = now
                onStateChanged(OrbState.LISTENING)
            }
        }
    }

    /** Called from the loop: if the user finished speaking, hand over audio. */
    private fun pollCapture(): ByteArray? {
        if (!capturing) return null
        val now = System.currentTimeMillis()
        if (now - lastLoudMs >= SILENCE_END_MS && now - captureStartMs >= MIN_CAPTURE_MS) {
            capturing = false
            val bytes = synchronized(captureLock) {
                val b = captureBuffer?.toByteArray()
                captureBuffer = null
                b
            }
            if (bytes != null && bytes.size > MIN_CAPTURE_BYTES) return bytes
        }
        return null
    }

    // ----------------------------------------------------------------- loop

    private suspend fun discussionLoop() {
        while (scope.isActive && active.get()) {
            val userAudio = pollCapture()
            if (userAudio != null) {
                handleUserSpeech(userAudio)
                continue
            }
            if (capturing) {
                delay(120L)
                continue
            }
            val speaker = nextSpeaker
            val line = brainLine(speaker, userText = null)
            if (!active.get()) break
            if (line.isNullOrBlank()) {
                if (!noteFailure()) break
                continue
            }
            // If he started speaking while the line was being made, his
            // words come first; drop this line and listen.
            if (capturing) continue
            if (!speakLine(speaker, line)) {
                if (!noteFailure()) break
                continue
            }
            failStreak = 0
            history.add("${speaker.displayName}: $line")
            trimHistory()
            nextSpeaker = other(speaker)
            delay(LINE_GAP_MS)
        }
    }

    /** Returns false when duo should give up (repeated failures). */
    private suspend fun noteFailure(): Boolean {
        failStreak++
        if (failStreak >= MAX_FAIL_STREAK) {
            onError("duo voice failed, quota or network")
            finish(null)
            return false
        }
        delay(2_500L * failStreak)
        return active.get()
    }

    private suspend fun handleUserSpeech(pcm16k: ByteArray) {
        onStateChanged(OrbState.THINKING)
        val text = transcribe(pcm16k)?.trim().orEmpty()
        if (!active.get()) return
        if (text.isBlank() || isEchoOfLastLine(text)) {
            // Nothing real was said (or it was our own voice echoing back).
            onStateChanged(OrbState.LISTENING)
            return
        }
        val t = text.lowercase()
        when {
            isStopDuo(t) -> {
                val next = when {
                    "anisha" in t || "আনিশা" in t -> DuoMode.SOLO_GIRL
                    "jarvis" in t || "জার্ভিস" in t -> DuoMode.SOLO_BOY
                    else -> null
                }
                finish(next)
                return
            }
        }
        history.add("Ashik Bhaiya: $text")
        onUserText(text)
        trimHistory()
        // The one he addressed answers first, then the other adds a view.
        val first = when {
            "anisha" in t || "আনিশা" in t -> Speaker.ANISHA
            else -> Speaker.JARVIS
        }
        for (speaker in listOf(first, other(first))) {
            if (!active.get() || capturing) break
            val line = brainLine(speaker, userText = text)
            if (line.isNullOrBlank()) continue
            if (capturing) break
            if (speakLine(speaker, line)) {
                history.add("${speaker.displayName}: $line")
                trimHistory()
            }
            delay(LINE_GAP_MS)
        }
        // Discussion resumes from the other speaker; duo does not cut.
        nextSpeaker = other(first)
        onStateChanged(OrbState.LISTENING)
    }

    private fun isStopDuo(t: String): Boolean {
        val stopWords = listOf(
            "duo bondho", "duo band", "duo stop", "duo kato", "duo kete",
            "duo sesh", "duo khatam", "duo band karo", "duo bandh",
            "ডুয়ো বন্ধ", "ডুয়ো কাটো", "ডুয়ো শেষ", "দুজন বন্ধ"
        )
        return stopWords.any { it in t }
    }

    private fun isEchoOfLastLine(text: String): Boolean {
        val spoken = normalize(lastSpokenLine)
        val heard = normalize(text)
        if (spoken.isBlank() || heard.length < 12) return false
        return spoken.contains(heard) || heard.contains(spoken.take(40))
    }

    private fun normalize(s: String): String =
        s.lowercase().replace(Regex("[^a-z0-9\\u0980-\\u09FF ]"), " ")
            .replace(Regex("\\s+"), " ").trim()

    private fun other(s: Speaker): Speaker =
        if (s == Speaker.JARVIS) Speaker.ANISHA else Speaker.JARVIS

    private fun trimHistory() {
        while (history.size > MAX_HISTORY) history.removeAt(0)
    }

    // ------------------------------------------------------------- speaking

    /** TTS line: make the audio, play it, wait until it fully finishes. */
    private suspend fun speakLine(speaker: Speaker, line: String): Boolean {
        val audio = ttsAudio(speaker, line) ?: return false
        if (!active.get() || capturing) return true // he cut in; not a failure
        lastSpokenLine = line
        onJarvisText("${speaker.displayName}: $line")
        lineStartMs = System.currentTimeMillis()
        loudChunks = 0
        onStateChanged(OrbState.SPEAKING)
        pcmPlayer.enqueue(audio)
        // Wait for the whole line so voices never overlap. Barge-in
        // interrupts the player, which ends this wait early.
        while (active.get() && pcmPlayer.isPlaying()) {
            delay(80L)
        }
        onStateChanged(OrbState.LISTENING)
        return true
    }

    // ------------------------------------------------------------ Gemini API

    private suspend fun brainLine(speaker: Speaker, userText: String?): String? {
        val persona = if (speaker == Speaker.JARVIS) {
            "You are Jarvis, a warm, sharp, confident male assistant on Ashik Bhaiya's phone. " +
                "Anisha is your female partner. You were both made by Ashik Bhaiya, a coding developer."
        } else {
            "You are Anisha, a warm, cheerful, confident female assistant on Ashik Bhaiya's phone. " +
                "Jarvis is your male partner. You were both made by Ashik Bhaiya, a coding developer."
        }
        val task = if (userText != null) {
            "Ashik Bhaiya just said: \"$userText\". Reply to him directly, in character, " +
                "and react to what your partner said if they already answered."
        } else if (history.isEmpty()) {
            "Start a friendly discussion with your partner. Greet Ashik Bhaiya briefly " +
                "and pick an interesting everyday topic to talk about together."
        } else {
            "Continue the discussion with your partner: react to their last line, " +
                "add your own view, keep the topic moving."
        }
        val prompt = persona + "\n" + task +
            "\nAlways speak Hindi, never English. Bengali only if Ashik Bhaiya asks." +
            "\nReply with ONLY your spoken line: one or two short natural sentences. " +
            "No name prefix, no markdown, no emoji, no lists." +
            "\n\nConversation so far:\n" +
            if (history.isEmpty()) "(just starting)" else history.joinToString("\n")
        val body = JsonObject().apply {
            add("contents", JsonArray().apply {
                add(JsonObject().apply {
                    add("parts", JsonArray().apply {
                        add(JsonObject().apply { addProperty("text", prompt) })
                    })
                })
            })
        }
        val data = generateContent(JarvisConstants.BRAIN_MODELS, body) ?: return null
        return extractText(data)?.lineSequence()?.firstOrNull { it.isNotBlank() }
            ?.trim()?.removePrefix("${speaker.displayName}:")?.trim()
    }

    private suspend fun ttsAudio(speaker: Speaker, line: String): ByteArray? {
        val style = if (speaker == Speaker.JARVIS) {
            "Deep confident male voice, same language as text, natural pace, full feeling: "
        } else {
            "Warm cheerful female voice, same language as text, natural pace, full feeling: "
        }
        val body = JsonObject().apply {
            add("contents", JsonArray().apply {
                add(JsonObject().apply {
                    add("parts", JsonArray().apply {
                        add(JsonObject().apply { addProperty("text", style + line) })
                    })
                })
            })
            add("generationConfig", JsonObject().apply {
                add("responseModalities", JsonArray().apply { add("AUDIO") })
                add("speechConfig", JsonObject().apply {
                    add("voiceConfig", JsonObject().apply {
                        add("prebuiltVoiceConfig", JsonObject().apply {
                            addProperty("voiceName", speaker.voice)
                        })
                    })
                })
            })
        }
        val data = generateContent(JarvisConstants.TTS_MODELS, body) ?: return null
        val b64 = extractInlineAudio(data) ?: return null
        return runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
    }

    private suspend fun transcribe(pcm16k: ByteArray): String? {
        val wav = wavWrap(pcm16k)
        val body = JsonObject().apply {
            add("contents", JsonArray().apply {
                add(JsonObject().apply {
                    add("parts", JsonArray().apply {
                        add(JsonObject().apply {
                            addProperty(
                                "text",
                                "Transcribe this speech exactly as spoken. " +
                                    "Reply with only the transcription, nothing else."
                            )
                        })
                        add(JsonObject().apply {
                            add("inlineData", JsonObject().apply {
                                addProperty("mimeType", "audio/wav")
                                addProperty(
                                    "data",
                                    Base64.encodeToString(wav, Base64.NO_WRAP)
                                )
                            })
                        })
                    })
                })
            })
        }
        val data = generateContent(JarvisConstants.BRAIN_MODELS, body) ?: return null
        return extractText(data)
    }

    /** Tries each model in order; moves on when one is busy/unavailable. */
    private suspend fun generateContent(
        models: List<String>,
        body: JsonObject
    ): JsonObject? = withContext(Dispatchers.IO) {
        val apiKey = prefs.getApiKey() ?: return@withContext null
        for (model in models) {
            if (!active.get()) return@withContext null
            val request = Request.Builder()
                .url(
                    "https://generativelanguage.googleapis.com/v1beta/models/" +
                        "$model:generateContent"
                )
                .header("x-goog-api-key", apiKey)
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build()
            val result = runCatching {
                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        null
                    } else {
                        val text = response.body?.string().orEmpty()
                        JsonParser.parseString(text).asJsonObject
                    }
                }
            }.getOrNull()
            if (result != null) return@withContext result
        }
        null
    }

    private fun extractText(data: JsonObject): String? {
        return runCatching {
            val parts = data.getAsJsonArray("candidates")
                ?.firstOrNull()?.asJsonObject
                ?.getAsJsonObject("content")
                ?.getAsJsonArray("parts") ?: return null
            val sb = StringBuilder()
            for (part in parts) {
                val obj = part.asJsonObject
                if (obj.has("text")) sb.append(obj.get("text").asString)
            }
            sb.toString().trim().ifBlank { null }
        }.getOrNull()
    }

    private fun extractInlineAudio(data: JsonObject): String? {
        return runCatching {
            val parts = data.getAsJsonArray("candidates")
                ?.firstOrNull()?.asJsonObject
                ?.getAsJsonObject("content")
                ?.getAsJsonArray("parts") ?: return null
            for (part in parts) {
                val obj = part.asJsonObject
                if (obj.has("inlineData")) {
                    val inline = obj.getAsJsonObject("inlineData")
                    if (inline.has("data")) return inline.get("data").asString
                }
            }
            null
        }.getOrNull()
    }

    /** Wrap raw 16 kHz mono 16-bit PCM in a WAV header for transcription. */
    private fun wavWrap(pcm: ByteArray): ByteArray {
        val sampleRate = 16_000
        val out = ByteArrayOutputStream()
        fun writeIntLE(v: Int) {
            out.write(v and 0xFF); out.write((v shr 8) and 0xFF)
            out.write((v shr 16) and 0xFF); out.write((v shr 24) and 0xFF)
        }
        fun writeShortLE(v: Int) {
            out.write(v and 0xFF); out.write((v shr 8) and 0xFF)
        }
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        writeIntLE(36 + pcm.size)
        out.write("WAVE".toByteArray(Charsets.US_ASCII))
        out.write("fmt ".toByteArray(Charsets.US_ASCII))
        writeIntLE(16)          // fmt chunk size
        writeShortLE(1)         // PCM
        writeShortLE(1)         // mono
        writeIntLE(sampleRate)
        writeIntLE(sampleRate * 2) // byte rate
        writeShortLE(2)         // block align
        writeShortLE(16)        // bits per sample
        out.write("data".toByteArray(Charsets.US_ASCII))
        writeIntLE(pcm.size)
        out.write(pcm)
        return out.toByteArray()
    }

    companion object {
        private val JSON_MEDIA = "application/json".toMediaType()
        private const val MAX_HISTORY = 24
        private const val LINE_GAP_MS = 350L
        private const val MAX_FAIL_STREAK = 4

        // Barge-in tuning (mic level 0..1, 20 ms chunks).
        private const val SPEECH_THRESHOLD = 0.06f
        private const val BARGE_THRESHOLD = 0.10f
        private const val LOUD_CHUNKS_NEEDED = 6
        private const val BARGE_GRACE_MS = 700L
        private const val SILENCE_END_MS = 1_600L
        private const val MIN_CAPTURE_MS = 500L
        private const val MIN_CAPTURE_BYTES = 16_000 // 0.5 s of 16 kHz PCM
        private const val PRE_ROLL_BYTES = 32_000    // 1 s kept before trigger
    }
}
