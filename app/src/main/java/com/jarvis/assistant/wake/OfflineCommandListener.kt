package com.jarvis.assistant.wake

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import android.os.SystemClock
import com.google.gson.JsonParser
import com.jarvis.assistant.audio.SoftGainLimiter
import org.vosk.Recognizer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Short offline command listen after an offline wake. Vosk constrained
 * grammar on the already-downloaded wake model - no internet involved.
 * Only direct-router command phrases are in the grammar (torch, battery,
 * time, date, volume, brightness, app open); anything else comes back
 * null/[unk] and the caller tells the user internet is needed for AI.
 *
 * One shot: [onResult] fires exactly once (heard command text, or null
 * on timeout / low confidence / no model), after the mic is released,
 * unless [cancel] was called - then it never fires, so a user Stop can
 * never be resurrected by a late callback.
 */
class OfflineCommandListener(private val context: Context) {

    private val cancelled = AtomicBoolean(false)
    private val delivered = AtomicBoolean(false)
    @Volatile private var record: AudioRecord? = null

    fun start(onPartial: (String) -> Unit = {}, onResult: (String?) -> Unit) {
        Thread({ runListen(onResult, onPartial) }, "JarvisOfflineCommand").start()
    }

    fun cancel() {
        cancelled.set(true)
        runCatching { record?.stop() }
    }

    private fun runListen(onResult: (String?) -> Unit, onPartial: (String) -> Unit = {}) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        var result: String? = null
        var localRecognizer: Recognizer? = null
        var localRecord: AudioRecord? = null
        var localAgc: AutomaticGainControl? = null
        var localNs: NoiseSuppressor? = null
        var localAec: AcousticEchoCanceler? = null
        try {
            // Never attempt a model download here: offline wake only
            // works once the model is on the phone (downloaded once
            // online); without it there is nothing to listen with.
            if (!VoskModelLoader.isModelReady(context)) return
            val model = VoskModelLoader.loadOrGet(context) { cancelled.get() }
            if (cancelled.get()) return

            val rec = Recognizer(model, SAMPLE_RATE.toFloat(), GRAMMAR)
                .apply { setWords(true) }
            localRecognizer = rec

            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) return
            val bufferSize = maxOf(minBuf, READ_BYTES * 4)
            val rec0 = openAndStartRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, bufferSize
            ) ?: openAndStartRecord(MediaRecorder.AudioSource.MIC, bufferSize)
                ?: return
            localRecord = rec0
            record = rec0

            // Same strong gain as wake hearing, so a quiet command is
            // understood; the noise floor keeps pure silence from being
            // amplified into a force-mapped command.
            val gainLimiter = SoftGainLimiter(
                targetRms = 3000.0,
                maxGainNoAgc = 8.0,
                maxGainWithAgc = 4.5,
                noiseFloorRms = 10.0
            )
            gainLimiter.reset()
            gainLimiter.agcActive = false
            if (AutomaticGainControl.isAvailable()) {
                runCatching {
                    val created = AutomaticGainControl
                        .create(rec0.audioSessionId)?.apply { enabled = true }
                    localAgc = created
                    gainLimiter.agcActive = created?.enabled == true
                }
            }
            // NS + AEC as on the wake/live mics (was AGC only).
            if (NoiseSuppressor.isAvailable()) {
                runCatching {
                    localNs = NoiseSuppressor.create(rec0.audioSessionId)
                        ?.apply { enabled = true }
                }
            }
            if (AcousticEchoCanceler.isAvailable()) {
                runCatching {
                    localAec = AcousticEchoCanceler.create(rec0.audioSessionId)
                        ?.apply { enabled = true }
                }
            }

            val buffer = ByteArray(READ_BYTES)
            val deadline = SystemClock.elapsedRealtime() + LISTEN_MS
            while (!cancelled.get() &&
                SystemClock.elapsedRealtime() < deadline
            ) {
                val read = runCatching { rec0.read(buffer, 0, buffer.size) }
                    .getOrDefault(-1)
                if (read <= 0) {
                    if (!cancelled.get()) Thread.sleep(10)
                    continue
                }
                gainLimiter.process(buffer, read)
                val accepted = rec.acceptWaveForm(buffer, read)
                if (!accepted) {
                    // v42: live partial words for the subtitle band.
                    val partial = runCatching {
                        JsonParser.parseString(rec.partialResult)
                            .asJsonObject.get("partial")?.asString
                    }.getOrNull()?.trim().orEmpty()
                    if (partial.isNotEmpty() && partial != "[unk]") {
                        onPartial(partial)
                    }
                }
                if (accepted) {
                    val (text, confs) = extractFinal(rec.result)
                    val words = text.split(" ").filter { it.isNotEmpty() }
                    if (words.isEmpty()) {
                        // Silence segment before the user speaks: keep
                        // listening until the deadline.
                        continue
                    }
                    if (words.any { it == "[unk]" }) {
                        // Speech was heard but it is not a router
                        // command phrase: stop and let the caller say
                        // internet is needed, instead of waiting out
                        // the whole window.
                        result = null
                        break
                    }
                    // Intent is clear (explicit wake just before), so
                    // the bar is lower than wake, but a low-confidence
                    // force-map of unrelated speech must not execute a
                    // phone command.
                    result = if (confs.size >= words.size &&
                        confs.take(words.size).all { it >= MIN_CONF }
                    ) {
                        words.joinToString(" ")
                    } else {
                        null
                    }
                    break
                }
            }
        } catch (_: Throwable) {
            result = null
        } finally {
            runCatching { localAgc?.release() }
            runCatching { localNs?.release() }
            runCatching { localAec?.release() }
            runCatching { localRecord?.stop() }
            runCatching { localRecord?.release() }
            runCatching { localRecognizer?.close() }
            if (record === localRecord) record = null
        }
        if (!cancelled.get() && delivered.compareAndSet(false, true)) {
            onResult(result)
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

    /** Final result: text + confidences aligned word-for-word. */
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

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val READ_BYTES = 1600 // 50 ms @ 16 kHz mono 16-bit
        private const val LISTEN_MS = 7_000L
        // Lowered for quiet commands; explicit wake just before means
        // intent is clear, and [unk] speech still executes nothing.
        private const val MIN_CONF = 0.52

        // Direct-router phrases only - the same commands the router
        // executes online. No wake phrases, no free speech.
        private const val GRAMMAR =
            """["torch on","torch off","flashlight on","flashlight off",""" +
            """"battery","time","date","volume up","volume down",""" +
            """"brightness up","brightness down",""" +
            """"open facebook","open youtube","open whatsapp",""" +
            """"open messenger","open instagram","open telegram",""" +
            """"open chrome","open camera","open gallery","open settings",""" +
            """"open imo","open tiktok","open gmail","open phone",""" +
            """"facebook","youtube","whatsapp","messenger","instagram",""" +
            """"telegram","chrome","camera","gallery","settings",""" +
            """"imo","tiktok","gmail","phone","maps","photos","open drive","drive","open spotify","spotify","open netflix","netflix","open capcut","capcut","open canva","canva","open chatgpt","chatgpt","open gemini","gemini","open free fire","free fire","open pubg","pubg","open calculator","calculator","open clock","clock","open play store","play store","play song","play the song","song on","stop song","song off","jarvis off","turn off","go off","go to sleep","yes","no",""" +
            // Persona names: offline switch by name ("maya", "hey maya",
            // aliases "my a"/"a nisha"/"cut us" for possibly-OOV names).
            """"jarvis","hey jarvis","angel","hey angel","maya","hey maya","my a","hey my a","anisha","hey anisha","a nisha","hey a nisha","kuttus","hey kuttus","cut us","hey cut us","[unk]"]"""
    }
}
