package com.jarvis.assistant.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages user settings and stores the Gemini API key exclusively in EncryptedSharedPreferences.
 */
class JarvisPreferences(context: Context) {

    private val appContext = context.applicationContext

    private val securePrefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            appContext,
            SECURE_PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)

    private val _maskedApiKeyFlow = MutableStateFlow(computeMaskedKey())
    val maskedApiKeyFlow: StateFlow<String> = _maskedApiKeyFlow.asStateFlow()

    private val _hasApiKeyFlow = MutableStateFlow(!getApiKey().isNullOrBlank())
    val hasApiKeyFlow: StateFlow<Boolean> = _hasApiKeyFlow.asStateFlow()

    private val _voiceFlow = MutableStateFlow(getVoice())
    val voiceFlow: StateFlow<String> = _voiceFlow.asStateFlow()

    private val _personaFlow = MutableStateFlow(getPersona())
    val personaFlow: StateFlow<Persona> = _personaFlow.asStateFlow()

    private val _wakeWordEnabledFlow = MutableStateFlow(isWakeWordEnabled())
    val wakeWordEnabledFlow: StateFlow<Boolean> = _wakeWordEnabledFlow.asStateFlow()

    private val _isDarkThemeFlow = MutableStateFlow(isDarkTheme())
    val isDarkThemeFlow: StateFlow<Boolean> = _isDarkThemeFlow.asStateFlow()

    fun getApiKey(): String? = securePrefs.getString(KEY_API_KEY, null)?.trim()?.ifBlank { null }

    fun setApiKey(rawKey: String) {
        val cleaned = rawKey.trim()
        if (cleaned.isEmpty()) {
            clearApiKey()
            return
        }
        securePrefs.edit().putString(KEY_API_KEY, cleaned).apply()
        refreshKeyFlows()
    }

    fun clearApiKey() {
        securePrefs.edit().remove(KEY_API_KEY).apply()
        refreshKeyFlows()
    }

    fun getVoice(): String {
        val saved = prefs.getString(KEY_VOICE, JarvisConstants.DEFAULT_VOICE)
        return if (saved != null && saved in JarvisConstants.ALL_VOICES) {
            saved
        } else {
            JarvisConstants.DEFAULT_VOICE
        }
    }

    fun setVoice(voiceName: String) {
        if (voiceName !in JarvisConstants.ALL_VOICES) return
        prefs.edit().putString(KEY_VOICE, voiceName).apply()
        _voiceFlow.value = voiceName
    }

    /** Current assistant (Jarvis/Angel/Anisha/Maya/Kuttus), persisted. */
    fun getPersona(): Persona = Persona.fromKey(prefs.getString(KEY_PERSONA, null))

    fun setPersona(persona: Persona) {
        prefs.edit().putString(KEY_PERSONA, persona.key).apply()
        _personaFlow.value = persona
        // Keep the legacy voice pref in step with the persona voice.
        prefs.edit().putString(KEY_VOICE, persona.voiceName).apply()
        _voiceFlow.value = persona.voiceName
    }

    /** Fenrir style: Classic / Deep / Fun. Default Fun until user chooses. */
    fun getFenrirStyle(): String =
        prefs.getString(KEY_FENRIR_STYLE, "Fun")?.takeIf { it in listOf("Classic", "Deep", "Fun") } ?: "Fun"

    fun setFenrirStyle(style: String) {
        if (style in listOf("Classic", "Deep", "Fun")) {
            prefs.edit().putString(KEY_FENRIR_STYLE, style).apply()
        }
    }

    fun isWakeWordEnabled(): Boolean = prefs.getBoolean(KEY_WAKE_WORD, true)

    fun setWakeWordEnabled(enabled: Boolean) {
        // Turning always-listen ON is an explicit user start: clear any
        // earlier user-stop so watchdog/boot/swipe-restart may run again.
        // Turning it OFF is a user stop: nothing may resurrect listening.
        // commit(), not apply(): a user stop must be on disk before any
        // process death / swipe-away, or a restart path could resurrect
        // listening the user deliberately stopped.
        prefs.edit()
            .putBoolean(KEY_WAKE_WORD, enabled)
            .putBoolean(KEY_USER_STOPPED, !enabled)
            .commit()
        _wakeWordEnabledFlow.value = enabled
    }

    /**
     * Persisted "user pressed Stop" flag. Survives process death, swipe-away
     * and reboot, so no alarm/watchdog/boot path restarts listening after a
     * deliberate stop. Cleared only by explicitly enabling wake word again.
     */
    fun isUserStopped(): Boolean = prefs.getBoolean(KEY_USER_STOPPED, false)

    fun setUserStopped(stopped: Boolean) {
        // commit(): the stop flag must survive immediate process death.
        prefs.edit().putBoolean(KEY_USER_STOPPED, stopped).commit()
    }

    /** True only when the user wants always-listen AND has not pressed Stop. */
    fun shouldAlwaysListen(): Boolean = isWakeWordEnabled() && !isUserStopped()

    fun isDarkTheme(): Boolean = prefs.getBoolean(KEY_DARK_THEME, true)

    fun setDarkTheme(isDark: Boolean) {
        prefs.edit().putBoolean(KEY_DARK_THEME, isDark).apply()
        _isDarkThemeFlow.value = isDark
    }

    fun getUserName(): String = prefs.getString(KEY_USER_NAME, "")?.trim().orEmpty()

    fun getLanguage(): String = prefs.getString(KEY_LANGUAGE, "auto")?.trim().orEmpty().ifBlank { "auto" }

    fun isBackTapEnabled(): Boolean = prefs.getBoolean("back_tap_enabled", true)
    fun setBackTapEnabled(v: Boolean) { prefs.edit().putBoolean("back_tap_enabled", v).apply() }
    fun getBackTapSensitivity(): Int = prefs.getInt("back_tap_sensitivity", 2)
    fun setBackTapSensitivity(v: Int) { prefs.edit().putInt("back_tap_sensitivity", v.coerceIn(1,3)).apply() }
    fun isScamShieldEnabled(): Boolean = prefs.getBoolean("scam_shield_enabled", true)
    fun setScamShieldEnabled(v: Boolean) { prefs.edit().putBoolean("scam_shield_enabled", v).apply() }
    fun isLiveSubtitleEnabled(): Boolean = prefs.getBoolean("live_subtitle_enabled", true)
    fun setLiveSubtitleEnabled(v: Boolean) { prefs.edit().putBoolean("live_subtitle_enabled", v).apply() }
    fun isEnergyAwareEnabled(): Boolean = prefs.getBoolean("energy_aware_enabled", true)
    fun setEnergyAwareEnabled(v: Boolean) { prefs.edit().putBoolean("energy_aware_enabled", v).apply() }
    fun hasShownBatteryPrompt(): Boolean = prefs.getBoolean(KEY_BATTERY_PROMPT_SHOWN, false)

    fun markBatteryPromptShown() {
        prefs.edit().putBoolean(KEY_BATTERY_PROMPT_SHOWN, true).apply()
    }

    private fun refreshKeyFlows() {
        _maskedApiKeyFlow.value = computeMaskedKey()
        _hasApiKeyFlow.value = !getApiKey().isNullOrBlank()
    }

    private fun computeMaskedKey(): String {
        val key = getApiKey() ?: return "not set"
        return if (key.length <= 4) {
            "........"
        } else {
            "........" + key.takeLast(4)
        }
    }

    companion object {
        private const val SECURE_PREFS_NAME = "jarvis_secure_prefs"
        private const val SETTINGS_PREFS_NAME = "jarvis_settings"
        private const val KEY_API_KEY = "gemini_api_key"
        private const val KEY_VOICE = "selected_voice"
        private const val KEY_PERSONA = "selected_persona"
        private const val KEY_FENRIR_STYLE = "fenrir_style"
        private const val KEY_WAKE_WORD = "wake_word_enabled"
        private const val KEY_USER_STOPPED = "user_stopped_listening"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_USER_NAME = "user_name"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_BATTERY_PROMPT_SHOWN = "battery_prompt_shown"
    }
}
