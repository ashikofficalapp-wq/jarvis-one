package com.jarvis.assistant.data

/**
 * Core app-wide constants for wake phrases, Gemini Live model/endpoint, and voices.
 * Five assistants, five Gemini prebuilt voices: Jarvis=Fenrir (styles
 * Classic / Deep / Fun), Angel=Aoede, Anisha=Leda, Maya=Kore, Kuttus=Puck.
 * No phone TTS, no other/random voice for any persona.
 */
object JarvisConstants {
    val WAKE_PHRASES: List<String> = listOf(
        "hey jarvis", "jarvis", "hey angel", "angel", "hey maya", "maya",
        "hey anisha", "anisha", "hey kuttus", "kuttus"
    )

    const val GEMINI_MODEL = "models/gemini-3.1-flash-live-preview"
    const val GEMINI_WS_ENDPOINT =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    const val DEFAULT_VOICE = "Fenrir"
    val FEMALE_VOICES: Set<String> = setOf("Aoede", "Leda", "Kore")
    /** The only voices ever sent to Gemini: one per persona. */
    val ALL_VOICES: List<String> = listOf("Fenrir", "Aoede", "Leda", "Kore", "Puck")

    val FENRIR_STYLES: List<String> = listOf("Classic", "Deep", "Fun")

    /** The ONE Fenrir preview line (Hindi, developer identity), online only. */
    const val FENRIR_PREVIEW_LINE_HINDI =
        "Mujhe Ashik Bhaiya ne banaya hai. Woh ek coding developer hain. Ashik Bhaiya app aur website banate hain. Kya tum app ya website banwana chahte ho? Toh main Ashik Bhaiya ka contact number de sakta hoon."

    /** Style direction prefix for TTS-style preview generation. */
    fun fenrirStyleDirection(style: String): String = when (style) {
        "Classic" -> "Say in a classic, calm, clear, respectful tone: "
        "Deep" -> "Say in a deep, powerful, confident, commanding tone, slowly: "
        else -> "Say in a fun, playful, lively, cheerful tone: "
    }
}
