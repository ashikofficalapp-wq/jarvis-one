package com.jarvis.assistant.wake

import android.content.Context
import android.os.Process
import android.os.SystemClock
import com.google.gson.JsonParser
import org.vosk.Recognizer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Re-wake detector for INSIDE a live session: while Fenrir is
 * speaking (or a tool is running), the standby wake engine is off,
 * so the live mic PCM is tapped into this Vosk recognizer instead.
 * Hearing "hey jarvis" again interrupts the current speech/tools and
 * restarts from the beginning with the greeting (the session owns
 * that restart; this class only detects).
 *
 * Echo safety: the mic PCM fed here is already AEC + noise-suppressed
 * + gain-limited by MicRecorder, and the greeting itself contains no
 * wake phrase. On top of that the bar is stricter than standby wake:
 *  - "hey jarvis" needs a sustained partial (several consecutive
 *    ~60 ms reads at the start of the segment, per-word confidence
 *    >= 0.68 when Vosk provides it, longer sustain when it does not)
 *    or a final result with both words >= 0.68;
 *  - plain "jarvis" only counts as an exact final segment with
 *    confidence >= 0.85 - plain partials never fire (the Bengali
 *    force-map shape), so Fenrir saying "Jarvis" in a reply, heard
 *    as residual echo, does not restart the session;
 *  - a minimum mic level must be present in the sustain window, so
 *    silence force-mapping cannot fire it, while a quiet close
 *    "hey jarvis" over Fenrir still can (AEC has removed Fenrir,
 *    the gain limiter has lifted the quiet voice);
 *  - after firing, detection is suppressed briefly and queued audio
 *    dropped, so the tail of the same utterance cannot re-fire.
 *
 * The recognizer runs on its own thread fed by a bounded queue:
 * feed() from the mic thread never blocks, stale audio is dropped
 * rather than detected late. If the Vosk model is not on the phone
 * yet the detector stays inactive (the session's transcription
 * fallback covers that case); it never downloads anything.
 */
class ReWakeDetector(
    private val context: Context,
    /** Fires with the assistant called by name (same or another). */
    private val onReWake: (com.jarvis.assistant.data.Persona) -> Unit
) {

    private data class TimedPcm(val atMs: Long, val level: Float, val pcm: ByteArray)

    private val running = AtomicBoolean(false)
    private val active = AtomicBoolean(false)
    private val queue = LinkedBlockingQueue<TimedPcm>(QUEUE_CAPACITY)
    @Volatile private var ignoreUntilMs = 0L
    @Volatile private var resetRequested = false
    private var thread: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        ignoreUntilMs = 0L
        queue.clear()
        val t = Thread({ runLoop() }, "JarvisReWake")
        thread = t
        t.start()
    }

    fun stop() {
        running.set(false)
        active.set(false)
        queue.clear()
        val t = thread
        thread = null
        if (t != null && t != Thread.currentThread()) {
            t.interrupt()
            runCatching { t.join(400) }
        }
    }

    /** True once the recognizer is actually listening. */
    fun isActive(): Boolean = active.get()

    /** Mic thread: non-blocking tap. Only called while Fenrir speaks
     *  or a tool runs, so listening-state speech is never double-heard. */
    fun feed(pcm: ByteArray, level: Float, atMs: Long) {
        if (!active.get()) return
        if (atMs < ignoreUntilMs) return
        val item = TimedPcm(atMs, level, pcm)
        if (!queue.offer(item)) {
            queue.poll() // drop stale, keep the freshest speech
            queue.offer(item)
        }
    }

    /** Drop queued audio and ignore detections for [durationMs]
     *  (after a restart, so the triggering utterance cannot re-fire). */
    /** Speaking/tool episode ended: drop the partial segment so the
     *  next episode never combines with stale audio. */
    fun resetSegment() {
        resetRequested = true
        queue.clear()
    }

    fun suppressFor(durationMs: Long) {
        ignoreUntilMs = SystemClock.elapsedRealtime() + durationMs
        queue.clear()
    }

    private fun runLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        var recognizer: Recognizer? = null
        try {
            if (!VoskModelLoader.isModelReady(context)) return
            val model = runCatching {
                VoskModelLoader.loadOrGet(context) { !running.get() }
            }.getOrNull() ?: return
            if (!running.get()) return
            val rec = runCatching {
                Recognizer(model, SAMPLE_RATE.toFloat(), GRAMMAR)
                    .apply { setWords(true) }
            }.getOrNull() ?: return
            recognizer = rec
            active.set(true)

            var pending = ByteArray(0)
            var pendingMaxLevel = 0f
            var partialStreak = 0
            var streakLevelOk = false
            while (running.get()) {
                val item = queue.poll(100, TimeUnit.MILLISECONDS)
                if (resetRequested) {
                    resetRequested = false
                    pending = ByteArray(0)
                    pendingMaxLevel = 0f
                    partialStreak = 0
                    streakLevelOk = false
                    runCatching { rec.reset() }
                }
                if (item == null) continue
                val now = SystemClock.elapsedRealtime()
                if (item.atMs < ignoreUntilMs || now - item.atMs > MAX_CHUNK_AGE_MS) {
                    // Suppressed or stale: reset the segment so old
                    // audio can never combine into a late detection.
                    pending = ByteArray(0)
                    pendingMaxLevel = 0f
                    partialStreak = 0
                    streakLevelOk = false
                    runCatching { rec.reset() }
                    continue
                }
                pending = pending + item.pcm
                if (item.level > pendingMaxLevel) pendingMaxLevel = item.level
                if (pending.size < AGGREGATE_BYTES) continue
                val chunk = pending
                val chunkLevel = pendingMaxLevel
                pending = ByteArray(0)
                pendingMaxLevel = 0f

                if (rec.acceptWaveForm(chunk, chunk.size)) {
                    partialStreak = 0
                    streakLevelOk = false
                    val (text, confs) = extractFinal(rec.result)
                    val finalPersona = finalReWakePersona(text, confs)
                    if (finalPersona != null) {
                        fire(finalPersona)
                        runCatching { rec.reset() }
                    }
                } else {
                    val (partial, confs) = extractPartial(rec.partialResult)
                    val partialPersona = partialCandidatePersona(partial, confs)
                    if (partialPersona != null) {
                        partialStreak++
                        if (chunkLevel > MIN_LEVEL) streakLevelOk = true
                        val sustainNeeded = if (confs.isNotEmpty()) {
                            PARTIAL_SUSTAIN_WITH_CONF
                        } else {
                            PARTIAL_SUSTAIN_NO_CONF
                        }
                        if (partialStreak >= sustainNeeded && streakLevelOk) {
                            partialStreak = 0
                            streakLevelOk = false
                            fire(partialPersona)
                            runCatching { rec.reset() }
                        }
                    } else {
                        partialStreak = 0
                        streakLevelOk = false
                    }
                }
            }
        } catch (_: InterruptedException) {
            // stop() interrupted the queue poll: normal shutdown.
        } catch (_: Throwable) {
            // Detector failure must never kill the live session; the
            // transcription fallback remains.
        } finally {
            active.set(false)
            runCatching { recognizer?.close() }
        }
    }

    private fun fire(persona: com.jarvis.assistant.data.Persona) {
        suppressFor(SUPPRESS_AFTER_FIRE_MS)
        runCatching { onReWake(persona) }
    }

    /** "hey <name>" at the segment start (trailing words allowed),
     *  wake words confident when confidences exist. Returns the
     *  assistant called, or null. Aliases match WakeMatcher:
     *  "a nisha" = Anisha, "cut us" = Kuttus, "my a" = Maya. */
    private fun partialCandidatePersona(
        partialText: String?,
        wordConfidences: List<Double>
    ): com.jarvis.assistant.data.Persona? {
        val tokens = normalize(partialText) ?: return null
        for ((phrase, persona) in HEY_PHRASES) {
            if (tokens.size < phrase.size) continue
            if (tokens.subList(0, phrase.size) != phrase) continue
            if (wordConfidences.isEmpty()) return persona
            return if (wordConfidences.size >= phrase.size &&
                wordConfidences.take(phrase.size).all { it >= MIN_CONF_HEY_JARVIS }
            ) persona else null
        }
        return null
    }

    private fun finalReWakePersona(
        text: String,
        confs: List<Double>
    ): com.jarvis.assistant.data.Persona? {
        val tokens = normalize(text) ?: return null
        for ((phrase, persona) in HEY_PHRASES) {
            if (tokens.size >= phrase.size &&
                tokens.subList(0, phrase.size) == phrase
            ) {
                return if (confs.size >= phrase.size &&
                    confs.take(phrase.size).all { it >= MIN_CONF_HEY_JARVIS }
                ) persona else null
            }
        }
        // Bare name: exact segment only, very confident only, so the
        // speaking assistant saying a name as echo never restarts.
        if (tokens.size == 1) {
            val persona = BARE_NAMES[tokens[0]] ?: return null
            return if (confs.size >= 1 && confs[0] >= MIN_CONF_PLAIN_JARVIS) {
                persona
            } else null
        }
        return null
    }

    private fun normalize(raw: String?): List<String>? {
        val text = raw?.trim()?.lowercase()
            ?.replace(Regex("""\s+"""), " ").orEmpty()
        if (text.isEmpty()) return null
        if (text.any { it.code in 0x0980..0x09FF }) return null
        return text.split(" ").filter { it.isNotEmpty() }
    }

    private fun extractFinal(jsonResult: String?): Pair<String, List<Double>> {
        if (jsonResult.isNullOrBlank()) return "" to emptyList()
        return runCatching {
            val obj = JsonParser.parseString(jsonResult).asJsonObject
            val words = obj.getAsJsonArray("result")
            if (words != null && words.size() > 0) {
                val tokens = ArrayList<String>(words.size())
                val confs = ArrayList<Double>(words.size())
                for (el in words) {
                    if (!el.isJsonObject) return@runCatching Pair("", emptyList<Double>())
                    val w = el.asJsonObject
                    val word = w.get("word")?.takeIf { it.isJsonPrimitive }?.asString
                        ?: return@runCatching Pair("", emptyList<Double>())
                    val conf = w.get("conf")?.takeIf { it.isJsonPrimitive }?.asDouble
                        ?: return@runCatching Pair("", emptyList<Double>())
                    tokens.add(word.lowercase())
                    confs.add(conf)
                }
                Pair(tokens.joinToString(" "), confs as List<Double>)
            } else {
                val text = obj.get("text")?.takeIf { it.isJsonPrimitive }
                    ?.asString?.trim()?.lowercase().orEmpty()
                Pair(text, emptyList<Double>())
            }
        }.getOrDefault(Pair("", emptyList<Double>()))
    }

    private fun extractPartial(jsonResult: String?): Pair<String?, List<Double>> {
        if (jsonResult.isNullOrBlank()) return null to emptyList()
        return runCatching {
            val obj = JsonParser.parseString(jsonResult).asJsonObject
            val text = obj.get("partial")?.takeIf { it.isJsonPrimitive }?.asString
                ?.trim()?.lowercase()?.replace(Regex("""\s+"""), " ")
            val words = obj.getAsJsonArray("result")
            val confs = if (words != null && words.size() > 0) {
                words.mapNotNull { el ->
                    el.takeIf { it.isJsonObject }?.asJsonObject
                        ?.get("conf")?.takeIf { it.isJsonPrimitive }?.asDouble
                }
            } else {
                emptyList()
            }
            val wordCount = text?.split(" ")?.count { it.isNotEmpty() } ?: 0
            text to if (confs.size == wordCount) confs else emptyList()
        }.getOrDefault(null to emptyList())
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val GRAMMAR =
            """["hey jarvis","jarvis","hey angel","angel","hey maya","maya",""" +
            """"hey my a","hey anisha","anisha","hey a nisha","hey kuttus","kuttus",""" +
            """"hey cut us","[unk]"]"""
        private val HEY_PHRASES: List<Pair<List<String>, com.jarvis.assistant.data.Persona>> =
            listOf(
                listOf("hey", "jarvis") to com.jarvis.assistant.data.Persona.JARVIS,
                listOf("hey", "angel") to com.jarvis.assistant.data.Persona.ANGEL,
                listOf("hey", "maya") to com.jarvis.assistant.data.Persona.MAYA,
                listOf("hey", "my", "a") to com.jarvis.assistant.data.Persona.MAYA,
                listOf("hey", "anisha") to com.jarvis.assistant.data.Persona.ANISHA,
                listOf("hey", "a", "nisha") to com.jarvis.assistant.data.Persona.ANISHA,
                listOf("hey", "kuttus") to com.jarvis.assistant.data.Persona.KUTTUS,
                listOf("hey", "cut", "us") to com.jarvis.assistant.data.Persona.KUTTUS
            ).sortedByDescending { it.first.size }
        private val BARE_NAMES: Map<String, com.jarvis.assistant.data.Persona> = mapOf(
            "jarvis" to com.jarvis.assistant.data.Persona.JARVIS,
            "angel" to com.jarvis.assistant.data.Persona.ANGEL,
            "maya" to com.jarvis.assistant.data.Persona.MAYA,
            "anisha" to com.jarvis.assistant.data.Persona.ANISHA,
            "kuttus" to com.jarvis.assistant.data.Persona.KUTTUS
        )
        /** ~60 ms of 16 kHz mono 16-bit per recognizer read. */
        private const val AGGREGATE_BYTES = 1920
        private const val QUEUE_CAPACITY = 75 // 1.5 s of 20 ms chunks
        private const val MAX_CHUNK_AGE_MS = 1_500L
        // Post-gain mic level: quiet close speech clears this after
        // the gain limiter; pure silence / faint echo residue does not
        // sustain a detection on its own.
        private const val MIN_LEVEL = 0.01f
        private const val MIN_CONF_HEY_JARVIS = 0.68
        private const val MIN_CONF_PLAIN_JARVIS = 0.85
        private const val PARTIAL_SUSTAIN_WITH_CONF = 3 // ~180 ms
        private const val PARTIAL_SUSTAIN_NO_CONF = 4 // ~240 ms
        private const val SUPPRESS_AFTER_FIRE_MS = 1_500L
    }
}
