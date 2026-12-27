package com.jarvis.assistant.service

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.audio.AudioSessionRouter
import com.jarvis.assistant.audio.PcmPlayer
import com.jarvis.assistant.live.FenrirClipCache
import com.jarvis.assistant.live.LiveVoiceSession
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.jarvis.assistant.tools.ToolDispatcher
import com.jarvis.assistant.ui.orb.OrbState
import com.jarvis.assistant.wake.OfflineCommandListener
import com.jarvis.assistant.wake.VoskModelLoader
import com.jarvis.assistant.wake.WakeWordEngine
import java.net.InetAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

/**
 * Serializes all microphone transitions so only WakeWordEngine OR LiveVoiceSession owns the mic.
 */
class JarvisController private constructor(context: Context) {

    private val appContext = context.applicationContext
    val prefs = JarvisPreferences(appContext)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val micExecutor = Executors.newSingleThreadExecutor()

    private val wakeWordEngine = WakeWordEngine(appContext)
    private val directRouter =
        com.jarvis.assistant.tools.DirectCommandRouter(
            appContext, { prefs.getPersona() }
        )

    /** True while the post-wake local command listen owns the mic. */
    @Volatile private var localListening = false
    private var localRecognizer: android.speech.SpeechRecognizer? = null
    @Volatile private var offlineCommandListener: OfflineCommandListener? = null
    private val localListenGuard = java.util.concurrent.atomic.AtomicBoolean(false)
    /** Cached-Fenrir clip playback (greeting/announcements); stoppable. */
    @Volatile private var localSpeechPlayer: PcmPlayer? = null
    private val localSpeechGen = java.util.concurrent.atomic.AtomicInteger(0)

    init {
        // Warm preload (Rox-like instant response): model in RAM + DNS warm for Gemini host.
        VoskModelLoader.preloadIfReady(appContext)
        // Fenrir greeting/announcement cache: generate online in the
        // background so every wake greets instantly from the phone,
        // offline too, in Fenrir's voice only.
        FenrirClipCache.ensureAsync(appContext, prefs)
        // Ulta rakhle chup + pithe duibar toka sensors.
        com.jarvis.assistant.features.SensorGuard.start(
            appContext,
            onBackTap = { onBackTapWake() },
            onFaceDownChanged = { down ->
                if (down) {
                    // Placed face-down: do not hear, do not answer.
                    micExecutor.execute { wakeWordEngine.stopSync() }
                    _orbState.value = OrbState.STANDBY
                } else if (activeSession == null && !localListening &&
                    prefs.shouldAlwaysListen() && hasRecordAudioPermission()
                ) {
                    ensureWakeListeningIfStandby()
                }
            }
        )
        Thread({ runCatching { InetAddress.getByName("generativelanguage.googleapis.com") } }, "JarvisDnsWarm").start()
        com.jarvis.assistant.live.GeminiLiveClient.warmConnection()
        // Watchdog: if wake listening ever dies quietly (mic route change,
        // system kill), bring it back within seconds instead of going deaf.
        scope.launch {
            while (true) {
                delay(5_000L)
                // Keep DNS/TCP/TLS to Gemini warm while on standby so a
                // wake reuses the pooled connection (immediate greeting
                // instead of a cold handshake). No API key is sent.
                if (activeSession == null && prefs.shouldAlwaysListen()) {
                    com.jarvis.assistant.live.GeminiLiveClient.warmConnection()
                }
                // Pick up cache generation whenever internet/key appear
                // (first run, style switch, back online). Single-flight
                // + backoff inside; a no-op once cached.
                FenrirClipCache.ensureAsync(appContext, prefs)
                if (activeSession == null && !localListening &&
                    prefs.shouldAlwaysListen() &&
                    hasRecordAudioPermission() && !wakeWordEngine.isRunning()
                ) {
                    syncWakeWordServiceState()
                }
            }
        }
    }
    private val toolDispatcher = ToolDispatcher(
        context = appContext,
        prefs = prefs,
        onVoiceSwitched = {
            activeSession?.requestVoiceReconnect()
        },
        onJarvisOff = { turnOffSession() },
        onPersonaSwitched = { persona ->
            activeSession?.restartWithPersona(persona)
        }
    )

    private val _orbState = MutableStateFlow(OrbState.STANDBY)
    val orbState: StateFlow<OrbState> = _orbState.asStateFlow()

    /** Current assistant for the home interface. */
    val personaFlow: StateFlow<com.jarvis.assistant.data.Persona> = prefs.personaFlow

    /**
     * Selector tap: switch assistant immediately (interface,
     * personality, voice) and persist. Mid-session the session
     * restarts and greets in the new persona; on standby it greets
     * like a wake (online live session, offline cached greeting +
     * command listen, no-key cached greeting then back to wake).
     */
    fun switchPersonaFromTap(persona: com.jarvis.assistant.data.Persona) {
        if (persona == prefs.getPersona() && activeSession == null &&
            !localListening
        ) {
            return
        }
        prefs.setPersona(persona)
        FenrirClipCache.ensureAsync(appContext, prefs)
        val session = activeSession
        if (session != null) {
            session.restartWithPersona(persona)
            return
        }
        cancelLocalListen()
        micExecutor.execute {
            if (activeSession != null) {
                activeSession?.restartWithPersona(persona)
                return@execute
            }
            if (!hasRecordAudioPermission()) {
                showTransientError("mic permission needed")
                return@execute
            }
            wakeWordEngine.stopSync()
            com.jarvis.assistant.wake.WakeHandoff.clear()
            if (!hasInternet()) {
                startOfflineCommandListen()
                return@execute
            }
            if (prefs.getApiKey().isNullOrBlank()) {
                speakFenrirClip(
                    FenrirClipCache.CLIP_GREETING, persona.greeting
                ) {
                    micExecutor.execute {
                        if (prefs.shouldAlwaysListen() &&
                            hasRecordAudioPermission()
                        ) {
                            wakeWordEngine.start(
                                onWakeDetected = { onWakePhraseDetected() },
                                onError = { err -> showTransientError(err) }
                            )
                        }
                    }
                }
                return@execute
            }
            startLiveSessionInternal(greetOnWake = true)
        }
    }

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _subtitle = MutableStateFlow<String?>(null)
    val subtitle: StateFlow<String?> = _subtitle.asStateFlow()

    private val _transientError = MutableStateFlow<String?>(null)
    val transientError: StateFlow<String?> = _transientError.asStateFlow()

    private val _phoneTaskRunning = MutableStateFlow(false)
    val phoneTaskRunning: StateFlow<Boolean> = _phoneTaskRunning.asStateFlow()

    @Volatile
    private var activeSession: LiveVoiceSession? = null
    private var errorClearJob: Job? = null

    fun syncWakeWordServiceState() {
        // shouldAlwaysListen() is false after a user Stop, so the onResume /
        // permission-result syncs can never resurrect listening on their own.
        // Only explicitly turning wake word back on clears the stop.
        val shouldRun = prefs.shouldAlwaysListen() && hasRecordAudioPermission()
        if (shouldRun) {
            val intent = Intent(appContext, JarvisForegroundService::class.java)
            // Guarded: Android may refuse a mic FGS start from background;
            // that must not crash the app. The service retries via alarm and
            // the watchdog re-syncs while the process lives.
            runCatching { ContextCompat.startForegroundService(appContext, intent) }
            ensureWakeListeningIfStandby()
        } else {
            JarvisForegroundService.cancelRestartAlarm(appContext)
            stopWakeWordOnly()
            if (activeSession == null) {
                appContext.stopService(Intent(appContext, JarvisForegroundService::class.java))
            }
        }
    }

    fun ensureWakeListeningIfStandby() {
        micExecutor.execute {
            if (activeSession != null || localListening) return@execute
            if (!prefs.shouldAlwaysListen() || !hasRecordAudioPermission() ||
                com.jarvis.assistant.features.SensorGuard.faceDownPlaced
            ) {
                wakeWordEngine.stopSync()
                return@execute
            }
            if (!wakeWordEngine.isRunning()) {
                wakeWordEngine.start(
                    onWakeDetected = { onWakePhraseDetected() },
                    onError = { err -> showTransientError(err); scheduleWakeRestart() },
                    onStatus = { s -> showTransientError(s) }
                )
            }
        }
    }

    private fun scheduleWakeRestart() {
        scope.launch {
            delay(800L)
            if (activeSession == null && prefs.shouldAlwaysListen() && hasRecordAudioPermission()) {
                ensureWakeListeningIfStandby()
            }
        }
    }

    fun stopWakeWordOnly() {
        micExecutor.execute {
            wakeWordEngine.stopSync()
        }
    }

    fun toggleManualSession() {
        cancelLocalListen()
        micExecutor.execute {
            val running = activeSession
            if (running != null) {
                running.stop()
                return@execute
            }
            if (!hasRecordAudioPermission()) {
                showTransientError("mic permission needed")
                return@execute
            }
            com.jarvis.assistant.audio.ChimePlayer.playMicBeep()
            _orbState.value = OrbState.LISTENING
            wakeWordEngine.stopSync()
            // Manual tap offline: no AI session, but direct-router
            // phone commands still work through the offline Vosk
            // command listen. Internet only gates the AI talk.
            if (!hasInternet()) { startOfflineCommandListen(); return@execute }
            if (prefs.getApiKey().isNullOrBlank()) {
                showTransientError("add your api key in settings")
                return@execute
            }
            startLiveSessionInternal(greetOnWake = false)
        }
    }


    fun cancelActiveTask() {
        toolDispatcher.cancel()
        _phoneTaskRunning.value = false
        JarvisForegroundService.updateNotificationState(appContext, taskRunning = false)
    }

    /**
     * User Stop: actually stops everything and stays stopped. Persists
     * wake-off + user-stopped first (so watchdog, swipe-away alarm, boot and
     * sticky restart all stand down), cancels any restart alarm, stops the
     * live/wake sessions and the foreground service. Listening only
     * resumes when the user turns wake word back on in Settings.
     */
    fun stopAll() {
        cancelLocalListen()
        prefs.setWakeWordEnabled(false)
        JarvisForegroundService.cancelRestartAlarm(appContext)
        toolDispatcher.cancel()
        micExecutor.execute {
            activeSession?.stop()
            activeSession = null
            wakeWordEngine.stopSync()
            _orbState.value = OrbState.STANDBY
            _audioLevel.value = 0f
            _phoneTaskRunning.value = false
            appContext.stopService(Intent(appContext, JarvisForegroundService::class.java))
        }
    }

    private fun onWakePhraseDetected() {
        if (com.jarvis.assistant.features.SensorGuard.faceDownPlaced) return
        // Instant response first, before any queue/server work: the
        // mic beep Ashik Bhaiya chose + listening UI at once, then
        // the cached greeting follows with no server wait.
        com.jarvis.assistant.audio.ChimePlayer.playMicBeep()
        _orbState.value = OrbState.LISTENING
        FenrirClipCache.ensureAsync(appContext, prefs)
        micExecutor.execute {
            // The wake thread releases the mic BEFORE this callback and
            // marks itself not running; only stopSync (which joins) if
            // it somehow still runs - no join delay before the greeting.
            if (wakeWordEngine.isRunning()) wakeWordEngine.stopSync()
            // Wake hearing is fully offline (Vosk on the downloaded
            // model): no internet check may block the wake or the
            // direct router. Internet only gates the AI talk below.
            // Direct router first: a clear command spoken in the same
            // breath as the wake word executes on the phone at once,
            // online or offline, no AI/server turn.
            val handoff = com.jarvis.assistant.wake.WakeHandoff.peek()
            // Called by name: that assistant answers, and stays the
            // current assistant until another name/tap switches it.
            handoff?.persona?.let { called ->
                if (called != prefs.getPersona()) prefs.setPersona(called)
            }
            val trailing = handoff?.trailingCommand
            if (!trailing.isNullOrBlank()) {
                com.jarvis.assistant.features.LiveSubtitleOverlay
                    .showUser(appContext, trailing)
                val routed = runCatching { directRouter.tryRoute(trailing) { ack -> speakAckParallel(ack) } }
                    .getOrNull()
                if (routed != null) {
                    com.jarvis.assistant.wake.WakeHandoff.clear()
                    speakAnnouncementThenResumeWake(routed.announcementHindi, routed.followUpImoChat)
                    return@execute
                }
            }
            if (!hasInternet()) {
                // Offline: a command already spoken in the same breath
                // that is not a router command needs the AI, so say
                // internet is needed. Otherwise (plain wake, or a
                // partial wake with the command possibly still coming)
                // listen offline with Vosk for a router command.
                val unknownCommandSpoken = handoff != null &&
                    !handoff.viaPartial && handoff.hasTrailingSpeech
                if (!trailing.isNullOrBlank() || unknownCommandSpoken) {
                    com.jarvis.assistant.wake.WakeHandoff.clear()
                    sayInternetNeeded()
                } else {
                    startOfflineCommandListen()
                }
                return@execute
            }
            if (prefs.getApiKey().isNullOrBlank()) {
                // Still answer the wake instantly with the cached
                // Fenrir greeting if one exists; AI talk needs the key.
                speakFenrirClip(
                    FenrirClipCache.CLIP_GREETING, prefs.getPersona().greeting
                ) {
                    showTransientError("add your api key in settings")
                    micExecutor.execute {
                        if (prefs.shouldAlwaysListen() && hasRecordAudioPermission()) {
                            wakeWordEngine.start(
                                onWakeDetected = { onWakePhraseDetected() },
                                onError = { err -> showTransientError(err) }
                            )
                        }
                    }
                }
                return@execute
            }
            // Plain wake: cached Fenrir greeting plays instantly from
            // the phone inside the session while it connects behind
            // it - no server wait, no beep/recognizer window. Commands
            // spoken after the greeting go through the live session
            // tools; wake+command router commands already ran above.
            startLiveSessionInternal(greetOnWake = true)
        }
    }

    /**
     * Offline post-wake listen: Vosk grammar hears only direct-router
     * commands (torch/battery/time/date/volume/brightness/app open) and
     * they execute on the phone with no internet. Anything else (or
     * silence) -> cached Fenrir "internet chahiye", then back to wake
     * listening. AI talk itself stays online in Fenrir's voice.
     */
    private fun startOfflineCommandListen() {
        if (!localListenGuard.compareAndSet(false, true)) {
            sayInternetNeeded()
            return
        }
        localListening = true
        _orbState.value = OrbState.LISTENING
        showTransientError("offline - bolo ashik bhaiya")
        // Answer at once, then listen: cached Fenrir greeting first
        // (instant, offline, Fenrir only - never phone TTS), command
        // window opens right after it finishes. No cache yet: text
        // only and listening starts immediately, no other voice.
        val wakeCount = appContext.getSharedPreferences("jarvis_song", Context.MODE_PRIVATE)
            .let { sp ->
                val n = sp.getInt("offline_wakes", 0) + 1
                sp.edit().putInt("offline_wakes", n).apply(); n
            }
        awaitingSongYes = wakeCount % 5 == 0
        speakFenrirClip(
            FenrirClipCache.CLIP_GREETING, prefs.getPersona().greeting
        ) {
            if (awaitingSongYes) {
                speakFenrirClip(
                    FenrirClipCache.CLIP_SONG_OFFER, FenrirClipCache.SONG_OFFER_TEXT
                ) { micExecutor.execute { startOfflineListenNow() } }
            } else {
                micExecutor.execute { startOfflineListenNow() }
            }
        }
    }

    private fun startOfflineListenNow() {
        val listener = OfflineCommandListener(appContext)
        offlineCommandListener = listener
        listener.start(onPartial = { partial ->
            com.jarvis.assistant.features.LiveSubtitleOverlay
                .showUser(appContext, partial)
        }) { heard ->
            if (!heard.isNullOrBlank()) {
                com.jarvis.assistant.features.LiveSubtitleOverlay
                    .showUser(appContext, heard)
            }
            localListening = false
            localListenGuard.set(false)
            if (offlineCommandListener === listener) {
                offlineCommandListener = null
            }
            micExecutor.execute {
                // Offline switch by name ("maya", "hey kuttus", alias
                // "cut us"): switch, greet in the new voice, listen on.
                val switchTo = heard?.let {
                    com.jarvis.assistant.data.PersonaSwitch.detect(it)
                        ?: when (it.trim().lowercase()) {
                            "my a", "hey my a" ->
                                com.jarvis.assistant.data.Persona.MAYA
                            "a nisha", "hey a nisha" ->
                                com.jarvis.assistant.data.Persona.ANISHA
                            "cut us", "hey cut us" ->
                                com.jarvis.assistant.data.Persona.KUTTUS
                            else -> null
                        }
                }
                if (switchTo != null && switchTo != prefs.getPersona()) {
                    prefs.setPersona(switchTo)
                    com.jarvis.assistant.wake.WakeHandoff.clear()
                    awaitingSongYes = false
                    startOfflineCommandListen()
                    return@execute
                }
                val yesSong = awaitingSongYes && heard != null &&
                    heard.trim().lowercase() in setOf("yes", "haan", "play song", "play the song")
                awaitingSongYes = false
                val routed = if (yesSong) {
                    runCatching { directRouter.tryRoute("play song") }.getOrNull()
                } else heard?.let {
                    runCatching { directRouter.tryRoute(it) { ack -> speakAckParallel(ack) } }.getOrNull()
                }
                com.jarvis.assistant.wake.WakeHandoff.clear()
                if (routed != null) {
                    speakAnnouncementThenResumeWake(routed.announcementHindi, routed.followUpImoChat)
                } else {
                    sayInternetNeeded()
                }
            }
        }
    }

    /**
     * One short on-phone listen after wake, ONLINE path only (offline
     * uses [startOfflineCommandListen] with Vosk). Bengali/Hindi/English
     * mix. Router match -> execute + Hindi TTS + back to wake listening.
     * Other speech -> Gemini Live carrying the heard text as the command.
     * Silence/error -> normal Gemini greeting session (baseline).
     */
    private fun startLocalCommandListen() {
        if (!localListenGuard.compareAndSet(false, true)) {
            micExecutor.execute { startLiveSessionInternal(greetOnWake = true) }
            return
        }
        localListening = true
        _orbState.value = OrbState.LISTENING
        scope.launch {
            var finished = false
            var speechStarted = false
            fun finish(action: () -> Unit) {
                if (finished) return
                finished = true
                runCatching { localRecognizer?.destroy() }
                localRecognizer = null
                localListening = false
                localListenGuard.set(false)
                action()
            }
            fun toGemini(commandText: String?) {
                finish {
                    if (!commandText.isNullOrBlank()) {
                        com.jarvis.assistant.wake.WakeHandoff.offer(
                            commandText, hasTrailingSpeech = true
                        )
                    }
                    micExecutor.execute {
                        if (activeSession == null) {
                            startLiveSessionInternal(greetOnWake = true)
                        }
                    }
                }
            }
            try {
                val recognizer =
                    android.speech.SpeechRecognizer.createSpeechRecognizer(appContext)
                localRecognizer = recognizer
                // No speech within the window: normal greeting flow.
                val noSpeechJob = launch {
                    delay(2_600L)
                    if (!speechStarted) toGemini(null)
                }
                recognizer.setRecognitionListener(
                    object : android.speech.RecognitionListener {
                        override fun onReadyForSpeech(params: android.os.Bundle?) {}
                        override fun onBeginningOfSpeech() {
                            speechStarted = true
                            noSpeechJob.cancel()
                            launch {
                                delay(7_000L)
                                if (!finished) toGemini(null)
                            }
                        }
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onError(error: Int) {
                            // No match / timeout / any recognizer problem:
                            // Gemini fallback, exactly the baseline path.
                            toGemini(null)
                        }
                        override fun onResults(results: android.os.Bundle?) {
                            val texts = results?.getStringArrayList(
                                android.speech.SpeechRecognizer.RESULTS_RECOGNITION
                            ).orEmpty()
                            val heard = texts.firstOrNull { it.isNotBlank() }
                            if (!heard.isNullOrBlank()) {
                                com.jarvis.assistant.features.LiveSubtitleOverlay
                                    .showUser(appContext, heard)
                            }
                            if (heard.isNullOrBlank()) {
                                toGemini(null)
                                return
                            }
                            // Router runs off the main thread (app launch
                            // verification sleeps); mic is freed first.
                            finish {
                                micExecutor.execute {
                                    val routed = runCatching {
                                        directRouter.tryRoute(heard) { ack -> speakAckParallel(ack) }
                                    }.getOrNull()
                                    if (routed != null) {
                                        speakAnnouncementThenResumeWake(
                                            routed.announcementHindi, routed.followUpImoChat
                                        )
                                    } else {
                                        com.jarvis.assistant.wake.WakeHandoff
                                            .offer(heard, hasTrailingSpeech = true)
                                        if (activeSession == null) {
                                            startLiveSessionInternal(
                                                greetOnWake = true
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        override fun onPartialResults(partialResults: android.os.Bundle?) {
                            val partial = partialResults?.getStringArrayList(
                                android.speech.SpeechRecognizer.RESULTS_RECOGNITION
                            )?.firstOrNull { it.isNotBlank() }
                            if (!partial.isNullOrBlank()) {
                                speechStarted = true
                                com.jarvis.assistant.features.LiveSubtitleOverlay
                                    .showUser(appContext, partial)
                            }
                        }
                        override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
                    }
                )
                val intent = android.content.Intent(
                    android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH
                ).apply {
                    putExtra(
                        android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    // Bengali first: Hindi/English commands come back in
                    // Bengali script phonetically, which the router also
                    // understands. This recognizer is the online path;
                    // offline commands go through Vosk instead.
                    putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
                    putExtra(
                        android.speech.RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE,
                        "bn-BD"
                    )
                    putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                    putExtra(
                        android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true
                    )
                }
                recognizer.startListening(intent)
            } catch (_: Throwable) {
                toGemini(null)
            }
        }
    }

    private fun cancelLocalListen() {
        stopLocalSpeech()
        if (!localListening) return
        localListening = false
        localListenGuard.set(false)
        // Offline Vosk listen: cancel suppresses its callback, so a
        // Stop/manual tap is never resurrected by a late result.
        runCatching { offlineCommandListener?.cancel() }
        offlineCommandListener = null
        scope.launch {
            runCatching { localRecognizer?.cancel() }
            runCatching { localRecognizer?.destroy() }
            localRecognizer = null
        }
    }

    /** Direct-router announcement in cached Fenrir, then wake again.
     *  Dynamic announcements (battery/time/date) have no fixed clip:
     *  text only, never another voice. */
    /** v41 parallel ack: speak "khul raha hai" at once in own voice
     *  while launch verifies; does not resume wake (caller does). */
    private fun speakAckParallel(text: String) {
        showTransientError(text.lowercase())
        com.jarvis.assistant.features.LiveSubtitleOverlay
            .showAssistant(appContext, prefs.getPersona().displayName, text)
        Thread({
            val key = prefs.getApiKey().orEmpty()
            if (key.isNotBlank() && hasInternet()) {
                com.jarvis.assistant.features.StreamTts.speakStream(text) { sentence ->
                    com.jarvis.assistant.features.GeminiRest.speak(key, prefs.getPersona(), sentence)
                }
            }
        }, "JarvisAck").start()
    }

    private fun speakAnnouncementThenResumeWake(text: String, followUpImoChat: Boolean = false) {
        if (text == "JARVIS_OFF") { turnOffSession(); return }
        showTransientError(text.lowercase())
        speakFenrirClip(
            FenrirClipCache.clipForAnnouncement(text, prefs.getPersona()), text
        ) {
            if (followUpImoChat) {
                // v46: IMO opened with no chat named - ask was just
                // spoken (own voice + subtitle); now listen for the
                // name/number answer and open that chat. Never silent.
                startImoChatAnswerListen()
            } else {
                micExecutor.execute {
                    _orbState.value = OrbState.STANDBY
                    if (activeSession == null && prefs.shouldAlwaysListen() &&
                        hasRecordAudioPermission()
                    ) {
                        wakeWordEngine.start(
                            onWakeDetected = { onWakePhraseDetected() },
                            onError = { err -> showTransientError(err); scheduleWakeRestart() },
                            onStatus = { st -> showTransientError(st) }
                        )
                    }
                }
            }
        }
    }

    /** Listen once for "which IMO chat" answer (name or number). */
    private fun startImoChatAnswerListen() {
        if (!localListenGuard.compareAndSet(false, true)) {
            speakAnnouncementThenResumeWake("Ashik Bhaiya, chat ka naam phir se bolo")
            return
        }
        localListening = true
        _orbState.value = OrbState.LISTENING
        scope.launch {
            var finished = false
            fun finish(action: () -> Unit) {
                if (finished) return
                finished = true
                runCatching { localRecognizer?.destroy() }
                localRecognizer = null
                localListening = false
                localListenGuard.set(false)
                action()
            }
            fun resumeWake(msg: String) = finish {
                speakAnnouncementThenResumeWake(msg)
            }
            try {
                val recognizer = android.speech.SpeechRecognizer.createSpeechRecognizer(appContext)
                localRecognizer = recognizer
                launch { delay(9_000L); if (!finished) resumeWake("Ashik Bhaiya, sun nahi paya, chat ka naam phir bolo") }
                recognizer.setRecognitionListener(object : android.speech.RecognitionListener {
                    override fun onReadyForSpeech(p: android.os.Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(r: Float) {}
                    override fun onBufferReceived(b: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onError(e: Int) { resumeWake("Ashik Bhaiya, sun nahi paya, chat ka naam phir bolo") }
                    override fun onResults(results: android.os.Bundle?) {
                        val heard = results?.getStringArrayList(
                            android.speech.SpeechRecognizer.RESULTS_RECOGNITION
                        )?.firstOrNull { it.isNotBlank() }
                        if (heard.isNullOrBlank()) {
                            resumeWake("Ashik Bhaiya, sun nahi paya, chat ka naam phir bolo"); return
                        }
                        com.jarvis.assistant.features.LiveSubtitleOverlay.showUser(appContext, heard)
                        finish {
                            micExecutor.execute {
                                val query = parseImoChatQuery(heard)
                                val result = runCatching {
                                    com.jarvis.assistant.tools.ChatSender(appContext)
                                        .openChatOnly(query, "imo")
                                }.getOrNull()
                                val ok = result?.get("ok")?.takeIf { it.isJsonPrimitive }
                                    ?.let { runCatching { it.asBoolean }.getOrDefault(false) } ?: false
                                val name = result?.get("recipient")?.takeIf { it.isJsonPrimitive }
                                    ?.let { runCatching { it.asString }.getOrNull() }
                                speakAnnouncementThenResumeWake(
                                    if (ok) "${name ?: query} ki chat khul gayi Ashik Bhaiya"
                                    else "Ashik Bhaiya, $query ki chat khul nahi payi, naam phir bolo"
                                )
                            }
                        }
                    }
                    override fun onPartialResults(p: android.os.Bundle?) {
                        val partial = p?.getStringArrayList(
                            android.speech.SpeechRecognizer.RESULTS_RECOGNITION
                        )?.firstOrNull { it.isNotBlank() }
                        if (!partial.isNullOrBlank()) {
                            com.jarvis.assistant.features.LiveSubtitleOverlay.showUser(appContext, partial)
                        }
                    }
                    override fun onEvent(t: Int, p: android.os.Bundle?) {}
                })
                recognizer.startListening(android.content.Intent(
                    android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH
                ).apply {
                    putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
                    putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "bn-BD")
                    putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                    putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                })
            } catch (_: Throwable) {
                resumeWake("Ashik Bhaiya, sun nahi paya, chat ka naam phir bolo")
            }
        }
    }

    /** "2 number chat" / "দুই নাম্বার" -> "2"; "Rahim er chat kholo" -> "Rahim". */
    private fun parseImoChatQuery(heard: String): String {
        var t = heard.trim().lowercase()
        t = t.map { ch -> when (ch) { in '০'..'৯' -> '0' + (ch - '০'); in '०'..'९' -> '0' + (ch - '०'); else -> ch } }.joinToString("")
        val numWords = mapOf("ek" to 1,"এক" to 1,"one" to 1,"pehli" to 1,"prothom" to 1,"প্রথম" to 1,
            "do" to 2,"dui" to 2,"দুই" to 2,"two" to 2,"dusri" to 2,"দ্বিতীয়" to 2,
            "teen" to 3,"tin" to 3,"তিন" to 3,"three" to 3,"tisri" to 3,"তৃতীয়" to 3,
            "char" to 4,"চার" to 4,"four" to 4,"panch" to 5,"পাঁচ" to 5,"five" to 5)
        if (listOf("number","নাম্বার","নম্বর","chat","চ্যাট").any { t.contains(it) }) {
            Regex("""(\d{1,2})""").find(t)?.let { return it.groupValues[1] }
            for ((w, n) in numWords) if (" $t ".contains(" $w ")) return n.toString()
        }
        listOf("chat kholo","chat khol","চ্যাট খোলো","chat open","er chat","র চ্যাট","ki chat","chat","চ্যাট",
               "kholo","খোলো","open karo","open koro","open","khol do","খুলে দাও","please")
            .sortedByDescending { it.length }
            .forEach { t = " $t ".replace(" $it ", " ").trim() }
        return t.replace(Regex("""\s+"""), " ").trim().ifBlank { heard.trim() }
    }

    /**
     * Play a cached Fenrir clip locally with the same ducking as the
     * live session: video/call sound lowers while Fenrir speaks and
     * restores exactly after. No cached clip (first run, dynamic
     * text): show the text, stay silent - NEVER phone TTS or any
     * other voice - trigger cache generation for next time online,
     * and run [onDone] at once so listening/wake is never delayed.
     */
    private fun speakFenrirClip(clipId: String?, fallbackText: String, onDone: () -> Unit) {
        _subtitle.value = fallbackText
        com.jarvis.assistant.features.LiveSubtitleOverlay
            .showAssistant(appContext, prefs.getPersona().displayName, fallbackText)
        val gen = localSpeechGen.incrementAndGet()
        Thread({
            val pcm = clipId?.let {
                FenrirClipCache.getClipPcm(
                    appContext, it, prefs.getFenrirStyle(), prefs.getPersona()
                )
            }
            if (pcm == null) {
                // v34 fix: a missing cache clip (camera_on was new in
                // v33 and never generated for Anisha) must NOT be
                // text-only while online with his key. Generate and
                // speak NOW in the persona's own voice, and cache in
                // the background for offline next time. No substitute
                // voice ever; offline/no-key stays honest text.
                FenrirClipCache.ensureAsync(appContext, prefs)
                val key = prefs.getApiKey().orEmpty()
                if (key.isNotBlank() && hasInternet()) {
                    _orbState.value = OrbState.SPEAKING
                    val spoke = com.jarvis.assistant.features.GeminiRest
                        .speak(key, prefs.getPersona(), fallbackText)
                    _orbState.value = OrbState.LISTENING
                    if (!spoke) {
                        showTransientError("voice hoilo na ashik bhaiya: " + (com.jarvis.assistant.live.FenrirPreview.lastError ?: "unknown"))
                    }
                } else {
                    showTransientError(
                        "internet aur api key chahiye ashik bhaiya, voice ke liye"
                    )
                }
                if (gen == localSpeechGen.get()) onDone()
                return@Thread
            }
            var router: AudioSessionRouter? = null
            var player: PcmPlayer? = null
            try {
                val r = AudioSessionRouter(
                    appContext,
                    onGainChanged = { gain -> player?.setOutputGain(gain) }
                )
                router = r
                val pl = PcmPlayer(
                    onLevel = { level -> _audioLevel.value = level },
                    onPlaybackStateChanged = { playing ->
                        r.setSpeaking(playing)
                        _orbState.value =
                            if (playing) OrbState.SPEAKING else OrbState.LISTENING
                        if (!playing) _audioLevel.value = 0f
                    }
                )
                player = pl
                localSpeechPlayer = pl
                r.acquire()
                // Duck from the first moment, through the clip.
                r.duckLease(1_000L)
                pl.start()
                pl.enqueue(pcm)
                pl.awaitDrain(10_000L)
            } catch (_: Throwable) {
                // Clip playback is best-effort; onDone still runs.
            } finally {
                runCatching { player?.stop() }
                if (localSpeechPlayer === player) localSpeechPlayer = null
                // Restores ducked volumes exactly; leaves a live
                // call's mode/route untouched.
                runCatching { router?.release() }
            }
            // A Stop/manual tap during the clip suppresses onDone, so
            // offline listening or wake can never resurrect after it.
            if (gen == localSpeechGen.get()) onDone()
        }, "JarvisFenrirClip").start()
    }

    /** Stop any cached-clip playback and suppress its onDone. */
    private fun stopLocalSpeech() {
        localSpeechGen.incrementAndGet()
        runCatching { localSpeechPlayer?.interrupt() }
        runCatching { localSpeechPlayer?.stop() }
        localSpeechPlayer = null
    }

    private fun hasInternet(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /**
     * No internet and the command is not a direct-router command: AI
     * talk needs internet (Fenrir is a server voice), so say so in
     * the cached Fenrir clip and go back to offline wake listening. Wake
     * hearing and router phone commands themselves work offline.
     */
    private fun sayInternetNeeded() {
        showTransientError("internet chahiye ashik bhaiya")
        speakFenrirClip(
            FenrirClipCache.CLIP_INTERNET,
            "Internet chahiye Ashik Bhaiya, internet on karo phir bolo"
        ) {
            micExecutor.execute {
                _orbState.value = OrbState.STANDBY
                if (activeSession == null && prefs.shouldAlwaysListen() && hasRecordAudioPermission()) {
                    wakeWordEngine.start(
                        onWakeDetected = { onWakePhraseDetected() },
                        onError = { err -> showTransientError(err); scheduleWakeRestart() },
                        onStatus = { st -> showTransientError(st) }
                    )
                }
            }
        }
    }

    private fun startLiveSessionInternal(greetOnWake: Boolean = false) {
        if (activeSession != null) return
        val session = LiveVoiceSession(
            context = appContext,
            prefs = prefs,
            toolDispatcher = toolDispatcher,
            onStateChanged = { state -> _orbState.value = state },
            onAudioLevel = { level -> _audioLevel.value = level },
            onPhoneTaskRunning = { running ->
                _phoneTaskRunning.value = running
                if (prefs.shouldAlwaysListen()) {
                    JarvisForegroundService.updateNotificationState(appContext, taskRunning = running)
                }
            },
            onError = { err -> showTransientError(err) },
            onSessionFinished = { handleSessionFinished() },
            onSubtitle = { text ->
                _subtitle.value = text
                if (!text.isNullOrBlank()) {
                    com.jarvis.assistant.features.LiveSubtitleOverlay
                        .showAssistant(appContext, prefs.getPersona().displayName, text)
                }
            }
        )
        activeSession = session
        session.start(greetOnWake = greetOnWake)
    }

    /** User said tum off ho jao: session/local listen/song stop,
     *  Fenrir off clip speaks, then ONLY wake listening remains.
     *  Nothing auto-turns Jarvis back on; a new Hey Jarvis wake is
     *  the only way back. */
    fun turnOffSession() {
        cancelLocalListen()
        com.jarvis.assistant.audio.EmbeddedSongPlayer.stop()
        micExecutor.execute {
            val session = activeSession
            activeSession = null
            runCatching { session?.stop() }
            speakFenrirClip(
                FenrirClipCache.CLIP_OFF, prefs.getPersona().offText
            ) {
                micExecutor.execute {
                    _orbState.value = OrbState.STANDBY
                    _audioLevel.value = 0f
                    if (prefs.shouldAlwaysListen() && hasRecordAudioPermission()) {
                        wakeWordEngine.start(
                            onWakeDetected = { onWakePhraseDetected() },
                            onError = { err -> showTransientError(err); scheduleWakeRestart() },
                            onStatus = { st -> showTransientError(st) }
                        )
                    }
                }
            }
        }
    }

    @Volatile private var awaitingSongYes = false

    private fun handleSessionFinished() {
        FenrirClipCache.ensureAsync(appContext, prefs)
        // Keep the connection warm briefly: a wake right after this
        // session reuses the pooled TCP/TLS instead of a cold connect.
        com.jarvis.assistant.live.GeminiLiveClient.warmConnection()
        micExecutor.execute {
            activeSession = null
            _orbState.value = OrbState.STANDBY
            _audioLevel.value = 0f
            _subtitle.value = null
            _phoneTaskRunning.value = false
            if (prefs.shouldAlwaysListen() && hasRecordAudioPermission()) {
                // Keep the foreground service alive and resume wake listening
                // immediately after every reply/action session ends.
                runCatching {
                    ContextCompat.startForegroundService(
                        appContext, Intent(appContext, JarvisForegroundService::class.java)
                    )
                }
                JarvisForegroundService.updateNotificationState(appContext, taskRunning = false)
                wakeWordEngine.start(
                    onWakeDetected = { onWakePhraseDetected() },
                    onError = { err -> showTransientError(err); scheduleWakeRestart() },
                    onStatus = { s -> showTransientError(s) }
                )
            }
        }
    }

    private fun showTransientError(message: String) {
        scope.launch {
            errorClearJob?.cancel()
            _transientError.value = message.lowercase()
            errorClearJob = launch {
                delay(4_500L)
                _transientError.value = null
            }
        }
    }

    private fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }


    /** Pithe duibar toka: instant wake, speaks at once, own voice. */
    private fun onBackTapWake() {
        _subtitle.value = "Back tap bujhlam Ashik Bhaiya"
        com.jarvis.assistant.features.EnergyAware.maybeDim(appContext)
        if (com.jarvis.assistant.features.SensorGuard.faceDownPlaced) return
        if (!hasRecordAudioPermission()) return
        // Back-tap is its own wake switch: it works in background /
        // screen-on even if wake-word listening was toggled off,
        // unless he pressed Stop (user-stopped = off means off).
        if (prefs.isUserStopped()) return
        if (activeSession != null || localListening) {
            // Re-wake interrupts and greets from the beginning.
            cancelLocalListen()
            micExecutor.execute {
                activeSession?.stop(); activeSession = null
                onWakePhraseDetected()
            }
            return
        }
        onWakePhraseDetected()
    }

    /** Re-register sensors (service/activity resume, process restart). */
    fun ensureSensorGuard() {
        com.jarvis.assistant.features.SensorGuard.start(
            appContext,
            onBackTap = { onBackTapWake() },
            onFaceDownChanged = { down ->
                if (down) {
                    micExecutor.execute { wakeWordEngine.stopSync() }
                    _orbState.value = OrbState.STANDBY
                } else if (activeSession == null && !localListening &&
                    prefs.shouldAlwaysListen() && hasRecordAudioPermission()
                ) {
                    ensureWakeListeningIfStandby()
                }
            }
        )
    }

    companion object {
        @Volatile
        private var instance: JarvisController? = null

        fun getInstance(context: Context): JarvisController {
            return instance ?: synchronized(this) {
                instance ?: JarvisController(context.applicationContext).also { instance = it }
            }
        }
    }
}
