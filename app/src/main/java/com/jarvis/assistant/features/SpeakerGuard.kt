package com.jarvis.assistant.features

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Gola chena (voice recognition of the PERSON): record a voice
 * inside the app, it is saved in the app as a voice print
 * (mel-band energy profile of the recording). Only saved voices
 * get a response; an unknown voice gets the refusal line. Works
 * fully on the phone, offline. Best-effort speaker verification:
 * several recordings per person make it stronger.
 */
object SpeakerGuard {
    const val REFUSAL_HINDI =
        "Bhai, main ye awaaz nahi pehchanta, main aapki koi madad nahi kar sakta"
    private const val SAMPLE_RATE = 16000
    private const val BANDS = 20
    private const val THRESHOLD = 0.82

    private fun file(context: Context) = File(context.filesDir, "voice_prints.json")

    data class Print(val name: String, val vector: DoubleArray)

    @Synchronized
    fun prints(context: Context): List<Print> {
        val f = file(context)
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JsonParser.parseString(f.readText()).asJsonArray
            arr.map { el ->
                val o = el.asJsonObject
                Print(
                    o.get("name")?.asString ?: "Voice",
                    o.getAsJsonArray("v").map { it.asDouble }.toDoubleArray()
                )
            }
        }.getOrDefault(emptyList())
    }

    fun hasPrints(context: Context): Boolean = prints(context).isNotEmpty()

    @Synchronized
    private fun saveAll(context: Context, list: List<Print>) {
        val arr = JsonArray()
        for (p in list) {
            arr.add(JsonObject().apply {
                addProperty("name", p.name)
                add("v", JsonArray().apply { p.vector.forEach { add(it) } })
            })
        }
        runCatching { file(context).writeText(arr.toString()) }
    }

    fun remove(context: Context, name: String) {
        saveAll(context, prints(context).filter { it.name != name })
    }

    /**
     * Record [seconds] from the mic and save as a voice print for
     * [name]. Blocking; call off the main thread. True if saved.
     */
    fun recordAndSave(context: Context, name: String, seconds: Int = 4): Boolean {
        val pcm = recordPcm(seconds) ?: return false
        val vector = feature(pcm) ?: return false
        val list = prints(context).toMutableList()
        list.add(Print(name.trim().ifBlank { "Voice" }, vector))
        saveAll(context, list)
        return true
    }

    /** Record raw 16 kHz mono PCM16. Blocking. */
    fun recordPcm(seconds: Int): ByteArray? {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return null
        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, SAMPLE_RATE * 2)
            )
        }.getOrNull() ?: return null
        return try {
            if (recorder.state != AudioRecord.STATE_INITIALIZED) return null
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(3200)
            recorder.startRecording()
            val deadline = System.currentTimeMillis() + seconds * 1000L
            while (System.currentTimeMillis() < deadline) {
                val n = recorder.read(buf, 0, buf.size)
                if (n > 0) out.write(buf, 0, n)
            }
            out.toByteArray().takeIf { it.size > SAMPLE_RATE }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }
    }

    /**
     * Verify PCM (16 kHz mono PCM16, or 24 kHz live-session audio
     * when [sampleRate] says so) against saved prints.
     * Returns the matched name, "" for unknown, null when no prints
     * are saved (guard off) or audio is too short to judge.
     */
    fun verify(context: Context, pcm: ByteArray, sampleRate: Int = SAMPLE_RATE): String? {
        val saved = prints(context)
        if (saved.isEmpty()) return null
        val vector = feature(pcm, sampleRate) ?: return null
        var bestName = ""
        var best = -1.0
        for (p in saved) {
            val sim = cosine(vector, p.vector)
            if (sim > best) { best = sim; bestName = p.name }
        }
        return if (best >= THRESHOLD) bestName else ""
    }

    private fun cosine(a: DoubleArray, b: DoubleArray): Double {
        if (a.size != b.size) return -1.0
        var dot = 0.0; var na = 0.0; var nb = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i]
        }
        if (na <= 0 || nb <= 0) return -1.0
        return dot / (sqrt(na) * sqrt(nb))
    }

    /**
     * Voice print: mean + spread of log mel-band energies over
     * voiced frames, plus pitch-ish zero-crossing stats. Speaker
     * timbre lives in the band shape; words average out.
     */
    fun feature(pcm: ByteArray, sampleRate: Int = SAMPLE_RATE): DoubleArray? {
        val samples = DoubleArray(pcm.size / 2)
        var energy = 0.0
        for (i in samples.indices) {
            val v = ((pcm[i * 2 + 1].toInt() shl 8) or
                (pcm[i * 2].toInt() and 0xFF)).toShort().toDouble() / 32768.0
            samples[i] = v
            energy += v * v
        }
        if (samples.size < sampleRate / 2) return null
        if (sqrt(energy / samples.size) < 0.004) return null

        val frame = 512
        val hop = 256
        val sums = DoubleArray(BANDS)
        val squares = DoubleArray(BANDS)
        var frames = 0
        var zcSum = 0.0
        var pos = 0
        while (pos + frame <= samples.size) {
            var frameEnergy = 0.0
            for (i in 0 until frame) frameEnergy += samples[pos + i] * samples[pos + i]
            if (sqrt(frameEnergy / frame) > 0.01) {
                // Goertzel per mel-spaced band centre (80 Hz - 6 kHz).
                for (b in 0 until BANDS) {
                    val freq = 80.0 * Math.pow(6000.0 / 80.0, b / (BANDS - 1.0))
                    val w = 2.0 * Math.PI * freq / sampleRate
                    val coeff = 2.0 * cos(w)
                    var s0 = 0.0; var s1 = 0.0; var s2 = 0.0
                    for (i in 0 until frame) {
                        val windowed = samples[pos + i] *
                            (0.54 - 0.46 * cos(2.0 * Math.PI * i / (frame - 1)))
                        s0 = windowed + coeff * s1 - s2
                        s2 = s1; s1 = s0
                    }
                    val power = s1 * s1 + s2 * s2 - coeff * s1 * s2
                    val logE = ln(power + 1e-9)
                    sums[b] += logE
                    squares[b] += logE * logE
                }
                var zc = 0
                for (i in 1 until frame) {
                    if ((samples[pos + i - 1] < 0) != (samples[pos + i] < 0)) zc++
                }
                zcSum += zc.toDouble() / frame
                frames++
            }
            pos += hop
        }
        if (frames < 8) return null
        val out = DoubleArray(BANDS * 2 + 1)
        var meanAll = 0.0
        for (b in 0 until BANDS) meanAll += sums[b] / frames
        meanAll /= BANDS
        for (b in 0 until BANDS) {
            val mean = sums[b] / frames
            out[b] = mean - meanAll // shape only, loudness removed
            val variance = (squares[b] / frames) - mean * mean
            out[BANDS + b] = sqrt(maxOf(variance, 0.0)) * 0.5
        }
        out[BANDS * 2] = (zcSum / frames) * 4.0
        return out
    }
}
