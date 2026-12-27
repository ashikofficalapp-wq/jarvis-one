package com.jarvis.assistant.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Communication-audio routing + guaranteed ducking while Jarvis speaks.
 *
 * Ducking contract (call আসুক বা video চলুক, Jarvis ডাক দিলে ওইটার
 * sound কমে যাবে, Jarvis sound কথা বলবে):
 *  - While Jarvis is actually speaking (or inside a short greeting /
 *    answer-call lease), other sound is lowered two ways at once:
 *    transient-may-duck audio focus AND temporary stream-volume
 *    lowering (music/video, ring, and the voice-call stream when a
 *    call is live). Focus alone is not a guarantee - plenty of video
 *    apps ignore ducking, and telephony never ducks for us.
 *  - Exact stream indices are saved before lowering and restored
 *    exactly after speaking drains (+ a short grace so sentence gaps
 *    do not pump), on stop/release, and on focus return. If the user
 *    (or a volume tool) changed a stream while ducked, that newer
 *    value is respected instead of being overwritten by the restore.
 *  - Jarvis himself plays on the voice-communication stream, which is
 *    the SAME stream a phone/VoIP call uses. So during a call the
 *    voice-call stream is lowered and Jarvis's PCM is gain-compensated
 *    (see [onGainChanged], applied in PcmPlayer with soft limiting):
 *    the caller gets quieter, Jarvis stays on top. With no call, the
 *    voice-call stream is instead raised to an audible floor while
 *    speaking, so a greeting is heard over a loud video even when the
 *    call volume was left low.
 *  - Focus loss never pauses Jarvis. LOSS_TRANSIENT_CAN_DUCK is
 *    ignored (willPauseWhenDucked=false: the system may duck us a
 *    little, we keep talking), LOSS_TRANSIENT (incoming call, alarm)
 *    switches the duck to call targets and keeps speaking, and even
 *    permanent LOSS only notifies via [onFocusChanged] - the volume
 *    duck still holds while speaking.
 *  - A live/ringing call is never fought: if a call (MODE_IN_CALL /
 *    MODE_RINGTONE, or MODE_IN_COMMUNICATION somebody else set, i.e.
 *    a VoIP call) already owns the audio mode at acquire(), we do not
 *    change the mode, do not reroute to speaker, and release() does
 *    not clear the call's route or mode. Jarvis's voice follows the
 *    call's existing route (earpiece stays earpiece, speaker stays
 *    speaker). Only a session that started from MODE_NORMAL owns the
 *    mode/speaker routing, as before.
 */
class AudioSessionRouter(
    context: Context,
    /** Permanent focus loss -> false, focus (re)gained -> true.
     *  Transient/duck losses are handled internally, never reported
     *  as a reason to pause. */
    private val onFocusChanged: ((Boolean) -> Unit)? = null,
    /** Jarvis PCM gain compensation (1.0 normally, >1 while a call
     *  stream is ducked underneath him). */
    private val onGainChanged: ((Float) -> Unit)? = null
) {

    private val appContext = context.applicationContext
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val handler = Handler(Looper.getMainLooper())
    private val lock = Any()

    private var focusRequest: AudioFocusRequest? = null
    private var deviceCallback: AudioDeviceCallback? = null
    private var previousMode: Int = AudioManager.MODE_NORMAL
    private var acquired = false
    /** True only when WE set MODE_IN_COMMUNICATION + speaker route. */
    private var ownsModeAndRoute = false
    /** A call/VoIP session already owned the mode when we acquired. */
    private var externalCommAtAcquire = false

    // ---- duck state (all guarded by lock) ----
    private var speaking = false
    private var ducked = false
    private var leaseUntilMs = 0L
    private var answerLeaseUntilMs = 0L
    private var focusTransientLost = false
    private var appliedCallLike: Boolean? = null
    private var appliedGain = 1.0f
    /** stream -> exact index before ducking. */
    private var savedVolumes: Map<Int, Int>? = null
    /** stream -> index we set; restore only if still at this value. */
    private var duckedVolumes: Map<Int, Int> = emptyMap()

    private val restoreCheck = Runnable { maybeRestore() }
    private val modePoll = object : Runnable {
        override fun run() {
            synchronized(lock) {
                if (!ducked) return
                // Call answered/ended mid-utterance: retarget the duck
                // from the ORIGINAL saved indices, never re-save.
                val callLike = isCallLikeLocked()
                if (callLike != appliedCallLike) applyTargetsLocked(callLike)
            }
            handler.postDelayed(this, MODE_POLL_MS)
        }
    }

    fun acquire() {
        synchronized(lock) {
            if (acquired) return
            acquired = true
            previousMode = audioManager.mode
            externalCommAtAcquire = previousMode == AudioManager.MODE_IN_CALL ||
                previousMode == AudioManager.MODE_RINGTONE ||
                previousMode == AudioManager.MODE_IN_COMMUNICATION
            ownsModeAndRoute = !externalCommAtAcquire
            if (ownsModeAndRoute) {
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                routeSpeakerIfNoHeadset()
                // Earphone/Bluetooth plugged in or removed mid-session:
                // re-route at once so Jarvis keeps hearing through the
                // right microphone. Guarded inside: never reroutes a
                // call that started after us.
                val callback = object : AudioDeviceCallback() {
                    override fun onAudioDevicesAdded(
                        addedDevices: Array<out AudioDeviceInfo>?
                    ) {
                        if (acquired && ownsModeAndRoute) routeSpeakerIfNoHeadset()
                    }

                    override fun onAudioDevicesRemoved(
                        removedDevices: Array<out AudioDeviceInfo>?
                    ) {
                        if (acquired && ownsModeAndRoute) routeSpeakerIfNoHeadset()
                    }
                }
                deviceCallback = callback
                runCatching {
                    audioManager.registerAudioDeviceCallback(callback, null)
                }
            }
            activeRouter = this
            if (speaking) engageDuckLocked()
            // A duck lease requested just before this session existed
            // (e.g. answer_call in the previous breath) applies now.
            val now = SystemClock.elapsedRealtime()
            if (sharedLeaseUntilMs > now) {
                leaseUntilMs = maxOf(leaseUntilMs, sharedLeaseUntilMs)
                answerLeaseUntilMs =
                    maxOf(answerLeaseUntilMs, sharedAnswerLeaseUntilMs)
                engageDuckLocked()
                scheduleRestoreCheckLocked()
            }
        }
    }

    /**
     * Jarvis started/stopped actually speaking. True engages the duck
     * synchronously (callers fire this before the first chunk is
     * written, so other sound is already down when Fenrir is heard);
     * false restores after a short grace unless a lease holds it.
     */
    fun setSpeaking(isSpeaking: Boolean) {
        synchronized(lock) {
            speaking = isSpeaking
            if (!acquired) return
            if (isSpeaking) {
                handler.removeCallbacks(restoreCheck)
                engageDuckLocked()
            } else {
                scheduleRestoreCheckLocked()
            }
        }
    }

    /**
     * Duck from NOW for [durationMs] even before speech starts: the
     * wake greeting (cached clip or server) and the confirmation
     * after answering a call. Speaking extends the duck past the
     * lease; expiry without speech restores exactly.
     */
    fun duckLease(durationMs: Long, callLike: Boolean = false) {
        synchronized(lock) {
            if (!acquired) return
            val now = SystemClock.elapsedRealtime()
            leaseUntilMs = maxOf(leaseUntilMs, now + durationMs)
            if (callLike) {
                answerLeaseUntilMs =
                    maxOf(answerLeaseUntilMs, now + durationMs + ANSWER_LEASE_EXTRA_MS)
            }
            engageDuckLocked()
            scheduleRestoreCheckLocked()
        }
    }

    fun isDucked(): Boolean = synchronized(lock) { ducked }

    fun routeSpeakerIfNoHeadset() {
        // Never reroute a live/ringing call, whoever started it.
        val mode = audioManager.mode
        if (mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_RINGTONE
        ) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val devices = audioManager.availableCommunicationDevices
            // Prefer a Bluetooth/wired headset (its mic is close to the
            // mouth), then the loudspeaker so replies are clearly heard.
            val headset = devices.firstOrNull { device ->
                when (device.type) {
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                    AudioDeviceInfo.TYPE_BLE_HEADSET,
                    AudioDeviceInfo.TYPE_WIRED_HEADSET,
                    AudioDeviceInfo.TYPE_USB_HEADSET -> true
                    else -> false
                }
            }
            val speaker =
                devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            val target = headset ?: speaker
            if (target != null) {
                runCatching { audioManager.setCommunicationDevice(target) }
            }
        } else {
            val hasExternalHeadset = hasExternalOutputHeadset()
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = !hasExternalHeadset
            @Suppress("DEPRECATION")
            runCatching {
                if (hasExternalHeadset) audioManager.startBluetoothSco()
                else audioManager.stopBluetoothSco()
            }
        }
    }

    fun release() {
        synchronized(lock) {
            if (!acquired) return
            acquired = false
            speaking = false
            handler.removeCallbacks(restoreCheck)
            restoreDuckLocked()
            deviceCallback?.let { callback ->
                runCatching { audioManager.unregisterAudioDeviceCallback(callback) }
            }
            deviceCallback = null
            if (activeRouter === this) activeRouter = null
            if (!ownsModeAndRoute) {
                // A call owned the mode/route before us and still does:
                // leave both exactly as they were. Ending or rerouting
                // the call from here is precisely what must not happen.
                return
            }
            ownsModeAndRoute = false
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                @Suppress("DEPRECATION")
                runCatching { audioManager.stopBluetoothSco() }
            }
            // If a call took over mid-session it owns the route/mode
            // now; only undo our routing while our mode still stands.
            val mode = audioManager.mode
            if (mode == AudioManager.MODE_IN_CALL ||
                mode == AudioManager.MODE_RINGTONE
            ) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { audioManager.clearCommunicationDevice() }
            } else {
                @Suppress("DEPRECATION")
                runCatching { audioManager.isSpeakerphoneOn = false }
            }
            runCatching { audioManager.mode = previousMode }
        }
    }

    /**
     * If the call that owned the mode at acquire() has ended (mode
     * back to NORMAL), adopt communication mode + speaker routing so
     * Jarvis is loud again; while any call/ringing mode stands, this
     * does nothing and the call keeps its route exactly.
     */
    private fun ensureRoutingLocked() {
        if (audioManager.mode != AudioManager.MODE_NORMAL) return
        if (ownsModeAndRoute && audioManager.mode ==
            AudioManager.MODE_IN_COMMUNICATION
        ) return
        externalCommAtAcquire = false
        ownsModeAndRoute = true
        previousMode = AudioManager.MODE_NORMAL
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        routeSpeakerIfNoHeadset()
        if (deviceCallback == null) {
            val callback = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(
                    addedDevices: Array<out AudioDeviceInfo>?
                ) {
                    if (acquired && ownsModeAndRoute) routeSpeakerIfNoHeadset()
                }

                override fun onAudioDevicesRemoved(
                    removedDevices: Array<out AudioDeviceInfo>?
                ) {
                    if (acquired && ownsModeAndRoute) routeSpeakerIfNoHeadset()
                }
            }
            deviceCallback = callback
            runCatching {
                audioManager.registerAudioDeviceCallback(callback, null)
            }
        }
    }

    // ---- duck internals ----

    private fun engageDuckLocked() {
        if (!acquired) return
        ensureRoutingLocked()
        if (!ducked) {
            ducked = true
            savedVolumes = DUCK_STREAMS.associateWith { stream ->
                runCatching { audioManager.getStreamVolume(stream) }
                    .getOrDefault(0)
            }
            requestFocusLocked()
            handler.removeCallbacks(modePoll)
            handler.postDelayed(modePoll, MODE_POLL_MS)
        }
        // Re-engaging an already-ducked episode must not re-apply
        // targets over a volume the user changed while ducked.
        val callLike = isCallLikeLocked()
        if (callLike != appliedCallLike) applyTargetsLocked(callLike)
    }

    private fun applyTargetsLocked(callLike: Boolean) {
        val saved = savedVolumes ?: return
        appliedCallLike = callLike
        val targets = HashMap<Int, Int>(saved.size)
        for ((stream, original) in saved) {
            val target = when (stream) {
                AudioManager.STREAM_MUSIC -> duckedIndex(original, MUSIC_DUCK_FRACTION)
                AudioManager.STREAM_RING ->
                    if (audioManager.ringerMode == AudioManager.RINGER_MODE_NORMAL) {
                        duckedIndex(original, RING_DUCK_FRACTION)
                    } else {
                        original // never un-silence the phone to duck it
                    }
                AudioManager.STREAM_VOICE_CALL -> if (callLike) {
                    val min = streamMinVolume(stream)
                    if (original <= min) original
                    else maxOf(min, floor(original * CALL_DUCK_FRACTION).toInt())
                } else {
                    // No call: Jarvis's own stream gets an audible floor.
                    val max = runCatching {
                        audioManager.getStreamMaxVolume(stream)
                    }.getOrDefault(original)
                    maxOf(original, ceil(max * JARVIS_VOLUME_FLOOR_FRACTION).toInt())
                }
                else -> original
            }
            targets[stream] = target
            if (target != original) {
                runCatching {
                    audioManager.setStreamVolume(stream, target, 0)
                }
            }
        }
        duckedVolumes = targets
        val gain = if (callLike) CALL_GAIN_COMPENSATION else 1.0f
        if (gain != appliedGain) {
            appliedGain = gain
            runCatching { onGainChanged?.invoke(gain) }
        }
    }

    /** Lowered index for music/ring: a fraction of the original, at
     *  least 1 while anything was audible (ducked, not muted), and
     *  never above the original. */
    private fun duckedIndex(original: Int, fraction: Double): Int {
        if (original <= 1) return original
        return maxOf(1, (original * fraction).roundToInt())
            .coerceAtMost(original - 1)
    }

    private fun streamMinVolume(stream: Int): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { audioManager.getStreamMinVolume(stream) }
                .getOrDefault(1)
        } else {
            1
        }

    private fun scheduleRestoreCheckLocked() {
        handler.removeCallbacks(restoreCheck)
        val now = SystemClock.elapsedRealtime()
        val restoreAt = maxOf(now + RESTORE_GRACE_MS, leaseUntilMs)
        handler.postDelayed(restoreCheck, (restoreAt - now).coerceAtLeast(0L))
    }

    private fun maybeRestore() {
        synchronized(lock) {
            if (!ducked) return
            val now = SystemClock.elapsedRealtime()
            if (speaking || now < leaseUntilMs) {
                scheduleRestoreCheckLocked()
                return
            }
            restoreDuckLocked()
        }
    }

    /** Restore exact saved indices + abandon focus. Caller holds lock. */
    private fun restoreDuckLocked() {
        if (!ducked) return
        ducked = false
        handler.removeCallbacks(modePoll)
        val saved = savedVolumes
        savedVolumes = null
        appliedCallLike = null
        if (saved != null) {
            for ((stream, original) in saved) {
                val current = runCatching {
                    audioManager.getStreamVolume(stream)
                }.getOrNull() ?: continue
                // Restore only if the stream still sits where WE put
                // it. A different value means the user or a volume
                // tool changed it while ducked - respect that.
                if (current == duckedVolumes[stream] && current != original) {
                    runCatching {
                        audioManager.setStreamVolume(stream, original, 0)
                    }
                }
            }
        }
        duckedVolumes = emptyMap()
        if (appliedGain != 1.0f) {
            appliedGain = 1.0f
            runCatching { onGainChanged?.invoke(1.0f) }
        }
        focusRequest?.let { req ->
            runCatching { audioManager.abandonAudioFocusRequest(req) }
        }
        focusRequest = null
        focusTransientLost = false
    }

    private fun requestFocusLocked() {
        if (focusRequest != null) return
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val request = AudioFocusRequest.Builder(
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        )
            .setAudioAttributes(attrs)
            // Never pause for a duck: if something ducks US, the
            // system lowers us slightly and we keep talking.
            .setWillPauseWhenDucked(false)
            .setAcceptsDelayedFocusGain(true)
            .setOnAudioFocusChangeListener { change ->
                onFocusChange(change)
            }
            .build()
        focusRequest = request
        // Result ignored on purpose: during a call this can fail or be
        // delayed, and the stream-volume duck above is the guarantee.
        runCatching { audioManager.requestAudioFocus(request) }
    }

    private fun onFocusChange(change: Int) {
        var notify: Boolean? = null
        synchronized(lock) {
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    // Somebody ducked us. Keep speaking; our own duck
                    // of other streams still holds.
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    // Incoming call / alarm / prompt took focus. Do NOT
                    // pause: switch to call duck targets (ring/call
                    // down, Jarvis gain up) and keep talking over it.
                    focusTransientLost = true
                    if (ducked) applyTargetsLocked(isCallLikeLocked())
                }
                AudioManager.AUDIOFOCUS_LOSS -> {
                    // Permanent loss: still never pause mid-sentence;
                    // the volume duck holds until drain. Just notify.
                    focusTransientLost = true
                    if (ducked) applyTargetsLocked(isCallLikeLocked())
                    notify = false
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    focusTransientLost = false
                    if (ducked) applyTargetsLocked(isCallLikeLocked())
                    notify = true
                }
            }
        }
        notify?.let { hasFocus ->
            runCatching { onFocusChanged?.invoke(hasFocus) }
        }
    }

    /**
     * Is a call (or ringing) the thing Jarvis must talk over right
     * now? Telephony mode, a VoIP session that owned the mode before
     * us, a just-answered call lease, Telecom in-call, or a transient
     * focus loss (the incoming-call shape) all count.
     */
    private fun isCallLikeLocked(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now < answerLeaseUntilMs) return true
        val mode = audioManager.mode
        if (mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_RINGTONE
        ) return true
        if (externalCommAtAcquire &&
            mode == AudioManager.MODE_IN_COMMUNICATION
        ) return true
        if (focusTransientLost) return true
        return telecomInCall()
    }

    private fun telecomInCall(): Boolean {
        if (Build.VERSION.SDK_INT < 31) return false
        val permitted =
            appContext.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) ==
                PackageManager.PERMISSION_GRANTED ||
                appContext.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) ==
                PackageManager.PERMISSION_GRANTED
        if (!permitted) return false
        return runCatching {
            val telecom = appContext.getSystemService(Context.TELECOM_SERVICE)
                as? android.telecom.TelecomManager
            telecom?.isInCall == true || (telecom?.let { runCatching { it.javaClass.getMethod("isRinging").invoke(it) as? Boolean }.getOrNull() } == true)
        }.getOrDefault(false)
    }

    private fun hasExternalOutputHeadset(): Boolean {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return outputs.any { device ->
            when (device.type) {
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> true
                else -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    device.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
        }
    }

    companion object {
        private val DUCK_STREAMS = listOf(
            AudioManager.STREAM_MUSIC,
            AudioManager.STREAM_RING,
            AudioManager.STREAM_VOICE_CALL
        )
        private const val MUSIC_DUCK_FRACTION = 0.20
        private const val RING_DUCK_FRACTION = 0.25
        private const val CALL_DUCK_FRACTION = 0.40
        private const val JARVIS_VOLUME_FLOOR_FRACTION = 0.65
        /** PCM gain while the shared voice-call stream is ducked. */
        private const val CALL_GAIN_COMPENSATION = 2.2f
        /** Sentence-gap grace before restoring, anti-pumping. */
        private const val RESTORE_GRACE_MS = 700L
        private const val MODE_POLL_MS = 400L
        private const val ANSWER_LEASE_EXTRA_MS = 4_000L

        @Volatile private var activeRouter: AudioSessionRouter? = null
        @Volatile private var sharedLeaseUntilMs = 0L
        @Volatile private var sharedAnswerLeaseUntilMs = 0L

        /**
         * Duck request from code with no router handle - the
         * answer_call tool, which must lower the call sound while
         * Jarvis speaks his confirmation right after answering.
         * Applies to the live session's router at once, or is picked
         * up by the next acquire() if no session is running.
         */
        fun requestDuckLease(durationMs: Long, callLike: Boolean = true) {
            val now = SystemClock.elapsedRealtime()
            sharedLeaseUntilMs = maxOf(sharedLeaseUntilMs, now + durationMs)
            if (callLike) {
                sharedAnswerLeaseUntilMs = maxOf(
                    sharedAnswerLeaseUntilMs,
                    now + durationMs + ANSWER_LEASE_EXTRA_MS
                )
            }
            activeRouter?.duckLease(durationMs, callLike)
        }
    }
}
