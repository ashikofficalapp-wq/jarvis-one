package com.jarvis.assistant.features

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Phone sensors, two ordered behaviours:
 * 1. Ulta rakhle chup: phone PLACED face-down (screen down, still,
 *    near sensor covered when present) -> wake does not hear or
 *    answer at all, battery saved. In hand (moving) = no problem.
 *    Straighten it and listening resumes.
 * 2. Pithe duibar toka: double back-tap wakes instantly, no name
 *    call needed, own-voice greeting at once.
 *
 * v37 back-tap fix: v36 required a >6.5 jump in total magnitude
 * between two GAME-delay samples - a real fingertip tap on the
 * back is a short z-axis impulse of roughly 2-4, so it almost
 * never triggered. Now gravity is low-passed per axis, the
 * linear (gravity-free) impulse is measured, and a tap is a
 * sharp z-dominant spike with a fast rise; two within 700 ms =
 * double tap. Walking/shaking is rejected by requiring the
 * phone to be roughly quiet just before the first tap.
 */
object SensorGuard : SensorEventListener {
    @Volatile var faceDownPlaced: Boolean = false
        private set

    private var manager: SensorManager? = null
    private var onBackTap: (() -> Unit)? = null
    private var onFaceDownChanged: ((Boolean) -> Unit)? = null

    private var gravity = floatArrayOf(0f, 0f, 9.8f)
    private var gravityInit = false
    private var proximityNear = false
    private var hasProximity = false
    private var stillSinceMs = 0L
    private var tapTimes = mutableListOf<Long>()
    private var lastTapCandidateMs = 0L
    private var lastFireMs = 0L
    private var prevLinearZ = 0f
    private var quietSinceMs = 0L
    private var appContext: android.content.Context? = null
    @Volatile var lastTapDebug: String = ""

    @Synchronized
    fun start(
        context: Context,
        onBackTap: () -> Unit,
        onFaceDownChanged: (Boolean) -> Unit
    ) {
        appContext = context.applicationContext
        this.onBackTap = onBackTap
        this.onFaceDownChanged = onFaceDownChanged
        if (manager != null) return
        val sm = context.getSystemService(Context.SENSOR_SERVICE)
            as? SensorManager ?: return
        manager = sm
        sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            // FASTEST while the process lives: a back tap is a
            // short impulse; GAME delay can sample past it.
            sm.registerListener(
                this, it, SensorManager.SENSOR_DELAY_FASTEST
            )
        }
        sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let {
            hasProximity = true
            sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        when (event.sensor.type) {
            Sensor.TYPE_PROXIMITY -> {
                val max = event.sensor.maximumRange
                proximityNear = event.values[0] < minOf(max, 5f)
            }
            Sensor.TYPE_ACCELEROMETER -> {
                val x = event.values[0]; val y = event.values[1]
                val z = event.values[2]
                if (!gravityInit) {
                    gravity = floatArrayOf(x, y, z); gravityInit = true
                }
                val a = 0.04f
                gravity[0] += a * (x - gravity[0])
                gravity[1] += a * (y - gravity[1])
                gravity[2] += a * (z - gravity[2])
                val lx = x - gravity[0]
                val ly = y - gravity[1]
                val lz = z - gravity[2]
                val linearMag = sqrt(lx * lx + ly * ly + lz * lz)
                val magnitude = sqrt(x * x + y * y + z * z)
                val now = System.currentTimeMillis()

                if (linearMag > 1.6f) quietSinceMs = now
                val wasQuiet = now - quietSinceMs > 80L ||
                    tapTimes.isNotEmpty()
                val prefs = appContext?.getSharedPreferences("jarvis_settings", android.content.Context.MODE_PRIVATE)
                val enabledTap = prefs?.getBoolean("back_tap_enabled", true) ?: true
                val sens = prefs?.getInt("back_tap_sensitivity", 2) ?: 2 //1 low 2 high 3 very high
                val zThresh = when(sens){1->1.8f;3->0.75f;else->1.05f}
                val magThresh = when(sens){1->2.1f;3->0.95f;else->1.25f}
                val riseThresh = when(sens){1->0.9f;3->0.35f;else->0.5f}
                val rise = abs(lz - prevLinearZ)
                prevLinearZ = lz
                val isTap = enabledTap && abs(lz) > zThresh && linearMag > magThresh &&
                    abs(lz) > abs(lx) * 0.55f && rise > riseThresh
                if (isTap && wasQuiet && !faceDownPlaced &&
                    now - lastTapCandidateMs > 110L &&
                    now - lastFireMs > 1_500L
                ) {
                    lastTapCandidateMs = now
                    lastTapDebug = "tap z=" + lz + " mag=" + linearMag
                    tapTimes.add(now)
                    tapTimes = tapTimes.filter { now - it < 950L }
                        .toMutableList()
                    if (tapTimes.size >= 2) {
                        tapTimes.clear()
                        lastFireMs = now
                        onBackTap?.invoke()
                    }
                }
                if (tapTimes.isNotEmpty() &&
                    now - tapTimes.last() > 950L
                ) tapTimes.clear()

                val still = linearMag < 0.35f &&
                    abs(magnitude - 9.8f) < 0.8f
                if (!still) stillSinceMs = now
                val placedFaceDown = gravity[2] < -8.2f &&
                    still && now - stillSinceMs > 1200L &&
                    (!hasProximity || proximityNear)
                if (placedFaceDown != faceDownPlaced) {
                    faceDownPlaced = placedFaceDown
                    if (placedFaceDown) tapTimes.clear()
                    onFaceDownChanged?.invoke(placedFaceDown)
                }
            }
        }
    }
}
