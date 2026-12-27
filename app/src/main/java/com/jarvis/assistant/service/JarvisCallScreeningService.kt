package com.jarvis.assistant.service

import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.app.NotificationCompat

/**
 * Notes who is calling (so Jarvis can announce/answer questions about it).
 * NEVER blocks, rejects, silences or hides a call: the allow response is
 * sent exactly once on every path, even if reading the caller fails, and
 * outgoing calls never overwrite the last incoming caller.
 */
class JarvisCallScreeningService : CallScreeningService() {
    override fun onScreenCall(callDetails: Call.Details) {
        runCatching {
            if (callDetails.callDirection == Call.Details.DIRECTION_INCOMING) {
                lastCaller = callDetails.handle?.schemeSpecificPart.orEmpty()
                lastCallAtMs = System.currentTimeMillis()
                scamShieldCheck(lastCaller)
            }
        }
        // Unconditional allow. If this throws there is nothing safer to do:
        // not responding at all would stall the call, so it stays last and
        // unguarded-by-design except for the note-taking above.
        respondToCall(
            callDetails, CallResponse.Builder()
                .setDisallowCall(false)
                .setRejectCall(false)
                .setSkipCallLog(false)
                .setSkipNotification(false)
                .build()
        )
    }

    companion object {
        @Volatile var lastCaller: String = ""
            private set
        @Volatile var lastCallAtMs: Long = 0
            private set
        @Volatile var lastCallerKnown: Boolean = false
        @Volatile var lastRisk: String = "Safe"
    }
}

private fun JarvisCallScreeningService.scamShieldCheck(number: String) {
    runCatching {
        val prefs = getSharedPreferences("jarvis_settings", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("scam_shield_enabled", true)) return
        if (number.isBlank()) return
        var known = false
        runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
                known = it.moveToFirst()
            }
        }
        JarvisCallScreeningService.lastCallerKnown = known
        JarvisCallScreeningService.lastRisk = if (known) "Safe" else "Suspicious"
        if (!known) {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(NotificationChannel("scam_shield","Scam shield",NotificationManager.IMPORTANCE_HIGH))
            val notif = NotificationCompat.Builder(this, "scam_shield")
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle("Unknown call - sabdhan Ashik Bhaiya")
                .setContentText("Ochena number call dicche. OTP, PIN, taka chaile diba na. Number: " + number)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true).build()
            nm?.notify(9913, notif)
        }
    }
}
