package com.jarvis.assistant.service

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.live.DuoEngine
import com.jarvis.assistant.live.LiveVoiceSession
import com.jarvis.assistant.tools.ToolDispatcher
import com.jarvis.assistant.ui.home.DuoMode
import com.jarvis.assistant.ui.orb.OrbState
import com.jarvis.assistant.wake.WakeWordEngine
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
    private val toolDispatcher = ToolDispatcher(
        context = appContext,
        prefs = prefs,
        onVoiceSwitched = {
            activeSession?.requestVoiceReconnect()
        }
    )

    private val _orbState = MutableStateFlow(OrbState.STANDBY)
    val orbState: StateFlow<OrbState> = _orbState.asStateFlow()

    private val _duoMode = MutableStateFlow(DuoMode.DUO)
    val duoMode: StateFlow<DuoMode> = _duoMode.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _subtitleUser = MutableStateFlow("")
    val subtitleUser: StateFlow<String> = _subtitleUser.asStateFlow()

    private val _subtitleJarvis = MutableStateFlow("")
    val subtitleJarvis: StateFlow<String> = _subtitleJarvis.asStateFlow()

    private val _transientError = MutableStateFlow<String?>(null)
    val transientError: StateFlow<String?> = _transientError.asStateFlow()

    private val _phoneTaskRunning = MutableStateFlow(false)
    val phoneTaskRunning: StateFlow<Boolean> = _phoneTaskRunning.asStateFlow()

    @Volatile
    private var activeSession: LiveVoiceSession? = null
    @Volatile
    private var duoEngine: DuoEngine? = null
    @Volatile
    private var switchingToDuo = false
    private var errorClearJob: Job? = null

    private val floatingFace = FloatingFace(appContext)
    private val subtitleOverlay = SubtitleOverlay(appContext)
    private var subtitleClearJob: Job? = null
    private var lastSubtitleMs = 0L
    private var lastSubtitleFromUser = true

    /** True while Jarvis's own screen is in front: floating face stays hidden. */
    @Volatile var appInForeground: Boolean = false
        set(value) {
            field = value
            refreshFloatingFace()
            refreshSubtitleOverlay()
        }

    init {
        scope.launch {
            _audioLevel.collect { floatingFace.audioLevel = it }
        }
        scope.launch {
            _orbState.collect { refreshFloatingFace() }
        }
        scope.launch {
            _duoMode.collect { refreshFloatingFace() }
        }
        scope.launch {
            _subtitleUser.collect { refreshSubtitleOverlay() }
        }
        scope.launch {
            _subtitleJarvis.collect { refreshSubtitleOverlay() }
        }
    }

    private fun refreshFloatingFace() {
        val talking = activeSession != null || duoEngine != null
        if (talking && !appInForeground && _orbState.value != OrbState.STANDBY) {
            floatingFace.show(_duoMode.value)
        } else {
            floatingFace.hide()
        }
    }

    /** Live subtitle: small text only, no box. Inside the app HomeScreen
     *  shows it; outside, the overlay shows it on any screen. */
    private fun refreshSubtitleOverlay() {
        if (!appInForeground &&
            (_subtitleUser.value.isNotBlank() || _subtitleJarvis.value.isNotBlank())
        ) {
            subtitleOverlay.show(_subtitleUser.value, _subtitleJarvis.value)
        } else {
            subtitleOverlay.hide()
        }
    }

    private fun appendSubtitle(fromUser: Boolean, fragment: String) {
        val text = fragment.trim()
        if (text.isEmpty()) return
        val now = System.currentTimeMillis()
        val fresh = now - lastSubtitleMs > 2_500L || lastSubtitleFromUser != fromUser
        lastSubtitleMs = now
        lastSubtitleFromUser = fromUser
        if (fromUser) {
            _subtitleUser.value =
                if (fresh || _subtitleUser.value.isBlank()) text
                else _subtitleUser.value + " " + text
        } else {
            val name = if (_duoMode.value == DuoMode.SOLO_GIRL) "Anisha" else "Jarvis"
            _subtitleJarvis.value =
                if (fresh || _subtitleJarvis.value.isBlank()) "$name: $text"
                else _subtitleJarvis.value + " " + text
        }
        subtitleClearJob?.cancel()
        subtitleClearJob = scope.launch {
            delay(4_000L)
            clearSubtitles()
        }
    }

    private fun clearSubtitles() {
        _subtitleUser.value = ""
        _subtitleJarvis.value = ""
        subtitleOverlay.hide()
    }

    fun syncWakeWordServiceState() {
        val shouldRun = prefs.isWakeWordEnabled() && hasRecordAudioPermission()
        if (shouldRun) {
            val intent = Intent(appContext, JarvisForegroundService::class.java)
            ContextCompat.startForegroundService(appContext, intent)
            ensureWakeListeningIfStandby()
        } else {
            stopWakeWordOnly()
            if (activeSession == null && duoEngine == null) {
                appContext.stopService(Intent(appContext, JarvisForegroundService::class.java))
            }
        }
    }

    fun ensureWakeListeningIfStandby() {
        micExecutor.execute {
            if (activeSession != null || duoEngine != null) return@execute
            if (!prefs.isWakeWordEnabled() || !hasRecordAudioPermission()) {
                wakeWordEngine.stopSync()
                return@execute
            }
            if (!wakeWordEngine.isRunning()) {
                wakeWordEngine.start(
                    onWakeDetected = { phrase -> onWakePhraseDetected(phrase) },
                    onError = { err -> showTransientError(err) }
                )
            }
        }
    }

    fun stopWakeWordOnly() {
        micExecutor.execute {
            wakeWordEngine.stopSync()
        }
    }

    fun toggleManualSession() {
        micExecutor.execute {
            val duo = duoEngine
            if (duo != null) {
                duo.stop()
                return@execute
            }
            val running = activeSession
            if (running != null) {
                running.stop()
                return@execute
            }
            if (!hasRecordAudioPermission()) {
                showTransientError("mic permission needed")
                return@execute
            }
            if (prefs.getApiKey().isNullOrBlank()) {
                showTransientError("add your api key in settings")
                return@execute
            }
            wakeWordEngine.stopSync()
            startLiveSessionInternal()
        }
    }

    fun cancelActiveTask() {
        toolDispatcher.cancel()
        _phoneTaskRunning.value = false
        JarvisForegroundService.updateNotificationState(appContext, taskRunning = false)
    }

    fun stopAll() {
        micExecutor.execute {
            duoEngine?.stop()
            duoEngine = null
            switchingToDuo = false
            activeSession?.stop()
            activeSession = null
            wakeWordEngine.stopSync()
            _orbState.value = OrbState.STANDBY
            _audioLevel.value = 0f
            _phoneTaskRunning.value = false
            floatingFace.hide()
            clearSubtitles()
        }
    }

    private fun onWakePhraseDetected(phrase: String = "") {
        micExecutor.execute {
            wakeWordEngine.stopSync()
            if (phrase.contains("anisha")) {
                _duoMode.value = DuoMode.SOLO_GIRL
                prefs.setVoice("Kore")
            } else if (phrase.contains("jarvis")) {
                _duoMode.value = DuoMode.SOLO_BOY
                prefs.setVoice("Fenrir")
            }
            if (prefs.getApiKey().isNullOrBlank()) {
                showTransientError("add your api key in settings")
                if (prefs.isWakeWordEnabled() && hasRecordAudioPermission()) {
                    wakeWordEngine.start(
                        onWakeDetected = { phrase -> onWakePhraseDetected(phrase) },
                        onError = { err -> showTransientError(err) }
                    )
                }
                return@execute
            }
            startLiveSessionInternal()
        }
    }

    private fun startLiveSessionInternal() {
        if (activeSession != null) return
        val session = LiveVoiceSession(
            context = appContext,
            prefs = prefs,
            toolDispatcher = toolDispatcher,
            onStateChanged = { state -> _orbState.value = state },
            onAudioLevel = { level -> _audioLevel.value = level },
            onPhoneTaskRunning = { running ->
                _phoneTaskRunning.value = running
                if (prefs.isWakeWordEnabled()) {
                    JarvisForegroundService.updateNotificationState(appContext, taskRunning = running)
                }
            },
            onUserText = { text -> appendSubtitle(true, text); updateDuoMode(text) },
            onJarvisText = { text -> appendSubtitle(false, text) },
            onError = { err -> showTransientError(err) },
            onSessionFinished = { handleSessionFinished() }
        )
        activeSession = session
        session.start()
    }

    private fun updateDuoMode(text: String) {
        val t = text.lowercase()
        val wantsDuo = "duo" in t || "dono" in t || "dujon" in t ||
            "দুজন" in t || "ডুয়ো" in t
        _duoMode.value = when {
            wantsDuo -> DuoMode.DUO
            "anisha" in t || "আনিশা" in t -> DuoMode.SOLO_GIRL
            "jarvis" in t || "জার্ভিস" in t -> DuoMode.SOLO_BOY
            else -> _duoMode.value
        }
        if (wantsDuo && duoEngine == null) {
            // Hand the mic to the duo engine: stop the live session first,
            // then start duo discussion (see handleSessionFinished).
            val session = activeSession
            if (session != null) {
                switchingToDuo = true
                session.stop()
            } else {
                micExecutor.execute {
                    wakeWordEngine.stopSync()
                    startDuoInternal()
                }
            }
            return
        }
        val voice = if (_duoMode.value == DuoMode.SOLO_GIRL) "Kore" else "Fenrir"
        if (prefs.getVoice() != voice) {
            prefs.setVoice(voice)
            activeSession?.requestVoiceReconnect()
        }
    }

    private fun startDuoInternal() {
        if (duoEngine != null || activeSession != null) return
        if (prefs.getApiKey().isNullOrBlank()) {
            showTransientError("add your api key in settings")
            ensureWakeListeningIfStandby()
            return
        }
        _duoMode.value = DuoMode.DUO
        val engine = DuoEngine(
            context = appContext,
            prefs = prefs,
            onStateChanged = { state -> _orbState.value = state },
            onAudioLevel = { level -> _audioLevel.value = level },
            onError = { err -> showTransientError(err) },
            onUserText = { text -> appendSubtitle(true, text) },
            onJarvisText = { text ->
                // Duo lines already carry the speaker name; show as-is.
                lastSubtitleMs = System.currentTimeMillis()
                lastSubtitleFromUser = false
                _subtitleJarvis.value = text
                subtitleClearJob?.cancel()
                subtitleClearJob = scope.launch {
                    delay(6_000L)
                    clearSubtitles()
                }
            },
            onFinished = { nextMode -> handleDuoFinished(nextMode) }
        )
        duoEngine = engine
        engine.start()
    }

    private fun handleDuoFinished(nextMode: DuoMode?) {
        micExecutor.execute {
            duoEngine = null
            _audioLevel.value = 0f
            when (nextMode) {
                DuoMode.SOLO_GIRL -> {
                    _duoMode.value = DuoMode.SOLO_GIRL
                    prefs.setVoice("Kore")
                    startLiveSessionInternal()
                }
                DuoMode.SOLO_BOY -> {
                    _duoMode.value = DuoMode.SOLO_BOY
                    prefs.setVoice("Fenrir")
                    startLiveSessionInternal()
                }
                else -> {
                    _orbState.value = OrbState.STANDBY
                    if (prefs.isWakeWordEnabled() && hasRecordAudioPermission()) {
                        JarvisForegroundService.updateNotificationState(
                            appContext, taskRunning = false
                        )
                        wakeWordEngine.start(
                            onWakeDetected = { phrase -> onWakePhraseDetected(phrase) },
                            onError = { err -> showTransientError(err) }
                        )
                    }
                }
            }
        }
    }

    private fun handleSessionFinished() {
        micExecutor.execute {
            activeSession = null
            if (switchingToDuo) {
                switchingToDuo = false
                wakeWordEngine.stopSync()
                startDuoInternal()
                return@execute
            }
            _orbState.value = OrbState.STANDBY
            _audioLevel.value = 0f
            _phoneTaskRunning.value = false
            if (prefs.isWakeWordEnabled() && hasRecordAudioPermission()) {
                JarvisForegroundService.updateNotificationState(appContext, taskRunning = false)
                wakeWordEngine.start(
                    onWakeDetected = { phrase -> onWakePhraseDetected(phrase) },
                    onError = { err -> showTransientError(err) }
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
