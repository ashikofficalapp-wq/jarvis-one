package com.jarvis.assistant.wake

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioManager
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import com.google.gson.JsonParser
import com.jarvis.assistant.audio.SoftGainLimiter
import org.vosk.Recognizer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Offline wake-word listener using Vosk constrained grammar on a custom
 * 16 kHz AudioRecord. start() is asynchronous: model download/init happens
 * on the wake thread, so stopSync() never blocks behind a download (the
 * download itself is cancellable). The wake thread always releases the
 * recorder/recognizer/AGC in its finally block - no leaked mic on the
 * wake, error, or stop paths.
 *
 * Stop/start race: every start/stop bumps a generation token. A wake
 * thread only ever releases its OWN recorder/recognizer/AGC (kept in
 * locals), only clears shared fields that still point at its own
 * resources, and only fires callbacks / clears [active] while its
 * generation is still current - so a slow old thread finishing after a
 * new start can neither release the new recorder nor fire a stale wake.
 */
class WakeWordEngine(private val context: Context) {

    private val active = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)
    private val generation = AtomicInteger(0)
    private val lock = Any()

    private var wakeThread: Thread? = null
    private var wakeThreadGen = -1
    // Shared handles exist only so stopSync() can stop the current
    // recorder; ownership stays with the wake thread that created them.
    private var audioRecord: AudioRecord? = null
    private var recognizer: Recognizer? = null
    private var agc: AutomaticGainControl? = null
    private var ns: NoiseSuppressor? = null
    private var aec: AcousticEchoCanceler? = null
    private var resourceGen = -1

    fun start(
        onWakeDetected: () -> Unit,
        onError: (String) -> Unit,
        onStatus: (String) -> Unit = {}
    ): Boolean {
        synchronized(lock) {
            if (active.get()) return true
            active.set(true)
            cancelled.set(false)
            val gen = generation.incrementAndGet()
            val thread = Thread(
                { runWakeLoop(gen, onWakeDetected, onError, onStatus) },
                "JarvisWakeWord"
            )
            wakeThread = thread
            wakeThreadGen = gen
            thread.start()
            return true
        }
    }

    /**
     * Stops listening. Cancels any in-progress model download and stops the
     * recorder so the mic is free for a live session; joins briefly but
     * never blocks indefinitely (the wake thread finishes cleanup itself).
     */
    fun stopSync() {
        val threadToJoin: Thread?
        val stoppedGen: Int
        synchronized(lock) {
            // Invalidate the running generation first: from here its loop
            // exits, its callbacks are suppressed, and its finally block
            // must not touch any newer generation's resources.
            stoppedGen = generation.incrementAndGet()
            cancelled.set(true)
            active.set(false)
            runCatching { audioRecord?.stop() }
            threadToJoin = wakeThread
            wakeThread = null
            wakeThreadGen = -1
        }
        if (threadToJoin != null && threadToJoin != Thread.currentThread()) {
            runCatching { threadToJoin.join(1200) }
            if (!threadToJoin.isAlive) releaseSharedResources(stoppedGen - 1)
            // If still alive (e.g. stuck in a network read), its finally
            // block releases its own resources; the recorder is stopped.
        } else {
            releaseSharedResources(stoppedGen - 1)
        }
    }

    private fun isCurrent(gen: Int): Boolean =
        gen == generation.get() && !cancelled.get()

    fun isRunning(): Boolean = active.get()

    private fun runWakeLoop(
        gen: Int,
        onWakeDetected: () -> Unit,
        onError: (String) -> Unit,
        onStatus: (String) -> Unit
    ) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        var wakeMatch: WakeMatcher.WakeMatch? = null
        var error: String? = null
        // This generation's own resources; released only by this thread.
        var localRecognizer: Recognizer? = null
        var localRecord: AudioRecord? = null
        var localAgc: AutomaticGainControl? = null
        var localNs: NoiseSuppressor? = null
        var localAec: AcousticEchoCanceler? = null
        // Strong wake gain so even a quiet "hey jarvis" reaches Vosk
        // loud enough; the lowered noise floor still keeps pure
        // silence from being amplified into a force-mapped phrase.
        val gainLimiter = SoftGainLimiter(
            targetRms = 3000.0,
            maxGainNoAgc = 8.0,
            maxGainWithAgc = 4.5,
            noiseFloorRms = 10.0
        )
        try {
            val model = try {
                VoskModelLoader.loadOrGet(context, onStatus) { !isCurrent(gen) }
            } catch (_: Throwable) {
                if (isCurrent(gen)) {
                    error = "wake model download failed - check internet, reopen jarvis"
                }
                throw WakeAbort()
            }
            if (!isCurrent(gen)) throw WakeAbort()

            // Wake phrases plus direct-router command words, so a clear
            // command in the same breath ("hey jarvis torch on",
            // "jarvis open facebook") reaches the on-phone router with
            // no server turn. Wake rules are unchanged: phrase at the
            // start, strict confidence, Bengali speech never wakes.
            // Five assistants wake by name. "anisha"/"kuttus" (and
            // possibly "maya") may be out of the small English model's
            // vocabulary, so phonetic in-vocabulary aliases ride along:
            // "a nisha" = Anisha, "cut us" = Kuttus, "my a" = Maya. An OOV
            // grammar word never matches (phrase degrades to "hey",
            // which WakeMatcher rejects), so aliases are the reliable
            // path; bare aliases need higher confidence in the matcher.
            val grammar = """["hey jarvis","jarvis","hey angel","angel",""" +
                """"hey maya","maya","hey my a","my a","hey anisha","anisha",""" +
                """"hey a nisha","a nisha","hey kuttus","kuttus","hey cut us","cut us",""" +
                """"torch on","torch off",""" +
                """"flashlight on","flashlight off","battery","volume up",""" +
                """"volume down","brightness up","brightness down",""" +
                """"open facebook","open youtube","open whatsapp",""" +
                """"open messenger","open instagram","open telegram",""" +
                """"open chrome","open camera","facebook","youtube",""" +
                """"whatsapp","messenger","instagram","telegram","chrome",""" +
                """"camera","gallery","settings","time","date","[unk]"]"""
            val rec = try {
                Recognizer(model, SAMPLE_RATE.toFloat(), grammar).apply { setWords(true) }
            } catch (_: Throwable) {
                error = "wake init failed"
                throw WakeAbort()
            }
            localRecognizer = rec

            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                error = "mic unavailable"
                throw WakeAbort()
            }
            val bufferSize = maxOf(minBuf, READ_BYTES * 4)
            val record = openAndStartRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, bufferSize)
                ?: openAndStartRecord(MediaRecorder.AudioSource.MIC, bufferSize)
            if (record == null) {
                error = "wake mic failed"
                throw WakeAbort()
            }
            localRecord = record

            synchronized(lock) {
                // Publish for stopSync only while still the current
                // generation; never overwrite a newer generation's handles.
                if (gen == generation.get()) {
                    recognizer = rec
                    audioRecord = record
                    resourceGen = gen
                }
            }
            gainLimiter.reset()
            gainLimiter.agcActive = false
            if (AutomaticGainControl.isAvailable()) {
                runCatching {
                    val created = AutomaticGainControl.create(record.audioSessionId)
                        ?.apply { enabled = true }
                    localAgc = created
                    synchronized(lock) {
                        if (gen == generation.get()) agc = created
                    }
                    gainLimiter.agcActive = created?.enabled == true
                }
            }
            // Noise suppression + echo cancel on the wake mic too (was
            // AGC only): room noise / TV / Jarvis's own speaker must not
            // bury a quiet wake phrase or force-map into one. Quiet
            // speech is lifted after this by the gain limiter.
            if (NoiseSuppressor.isAvailable()) {
                runCatching {
                    val created = NoiseSuppressor.create(record.audioSessionId)
                        ?.apply { enabled = true }
                    localNs = created
                    synchronized(lock) {
                        if (gen == generation.get()) ns = created
                    }
                }
            }
            if (AcousticEchoCanceler.isAvailable()) {
                runCatching {
                    val created = AcousticEchoCanceler.create(record.audioSessionId)
                        ?.apply { enabled = true }
                    localAec = created
                    synchronized(lock) {
                        if (gen == generation.get()) aec = created
                    }
                }
            }
            if (!isCurrent(gen)) throw WakeAbort()

            val buffer = ByteArray(READ_BYTES)
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE)
                as? AudioManager
            var mediaActive = false
            var mediaCheckReads = 0
            var errorReads = 0
            // Streak is keyed on the wake phrase only, not the full
            // partial text: "hey jarvis" -> "hey jarvis open ..." as the
            // command arrives must keep the same streak.
            var partialKey: String? = null
            var partialStreak = 0
            var continuousSpeechMs = 0L
            var silenceMs = 0L
            while (active.get() && isCurrent(gen)) {
                val read = runCatching { record.read(buffer, 0, buffer.size) }
                    .getOrDefault(-1)
                if (read <= 0) {
                    if (active.get() && isCurrent(gen)) {
                        if (++errorReads >= 50) {
                            error = "wake mic stopped - restarting"
                            break
                        }
                        Thread.sleep(10)
                    }
                    continue
                }
                errorReads = 0
                val level = gainLimiter.process(buffer, read)
                // TV / monologue guard: speech that has run continuously
                // for a long stretch before the phrase is treated strictly.
                if (level > SPEECH_LEVEL) {
                    continuousSpeechMs += READ_MS
                    silenceMs = 0L
                } else {
                    silenceMs += READ_MS
                    if (silenceMs >= SEGMENT_RESET_SILENCE_MS) continuousSpeechMs = 0L
                }
                val strict = continuousSpeechMs >= STRICT_AFTER_MS
                // Video/media playing: check twice a second. While it
                // plays, media sound itself keeps continuousSpeechMs
                // high (strict forever) and masks a quiet call, so
                // hey-form wakes get the media path in the matcher and
                // a longer partial sustain below; bare names stay
                // rejected, so video dialogue still cannot wake alone.
                if (++mediaCheckReads >= 10) {
                    mediaCheckReads = 0
                    mediaActive = runCatching {
                        audioManager?.isMusicActive == true
                    }.getOrDefault(false)
                    gainLimiter.mediaBoost = mediaActive
                }

                if (rec.acceptWaveForm(buffer, read)) {
                    partialKey = null; partialStreak = 0
                    val (text, confs) = extractFinal(rec.result)
                    val match = WakeMatcher.matchWake(
                        text, confs, strict = strict, mediaActive = mediaActive
                    )
                    if (match != null) {
                        wakeMatch = match
                        break
                    }
                } else {
                    // Continuous speech: a "hey jarvis" partial (trailing
                    // command words allowed) sustained over several reads
                    // wakes without waiting for a pause, so a command
                    // spoken right after the wake phrase is not left
                    // waiting for a silence the user never makes. Plain
                    // "jarvis" partials never wake (Bengali false wake),
                    // and strict (TV-like) speech never wakes on a
                    // partial. Per-word partial confidences are used when
                    // Vosk provides them (>= 0.58 both wake words); when
                    // it does not (the usual shape) the phrase must
                    // sustain noticeably longer (5 reads) before waking.
                    val (partial, partialConfs) = extractPartial(rec.partialResult)
                    val partialPersona = if (strict && !mediaActive) null else
                        WakeMatcher.partialPersonaCandidate(partial, partialConfs)
                    if (partialPersona != null) {
                        val wakeKey = "hey " + partialPersona.key
                        partialStreak =
                            if (wakeKey == partialKey) partialStreak + 1 else 1
                        partialKey = wakeKey
                        val sustainNeeded = when {
                            // Over playing media, demand a longer exact
                            // sustain so video speech cannot force-wake.
                            strict && mediaActive && partialConfs.isNotEmpty() -> 4
                            strict && mediaActive -> 6
                            partialConfs.isNotEmpty() ->
                                PARTIAL_SUSTAIN_READS_WITH_CONF
                            else -> PARTIAL_SUSTAIN_READS_NO_CONF
                        }
                        if (partialStreak >= sustainNeeded) {
                            // LIMIT: command audio spoken before the live
                            // mic opens (during this sustain, mic switch
                            // and socket setup) cannot be recovered - the
                            // constrained-grammar recognizer discards it
                            // and no ring buffer is shared with the live
                            // session. So flag viaPartial (speech may be
                            // continuing into a command) and let the live
                            // session skip the greeting, flush/listen at
                            // once, and ask for a repeat only if it heard
                            // nothing - never greet over the command.
                            val hasTrailingWords = partial
                                ?.split(" ")?.size?.let { it > 2 } == true
                            wakeMatch = WakeMatcher.WakeMatch(
                                phrase = wakeKey,
                                // Partial trailing text may still be
                                // incomplete, so it is not handed off as
                                // a command; viaPartial makes the live
                                // session listen for the rest instead.
                                trailingCommand = null,
                                hasTrailingSpeech =
                                    hasTrailingWords || level > SPEECH_LEVEL,
                                viaPartial = true,
                                persona = partialPersona
                            )
                            break
                        }
                    } else {
                        partialKey = null; partialStreak = 0
                    }
                }
            }
        } catch (_: WakeAbort) {
            // Early exit (cancelled/superseded, or an error already set
            // above): fall through to cleanup + the guarded callbacks.
            // A plain return here would skip onError entirely.
        } catch (_: Throwable) {
            if (isCurrent(gen) && error == null && wakeMatch == null) {
                error = "wake mic stopped - restarting"
            }
        } finally {
            // Release only this generation's own resources, and clear the
            // shared handles only if they still point at them. A newer
            // generation's recorder is never touched from here.
            runCatching { localAgc?.release() }
            runCatching { localNs?.release() }
            runCatching { localAec?.release() }
            runCatching { localRecord?.stop() }
            runCatching { localRecord?.release() }
            runCatching { localRecognizer?.close() }
            synchronized(lock) {
                if (agc === localAgc) agc = null
                if (ns === localNs) ns = null
                if (aec === localAec) aec = null
                if (audioRecord === localRecord) audioRecord = null
                if (recognizer === localRecognizer) recognizer = null
                if (resourceGen == gen) resourceGen = -1
                if (wakeThreadGen == gen) {
                    wakeThread = null
                    wakeThreadGen = -1
                }
            }
            if (gen == generation.get()) active.set(false)
        }
        // Callbacks last, after the mic is released, so the controller can
        // start a live session immediately. A superseded generation fires
        // nothing: its wake/error belongs to a session already replaced.
        if (!isCurrent(gen)) return
        val match = wakeMatch
        if (match != null) {
            WakeHandoff.offer(
                match.trailingCommand,
                match.hasTrailingSpeech,
                match.viaPartial,
                match.persona
            )
            onWakeDetected()
        } else {
            val err = error
            if (err != null) onError(err)
        }
    }

    /** stopSync cleanup after the wake thread has died: release the shared
     *  handles only if they still belong to the generation that was
     *  stopped ([ownerGen]); a newer start's resources are left alone. */
    private fun releaseSharedResources(ownerGen: Int) {
        synchronized(lock) {
            if (resourceGen != ownerGen) return
            runCatching { agc?.release() }
            agc = null
            runCatching { ns?.release() }
            ns = null
            runCatching { aec?.release() }
            aec = null
            runCatching { audioRecord?.stop() }
            runCatching { audioRecord?.release() }
            audioRecord = null
            runCatching { recognizer?.close() }
            recognizer = null
            resourceGen = -1
        }
    }

    @SuppressLint("MissingPermission")
    private fun openAndStartRecord(source: Int, bufferSize: Int): AudioRecord? {
        val candidate = runCatching {
            AudioRecord(
                source,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        }.getOrNull() ?: return null

        if (candidate.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { candidate.release() }
            return null
        }

        val started = runCatching {
            candidate.startRecording()
            candidate.recordingState == AudioRecord.RECORDSTATE_RECORDING
        }.getOrDefault(false)

        if (!started) {
            runCatching { candidate.stop() }
            runCatching { candidate.release() }
            return null
        }
        return candidate
    }

    /** Final result: text + confidences aligned word-for-word. Any parse
     *  surprise yields empty confidences, which the matcher rejects. */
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

    /** Partial text plus per-word confidences when the partial JSON carries
     *  a "result" word array (some Vosk builds do); empty confidences when
     *  it does not, which the matcher/engine treat as "sustain longer". */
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
            // A word array that does not line up with the partial words is
            // not usable confidence: report none, so the longer sustain
            // applies instead of a mismatched threshold check.
            val wordCount = text?.split(" ")?.count { it.isNotEmpty() } ?: 0
            text to if (confs.size == wordCount) confs else emptyList()
        }.getOrDefault(null to emptyList())
    }

    /** Control-flow sentinel for leaving the wake loop early. */
    private class WakeAbort : Exception()

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val READ_BYTES = 1600 // 50 ms @ 16 kHz mono 16-bit
        private const val READ_MS = 50L
        // Post-gain level that counts as speech (strict/TV tracking and
        // trailing-speech detection): low enough for quiet speech.
        private const val SPEECH_LEVEL = 0.025f
        private const val SEGMENT_RESET_SILENCE_MS = 700L
        private const val STRICT_AFTER_MS = 8_000L
        // Exact two-word partial sustain before waking (50 ms reads):
        // with per-word confidences ~150 ms, without them ~250 ms.
        // Shorter than the old 300/500 ms so the greeting is not held
        // back, still sustained enough not to force-map one blip.
        private const val PARTIAL_SUSTAIN_READS_WITH_CONF = 2
        private const val PARTIAL_SUSTAIN_READS_NO_CONF = 3
    }
}
