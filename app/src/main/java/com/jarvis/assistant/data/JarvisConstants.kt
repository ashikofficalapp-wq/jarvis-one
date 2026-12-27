package com.jarvis.assistant.data

/**
 * Core app-wide constants for wake phrases, Gemini Live model/endpoint, and voices.
 */
object JarvisConstants {
    val WAKE_PHRASES: List<String> = listOf("hey jarvis", "ok jarvis", "jarvis")

    const val GEMINI_MODEL = "models/gemini-3.1-flash-live-preview"
    const val GEMINI_WS_ENDPOINT =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    const val DEFAULT_VOICE = "Fenrir"
    const val JARVIS_VOICE = "Fenrir"
    const val ANISHA_VOICE = "Kore"

    /** Duo brain line + transcription models, tried in order. */
    val BRAIN_MODELS: List<String> = listOf(
        "gemini-3-flash-preview",
        "gemini-3.1-flash-lite",
        "gemini-2.5-flash"
    )

    /** Duo TTS line models, tried in order. */
    val TTS_MODELS: List<String> = listOf(
        "gemini-3.1-flash-tts-preview",
        "gemini-2.5-flash-preview-tts",
        "gemini-2.5-pro-preview-tts"
    )
    val FEMALE_VOICES: Set<String> = setOf("Kore")
    val ALL_VOICES: List<String> = listOf("Fenrir", "Kore")
}
