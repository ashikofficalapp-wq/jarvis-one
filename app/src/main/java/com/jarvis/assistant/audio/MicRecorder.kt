package com.jarvis.assistant.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Captures 16 kHz mono 16-bit PCM audio in 20 ms chunks (640 bytes) with AEC and NS.
 */
class MicRecorder {

    private val running = AtomicBoolean(false)
    private var recordThread: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var agc: AutomaticGainControl? = null
    private var ns: NoiseSuppressor? = null
    // Higher target/max gain + lower noise floor than before: quiet
    // speech reaches Gemini loud enough to be fully understood. AEC +
    // NoiseSuppressor + AGC are all enabled in enableAudioEffects.
    private val gainLimiter = SoftGainLimiter(
        targetRms = 4200.0, maxGainNoAgc = 8.0,
        maxGainWithAgc = 4.5, noiseFloorRms = 10.0
    )
    @Volatile private var sessionGen = 0

    @SuppressLint("MissingPermission")
    fun start(
        onChunk: (pcmBytes: ByteArray) -> Unit,
        onLevel: (Float) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        if (running.get()) return true

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            onError("mic unavailable")
            return false
        }
        val bufferSize = maxOf(minBuf, CHUNK_BYTES * 16)

        val record = openAndStartRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, bufferSize)
            ?: openAndStartRecord(MediaRecorder.AudioSource.MIC, bufferSize)

        if (record == null) {
            onError("mic failed")
            return false
        }

        audioRecord = record
        enableAudioEffects(record.audioSessionId)
        gainLimiter.reset()
        running.set(true)
        val gen = ++sessionGen

        val startedAtMs = SystemClock.elapsedRealtime()
        val thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buffer = ByteArray(CHUNK_BYTES)
            var errorReads = 0
            while (running.get() && gen == sessionGen) {
                val read = readFullChunk(record, buffer)
                if (read <= 0) {
                    // A dead/erroring recorder must not spin forever
                    // silently: after repeated failed reads, bail out
                    // through onError so the session can stop/restart
                    // instead of listening to nothing indefinitely.
                    if (running.get() && gen == sessionGen) {
                        if (++errorReads >= MAX_ERROR_READS) {
                            running.set(false)
                            onError("mic stopped")
                            break
                        }
                        Thread.sleep(10)
                    }
                    continue
                }
                errorReads = 0
                // Slow smoothed gain + soft limiter (see SoftGainLimiter):
                // quiet speech is lifted without pumping or clipping, and
                // no chunk is dropped for being quiet.
                val level = gainLimiter.process(buffer, read)
                // Fade the first ~120 ms in from silence: the mic-open
                // pop right after the wake word is softened, while a
                // command spoken immediately is not faded away.
                val sinceStartMs = SystemClock.elapsedRealtime() - startedAtMs
                if (sinceStartMs < FADE_IN_MS) {
                    val f = (sinceStartMs.toDouble() / FADE_IN_MS).coerceIn(0.0, 1.0)
                    val scale = f * f
                    var i = 0
                    while (i + 1 < read) {
                        val sample = (buffer[i].toInt() and 0xFF) or
                            (buffer[i + 1].toInt() shl 8)
                        val scaled = (sample * scale).toInt()
                        buffer[i] = (scaled and 0xFF).toByte()
                        buffer[i + 1] = ((scaled shr 8) and 0xFF).toByte()
                        i += 2
                    }
                }
                if (gen == sessionGen) onLevel(level)

                // No initial mute: speech right after wake must not be
                // lost; the short fade above covers the mic-open pop.
                // Generation-checked like onLevel: a chunk from a stopped/
                // superseded session must never reach the new session.
                if (gen == sessionGen &&
                    SystemClock.elapsedRealtime() - startedAtMs >= MUTE_INITIAL_MS
                ) {
                    val payload = if (read == buffer.size) buffer.copyOf() else buffer.copyOf(read)
                    if (gen == sessionGen) onChunk(payload)
                }
            }
            if (gen == sessionGen) onLevel(0f)
        }, "JarvisMicRecorder")
        recordThread = thread
        thread.start()
        return true
    }

    fun stop() {
        sessionGen++
        running.set(false)
        runCatching { audioRecord?.stop() }
        // Never join ourselves: stop() can be reached from the mic thread
        // itself via the onError callback.
        val thread = recordThread
        if (thread != null && thread != Thread.currentThread()) {
            runCatching { thread.join(500) }
        }
        recordThread = null
        runCatching { aec?.release() }
        aec = null
        runCatching { agc?.release() }
        agc = null
        runCatching { ns?.release() }
        ns = null
        runCatching { audioRecord?.release() }
        audioRecord = null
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

    private fun enableAudioEffects(sessionId: Int) {
        if (AcousticEchoCanceler.isAvailable()) {
            runCatching {
                aec = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }
        }
        gainLimiter.agcActive = false
        if (AutomaticGainControl.isAvailable()) {
            runCatching {
                agc = AutomaticGainControl.create(sessionId)?.apply { enabled = true }
                // Platform AGC already normalises: keep software gain minimal.
                gainLimiter.agcActive = agc?.enabled == true
            }
        }
        // Strict noise suppression + echo cancel: only the voice at the
        // microphone should reach Jarvis, not surrounding noise or its
        // own speaker output. Quiet speech is lifted AFTER this by the
        // gain limiter, so soft talking is still heard.
        if (NoiseSuppressor.isAvailable()) {
            runCatching {
                ns = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }
        }
    }

    /** Bytes read, or the (<= 0) error/empty result when nothing was read
     *  at all - so the caller can count repeated read errors. A partial
     *  chunk followed by an error is still delivered as audio. */
    private fun readFullChunk(record: AudioRecord, buffer: ByteArray): Int {
        var offset = 0
        var lastResult = 0
        while (offset < buffer.size && running.get()) {
            val n = runCatching {
                record.read(buffer, offset, buffer.size - offset)
            }.getOrDefault(-1)
            lastResult = n
            if (n <= 0) break
            offset += n
        }
        return if (offset > 0) offset else lastResult
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val CHUNK_BYTES = 640 // 20 ms @ 16 kHz mono 16-bit
        private const val MUTE_INITIAL_MS = 0L
        private const val FADE_IN_MS = 120L
        // ~0.5 s of consecutive failed reads (10 ms apart) = dead mic.
        private const val MAX_ERROR_READS = 50
    }
}
