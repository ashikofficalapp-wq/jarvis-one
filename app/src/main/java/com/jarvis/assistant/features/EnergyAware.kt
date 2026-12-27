package com.jarvis.assistant.features

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.provider.Settings
import java.util.Calendar

/** Module 15: local energy-aware mode. No data leaves phone. */
object EnergyAware {
    @Volatile var lastSpeechPace: Float = 0f // words/sec approx, set by controller if available
    @Volatile var batchedCount: Int = 0

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences("jarvis_settings", Context.MODE_PRIVATE)
            .getBoolean("energy_aware_enabled", true)

    fun mode(context: Context): String {
        if (!enabled(context)) return "Relaxed"
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val battery = batteryPercent(context)
        return when {
            hour in 0..4 || (hour >= 23) -> "Fatigued"
            battery in 1..15 -> "Fatigued"
            lastSpeechPace > 3.2f -> "Rushed"
            hour in 9..17 -> "Focused"
            else -> "Relaxed"
        }
    }

    fun promptLine(context: Context): String {
        if (!enabled(context)) return ""
        return when (mode(context)) {
            "Fatigued" -> "\nENERGY MODE Fatigued: user may be tired. Reply very short, calm, one line. Do not give long explanations. Suggest rest only if relevant."
            "Rushed" -> "\nENERGY MODE Rushed: user is in a hurry/stressed. Reply shortest possible, direct, no extra words."
            "Focused" -> "\nENERGY MODE Focused: do work quietly, report only final result briefly, no chatter."
            else -> "\nENERGY MODE Relaxed: normal friendly replies."
        }
    }

    fun maybeDim(context: Context) {
        if (!enabled(context) || mode(context) != "Fatigued") return
        val prefs = context.getSharedPreferences("jarvis_settings", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("energy_dim_enabled", false)) return
        runCatching {
            if (Settings.System.canWrite(context)) {
                Settings.System.putInt(context.contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS, 40)
            }
        }
    }

    private fun batteryPercent(context: Context): Int {
        val intent = context.registerReceiver(null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return -1
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return if (level >= 0 && scale > 0) level * 100 / scale else -1
    }

    /** Scam risk from transcript text (Module 13), local only. */
    fun scamRisk(text: String): String {
        val t = text.lowercase()
        var score = 0
        listOf("otp","code dao","code din","pin","password","bkash","nagad",
            "taka pathao","money","bank","account bondho","police","mamla",
            "lottery","prize","urgent","ekhoni","verify").forEach {
            if (t.contains(it)) score++
        }
        return when { score >= 3 -> "High Risk"; score >= 1 -> "Suspicious"; else -> "Safe" }
    }
}
