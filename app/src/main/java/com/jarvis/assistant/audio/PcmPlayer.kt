package com.jarvis.assistant.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Streams 24 kHz mono 16-bit PCM on an urgent-audio thread with instant
 * barge-in flush. Playback-end is detected from the AudioTrack playback
 * head catching up with the frames written, not merely from the queue
 * emptying (the old check declared "done" while up to a buffer of Fenrir
 * audio was still audible, which broke echo gating and state changes).
 */
class PcmPlayer(
    private val onLevel: (Float) -> Unit,
    private val onPlaybackStateChanged: (Boolean) -> Unit
) {

    private data class AudioChunk(val generation: Int, val pcm: ByteArray)

    private val generation = AtomicInteger(0)
    private val queue = LinkedBlockingQueue<AudioChunk>()
    private val running = AtomicBoolean(false)
    private val activelyWriting = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val lastAudioEndMs = AtomicLong(0L)
    /** Output gain compensation while a call stream is ducked under
     *  Jarvis (same voice-call stream); 1.0 = untouched PCM. */
    @Volatile private var outputGain = 1.0f
    /** Frames written to the track in the current generation. */
    private val framesWritten = AtomicLong(0L)

    private var track: AudioTrack? = null
    private var playThread: Thread? = null

    fun start() {
        if (running.get()) return
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(SAMPLE_RATE / 5)

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        val audioTrack = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()

        audioTrack.play()
        track = audioTrack
        framesWritten.set(0L)
        paused.set(false)
        running.set(true)

        val thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            while (running.get()) {
                val chunk = queue.poll(40, TimeUnit.MILLISECONDS)
                if (chunk == null) {
                    if (activelyWriting.get() && !paused.get() && isDrained(audioTrack)) {
                        activelyWriting.set(false)
                        lastAudioEndMs.set(System.currentTimeMillis())
                        onLevel(0f)
                        onPlaybackStateChanged(false)
                    }
                    continue
                }
                if (chunk.generation != generation.get()) continue
                if (!activelyWriting.getAndSet(true)) {
                    onPlaybackStateChanged(true)
                }
                onLevel(computeRmsLevel(chunk.pcm))
                writeChunk(audioTrack, chunk)
            }
            onLevel(0f)
            onPlaybackStateChanged(false)
        }, "JarvisPcmPlayer")
        playThread = thread
        thread.start()
    }

    fun enqueue(pcmBytes: ByteArray) {
        if (!running.get() || pcmBytes.isEmpty()) return
        // Backpressure: never let stale speech pile up unboundedly; drop the
        // oldest queued chunk rather than blocking the socket thread.
        while (queue.size >= MAX_QUEUED_CHUNKS) queue.poll()
        queue.offer(AudioChunk(generation.get(), pcmBytes))
    }

    /** Pause for audio-focus loss; queued audio is kept, not dropped. */
    fun pause() {
        if (!running.get() || paused.getAndSet(true)) return
        runCatching { track?.pause() }
    }

    fun resume() {
        if (!paused.getAndSet(false)) return
        runCatching { track?.play() }
    }

    fun isPaused(): Boolean = paused.get()

    /** Set by AudioSessionRouter's ducking: >1 only while a live call
     *  is lowered on the shared voice-call stream, so Fenrir stays on
     *  top of the caller instead of being lowered with him. Applied
     *  per chunk with soft limiting, never by mutating queued PCM. */
    fun setOutputGain(gain: Float) {
        outputGain = gain.coerceIn(0.25f, 4.0f)
    }

    /**
     * Immediately interrupts playback on barge-in: increments generation,
     * drains queue, and calls pause() + flush() + play().
     */
    fun interrupt() {
        generation.incrementAndGet()
        queue.clear()
        val t = track
        if (t != null && t.state == AudioTrack.STATE_INITIALIZED) {
            runCatching {
                t.pause()
                t.flush()
                if (!paused.get()) t.play()
            }
        }
        // flush() resets the playback head; restart frame accounting.
        framesWritten.set(0L)
        activelyWriting.set(false)
        lastAudioEndMs.set(System.currentTimeMillis())
        onLevel(0f)
        onPlaybackStateChanged(false)
    }

    fun isPlaying(): Boolean =
        queue.isNotEmpty() || (activelyWriting.get() && !isDrained(track))


    fun awaitDrain(timeoutMs: Long = 8_000L): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && running.get()) {
            if (!isPlaying()) return true
            Thread.sleep(40)
        }
        return !isPlaying()
    }

    fun stop() {
        running.set(false)
        generation.incrementAndGet()
        queue.clear()
        // Unblock a write() parked by pause() so the thread can exit.
        runCatching { track?.play() }
        runCatching { playThread?.join(500) }
        playThread = null
        val t = track
        track = null
        if (t != null) {
            runCatching {
                t.pause()
                t.flush()
                t.stop()
                t.release()
            }
        }
        activelyWriting.set(false)
        paused.set(false)
        outputGain = 1.0f
        onLevel(0f)
        onPlaybackStateChanged(false)
    }

    /** True when the playback head has (nearly) caught up with written frames. */
    private fun isDrained(t: AudioTrack?): Boolean {
        if (t == null || t.state != AudioTrack.STATE_INITIALIZED) return true
        val written = framesWritten.get()
        if (written <= 0L) return queue.isEmpty()
        val head = runCatching { t.playbackHeadPosition.toLong() and 0xFFFFFFFFL }
            .getOrDefault(written)
        // Allow a small tail (~20 ms) so we do not wait on head granularity.
        return head >= written - SAMPLE_RATE / 50
    }

    private fun writeChunk(audioTrack: AudioTrack, chunk: AudioChunk) {
        var offset = 0
        val gain = outputGain
        val data = if (gain == 1.0f) chunk.pcm else applyGain(chunk.pcm, gain)
        while (offset < data.size && running.get() && chunk.generation == generation.get()) {
            val written = runCatching {
                audioTrack.write(data, offset, data.size - offset, AudioTrack.WRITE_BLOCKING)
            }.getOrDefault(-1)
            if (written <= 0) break
            offset += written
            if (chunk.generation == generation.get()) {
                framesWritten.addAndGet((written / 2).toLong())
            }
        }
    }

    /** Soft-limited gain: loud peaks compress instead of clipping. */
    private fun applyGain(pcm: ByteArray, gain: Float): ByteArray {
        val out = ByteArray(pcm.size)
        var i = 0
        while (i + 1 < pcm.size) {
            val sample = ((pcm[i + 1].toInt() shl 8) or
                (pcm[i].toInt() and 0xFF)).toShort().toInt()
            val scaled = (32767.0 * tanh(sample * gain / 32767.0)).toInt()
                .coerceIn(-32768, 32767)
            out[i] = (scaled and 0xFF).toByte()
            out[i + 1] = ((scaled shr 8) and 0xFF).toByte()
            i += 2
        }
        return out
    }

    private fun computeRmsLevel(pcm: ByteArray): Float {
        val samples = pcm.size / 2
        if (samples <= 0) return 0f
        var sumSq = 0.0
        var i = 0
        while (i + 1 < pcm.size) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = sample / 32768.0
            sumSq += norm * norm
            i += 2
        }
        val rms = sqrt(sumSq / samples).toFloat()
        return (rms * 3.6f).coerceIn(0f, 1f)
    }

    companion object {
        const val SAMPLE_RATE = 24_000
        private const val MAX_QUEUED_CHUNKS = 240
    }
}
