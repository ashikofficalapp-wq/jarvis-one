package com.jarvis.assistant.audio

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Slow, smoothed software gain + soft limiter for 16-bit PCM.
 *
 * The old per-chunk gain jumped instantly to (target/rms) every 20-50 ms,
 * which pumped room noise up between words and hard-clipped loud syllables.
 * Here the RMS estimate and the gain itself are smoothed, but fast
 * enough that quiet speech is lifted within the first syllable:
 *  - gain rises quickly (quiet onset understood, not after ~0.5 s),
 *  - gain falls faster still when speech gets loud (limiter attack),
 *  - below the noise floor the gain only decays slowly, so a pause
 *    between quiet words does not drop the lift before the next word,
 *  - samples above the knee are soft-compressed with tanh, never hard-clipped.
 * When platform AGC is active the software max gain is lower (4.5x vs
 * 8x), since the DSP already normalises level; stacking full both pumped.
 *
 * Not thread-safe: one instance per capture thread.
 */
internal class SoftGainLimiter(
    private val targetRms: Double,
    private val maxGainNoAgc: Double,
    private val maxGainWithAgc: Double = 4.5,
    private val noiseFloorRms: Double = 10.0
) {
    @Volatile var agcActive: Boolean = false
    /** Extra lift while phone media plays over the wake call. */
    @Volatile var mediaBoost: Boolean = false

    private var smoothedRms: Double = 0.0
    // Start already lifted: the first quiet syllable after wake (or the
    // wake phrase itself) must not wait for the gain to climb from 1x.
    // The soft limiter + fast fall protect loud speech.
    private var currentGain: Double = INITIAL_GAIN

    fun reset() {
        smoothedRms = 0.0
        currentGain = INITIAL_GAIN
    }

    /** Applies gain in place; returns post-gain RMS level 0..1 for UI/activity. */
    fun process(buffer: ByteArray, length: Int): Float {
        val samples = length / 2
        if (samples <= 0) return 0f
        var sumSq = 0.0
        var i = 0
        while (i + 1 < length) {
            val s = sampleAt(buffer, i)
            sumSq += s.toDouble() * s
            i += 2
        }
        val rms = sqrt(sumSq / samples)
        // Smoothed RMS tracking so one loud/quiet chunk cannot swing gain.
        smoothedRms = if (smoothedRms == 0.0) rms else smoothedRms * 0.68 + rms * 0.32

        val maxGain = if (agcActive) maxGainWithAgc else maxGainNoAgc
        if (smoothedRms < noiseFloorRms) {
            // Silence / room noise: never drop the chunk and do not pump
            // the noise up, but decay the lift only slowly - a short
            // pause inside a quiet sentence keeps the gain for the next
            // word instead of restarting from 1x every pause.
            currentGain += (1.0 - currentGain) * SILENCE_DECAY_COEFF
        } else {
            val target = if (mediaBoost) targetRms * 1.6 else targetRms
            val cap = if (mediaBoost) maxGain * 1.5 else maxGain
            val desired = (target / smoothedRms).coerceIn(1.0, cap)
            // Attack (gain down, loud speech) faster than release (gain
            // up); both fast enough for a quiet onset to be lifted
            // inside its first syllable.
            val coeff = if (desired < currentGain) 0.50 else 0.45
            currentGain += (desired - currentGain) * coeff
        }
        if (currentGain < 1.0) currentGain = 1.0

        var outSumSq = 0.0
        i = 0
        while (i + 1 < length) {
            val boosted = sampleAt(buffer, i) * currentGain
            val limited = softLimit(boosted)
            buffer[i] = (limited and 0xFF).toByte()
            buffer[i + 1] = ((limited shr 8) and 0xFF).toByte()
            val norm = limited / 32768.0
            outSumSq += norm * norm
            i += 2
        }
        val outRms = sqrt(outSumSq / samples).toFloat()
        return (outRms * 3.8f).coerceIn(0f, 1f)
    }

    private fun sampleAt(buffer: ByteArray, i: Int): Int {
        val v = ((buffer[i + 1].toInt()) shl 8) or (buffer[i].toInt() and 0xFF)
        return if (v >= 32768) v - 65536 else v
    }

    /** Soft knee above ~-3 dBFS: compresses instead of clipping. */
    private fun softLimit(x: Double): Int {
        val knee = 23_000.0
        val ax = abs(x)
        if (ax <= knee) return x.toInt().coerceIn(-32768, 32767)
        val over = (ax - knee) / (32767.0 - knee)
        val compressed = knee + (32767.0 - knee) * tanh(over)
        val signed = if (x < 0) -compressed else compressed
        return signed.toInt().coerceIn(-32768, 32767)
    }

    private companion object {
        const val INITIAL_GAIN = 1.8
        // Per chunk (20-50 ms): ~1 s of silence to lose most of the lift.
        const val SILENCE_DECAY_COEFF = 0.04
    }
}
