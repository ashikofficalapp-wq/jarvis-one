package com.jarvis.assistant.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.sin

/**
 * Plays a brief synthetic two-tone chime while establishing a live session.
 */
object ChimePlayer {

    private const val SAMPLE_RATE = 24_000

    /** Total audible chime length; mic echo gating must cover at least this. */
    const val DURATION_MS = 70L + 25L + 95L

    @Volatile private var playingUntilMs: Long = 0L

    fun isPlaying(): Boolean =
        android.os.SystemClock.elapsedRealtime() < playingUntilMs

    /** Milliseconds until the chime (plus [tailMs] of room echo) is over. */
    fun remainingMs(tailMs: Long = 0L): Long =
        (playingUntilMs + tailMs - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)

    /** Mic-on beep chosen by Ashik Bhaiya (sound #1): single 880 Hz
     *  tone, 180 ms, bundled as assets/mic-beep.mp3 and rendered
     *  synthetically here for zero-latency playback on wake. */
    const val MIC_BEEP_MS = 180L

    fun playMicBeep() {
        playingUntilMs = android.os.SystemClock.elapsedRealtime() + MIC_BEEP_MS
        Thread({
            val pcm = renderTone(freqHz = 880.0, durationMs = 180, gain = 0.30)
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val format = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(pcm.size)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
            }.getOrNull() ?: return@Thread
            try {
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep(MIC_BEEP_MS + 40)
            } catch (_: Throwable) {
            } finally {
                runCatching { track.stop() }
                runCatching { track.release() }
            }
        }, "JarvisMicBeep").start()
    }

    fun playConnectChime() {
        if (isPlaying()) return // never stack chimes
        playingUntilMs = android.os.SystemClock.elapsedRealtime() + DURATION_MS
        Thread({
            val firstTone = renderTone(freqHz = 587.33, durationMs = 70, gain = 0.14)
            val gap = ByteArray((SAMPLE_RATE * 0.025).toInt() * 2)
            val secondTone = renderTone(freqHz = 880.0, durationMs = 95, gain = 0.14)
            val pcm = firstTone + gap + secondTone

            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            val format = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()

            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(pcm.size)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
            }.getOrNull() ?: return@Thread

            try {
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep(DURATION_MS + 40)
            } catch (_: Throwable) {
                // chime is best-effort only
            } finally {
                runCatching { track.stop() }
                runCatching { track.release() }
            }
        }, "JarvisChime").start()
    }

    private fun renderTone(freqHz: Double, durationMs: Int, gain: Double): ByteArray {
        val sampleCount = (SAMPLE_RATE * durationMs) / 1000
        val out = ByteArray(sampleCount * 2)
        val fadeSamples = (sampleCount * 0.2).toInt().coerceAtLeast(1)

        for (i in 0 until sampleCount) {
            val env = when {
                i < fadeSamples -> i.toDouble() / fadeSamples
                i > sampleCount - fadeSamples -> (sampleCount - i).toDouble() / fadeSamples
                else -> 1.0
            }
            val value = sin(2.0 * PI * freqHz * i / SAMPLE_RATE) * gain * env
            val s = (value * 32767.0).toInt().coerceIn(-32768, 32767)
            out[i * 2] = (s and 0xFF).toByte()
            out[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }
        return out
    }
}
