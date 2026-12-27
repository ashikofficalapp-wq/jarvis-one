package com.jarvis.assistant.data

/**
 * The five assistants. One app, five personas: each has its own home
 * interface (design + colour), personality and Gemini prebuilt voice.
 * Jarvis keeps the Fenrir voice and the exact greeting/identity lines;
 * the others use the same shape with their own name. No phone TTS and
 * no other/random voice is ever used for any persona.
 */
enum class Persona(
    val key: String,
    val displayName: String,
    /** Gemini prebuilt voice name (Live + TTS clip generation). */
    val voiceName: String,
    /** Persona colour as ARGB, matching the approved GIF previews. */
    val colorArgb: Long,
    /** Bundled centre artwork asset, null for Jarvis (drawn orb). */
    val assetFile: String?,
    /** Mouth-closed frame for full-screen girls, null otherwise. */
    val mouthClosedFile: String? = null,
    /** Original-picture thumbnail for the selector button. */
    val thumbFile: String,
    val greeting: String,
    val identityText: String,
    val offText: String,
    /** Personality direction for the live system prompt. */
    val personality: String,
    /** TTS style direction prefix for offline clip generation. */
    val clipDirection: String,
    /** Spoken name variants (roman + Bengali script) for switch phrases. */
    val nameVariants: List<String>
) {
    JARVIS(
        key = "jarvis",
        displayName = "Jarvis",
        voiceName = "Fenrir",
        colorArgb = 0xFF0096FF,
        assetFile = null,
        thumbFile = "persona/jarvis.webp",
        greeting = "Ashik Bhaiya, main Jarvis hoon, kya kaam karna hai batao",
        identityText = "Mujhe Ashik Bhaiya ne banaya hai. Woh ek coding developer hain. " +
            "Ashik Bhaiya app aur website banate hain. Kya tum app ya website banwana " +
            "chahte ho? Toh main Ashik Bhaiya ka contact number de sakta hoon.",
        offText = "Theek hai Ashik Bhaiya, main off ho raha hoon",
        personality = "confident, sharp, don-like: calm command, quick answers, " +
            "a little swagger, never slow or unsure",
        clipDirection = "", // Jarvis uses the Classic/Deep/Fun style direction
        nameVariants = listOf("jarvis", "জারভিস", "जार्विस")
    ),
    ANGEL(
        key = "angel",
        displayName = "Angel",
        voiceName = "Aoede",
        colorArgb = 0xFFFFC85A,
        assetFile = "persona/angel.webp",
        thumbFile = "persona/angel.webp",
        greeting = "Ashik Bhaiya, main Angel hoon, kya kaam karna hai batao",
        identityText = "Main Angel hoon. Mujhe Ashik Bhaiya ne banaya hai. Woh ek coding " +
            "developer hain. Ashik Bhaiya app aur website banate hain. Kya tum app ya " +
            "website banwana chahte ho? Toh main Ashik Bhaiya ka contact number de sakti hoon.",
        offText = "Theek hai Ashik Bhaiya, main off ho rahi hoon",
        personality = "soft, caring and gentle: warm, patient, reassuring, " +
            "like a kind friend who looks after Ashik Bhaiya",
        clipDirection = "Say in a soft, caring, gentle, warm tone: ",
        nameVariants = listOf("angel", "অ্যাঞ্জেল", "एंजेल")
    ),
    ANISHA(
        key = "anisha",
        displayName = "Anisha",
        voiceName = "Leda",
        colorArgb = 0xFF00FF5F,
        assetFile = "persona/anisha_open.webp",
        mouthClosedFile = "persona/anisha_closed.webp",
        thumbFile = "persona/anisha_open.webp",
        greeting = "Ashik Bhaiya, main Anisha hoon, kya kaam karna hai batao",
        identityText = "Main Anisha hoon. Mujhe Ashik Bhaiya ne banaya hai. Woh ek coding " +
            "developer hain. Ashik Bhaiya app aur website banate hain. Kya tum app ya " +
            "website banwana chahte ho? Toh main Ashik Bhaiya ka contact number de sakti hoon.",
        offText = "Theek hai Ashik Bhaiya, main off ho rahi hoon",
        personality = "bright, sweet and energetic: cheerful, lively, " +
            "a little playful and caring, quick and smiling",
        clipDirection = "Say in a bright, sweet, energetic, cheerful tone: ",
        nameVariants = listOf("anisha", "আনিসা", "अनीशा")
    ),
    MAYA(
        key = "maya",
        displayName = "Maya",
        voiceName = "Kore",
        colorArgb = 0xFFFF46B9,
        assetFile = "persona/maya_open.webp",
        mouthClosedFile = "persona/maya_closed.webp",
        thumbFile = "persona/maya_open.webp",
        greeting = "Ashik Bhaiya, main Maya hoon, kya kaam karna hai batao",
        identityText = "Main Maya hoon. Mujhe Ashik Bhaiya ne banaya hai. Woh ek coding " +
            "developer hain. Ashik Bhaiya app aur website banate hain. Kya tum app ya " +
            "website banwana chahte ho? Toh main Ashik Bhaiya ka contact number de sakti hoon.",
        offText = "Theek hai Ashik Bhaiya, main off ho rahi hoon",
        personality = "warm and sweet: affectionate, friendly, a little playful, " +
            "makes Ashik Bhaiya feel looked after",
        clipDirection = "Say in a warm, sweet, friendly, affectionate tone: ",
        nameVariants = listOf("maya", "মায়া", "माया")
    ),
    KUTTUS(
        key = "kuttus",
        displayName = "Kuttus",
        voiceName = "Puck",
        colorArgb = 0xFFFF8C00,
        assetFile = "persona/kuttus.webp",
        thumbFile = "persona/kuttus.webp",
        greeting = "Ashik Bhaiya, main Kuttus hoon, kya kaam karna hai batao",
        identityText = "Main Kuttus hoon. Mujhe Ashik Bhaiya ne banaya hai. Woh ek coding " +
            "developer hain. Ashik Bhaiya app aur website banate hain. Kya tum app ya " +
            "website banwana chahte ho? Toh main Ashik Bhaiya ka contact number de sakta hoon.",
        offText = "Theek hai Ashik Bhaiya, main off ho raha hoon",
        personality = "playful and cute like a little paw buddy: mischievous, funny, " +
            "bouncy energy, light teasing, never delays a command",
        clipDirection = "Say in a playful, cute, mischievous, bouncy tone: ",
        nameVariants = listOf("kuttus", "কুট্টুস", "कुट्टुस")
    );

    companion object {
        val ALL: List<Persona> = values().toList()

        fun fromKey(key: String?): Persona =
            ALL.firstOrNull { it.key == key?.trim()?.lowercase() } ?: JARVIS

        fun fromName(name: String?): Persona? {
            val n = name?.trim()?.lowercase().orEmpty()
            if (n.isEmpty()) return null
            return ALL.firstOrNull { p ->
                p.key == n || p.displayName.lowercase() == n ||
                    p.nameVariants.any { it == n }
            }
        }

        fun fromVoice(voiceName: String?): Persona? =
            ALL.firstOrNull { it.voiceName.equals(voiceName?.trim(), ignoreCase = true) }
    }
}

/**
 * Detects a spoken request to bring another assistant, in Hindi-roman,
 * Bengali-roman, Bengali script or English: "Maya ko bulao", "Angel ko
 * bhejo", "মায়াকে ডাকো", "kuttus ke dako", "hey maya", or the bare name
 * alone. A switch VERB is required (or the exact bare/hey name), so a
 * message command to a person who happens to be named Maya/Angel
 * ("Maya ke message dao") never switches persona.
 */
object PersonaSwitch {

    private val SWITCH_VERBS = listOf(
        // Hindi roman
        "ko bulao", "ko bhejo", "ko bula", "ko bhej", "bulao", "bhejo",
        "ko lao", "ko le aao", "aao", "aa jao",
        // Bengali roman
        "ke dako", "ke dak dao", "ke pathao", "dako", "dak dao", "pathao",
        "aso", "esho", "chole aso",
        // Bengali script
        "কে ডাকো", "কে ডাক দাও", "কে পাঠাও", "ডাকো", "ডাক দাও", "পাঠাও",
        "আসো", "এসো", "চলে আসো",
        // Devanagari
        "को बुलाओ", "को भेजो", "बुलाओ", "भेजो", "आओ",
        // English
        "come here", "come", "switch to"
    )

    /**
     * Persona asked for in [rawText], or null. Only short utterances
     * (<= 6 tokens) count: a long command that merely contains a name
     * is left to the model/tools, never hijacked into a switch.
     */
    fun detect(rawText: String?): Persona? {
        val text = rawText?.trim()?.lowercase()
            ?.replace(Regex("""[^\p{L}\p{M}\p{N} ]+"""), " ")
            ?.replace(Regex("""\s+"""), " ")?.trim().orEmpty()
        if (text.isEmpty()) return null
        val tokens = text.split(" ").filter { it.isNotEmpty() }
        if (tokens.size > 6) return null
        for (persona in Persona.ALL) {
            for (variant in persona.nameVariants) {
                // Exact bare name, or "hey <name>" alone.
                if (text == variant || text == "hey $variant" ||
                    text == "hello $variant"
                ) {
                    return persona
                }
                // "<name> <switch verb...>" / "switch to <name>".
                if (text.startsWith("$variant ") &&
                    SWITCH_VERBS.any { verb ->
                        text == "$variant $verb" ||
                            text.startsWith("$variant $verb ")
                    }
                ) {
                    return persona
                }
                if (text == "switch to $variant") return persona
                // Roman glued form: "mayake dako" (name+ke as one token).
                if (text.startsWith("${variant}ke ") &&
                    SWITCH_VERBS.any { verb ->
                        text == "${variant}ke $verb" ||
                            text.startsWith("${variant}ke $verb ")
                    }
                ) {
                    return persona
                }
                // Bengali glued form: "মায়াকে ডাকো" (name+কে as one token).
                if (text.startsWith("${variant}কে ") &&
                    SWITCH_VERBS.any { verb ->
                        text == "${variant}কে $verb" ||
                            text.startsWith("${variant}কে $verb ")
                    }
                ) {
                    return persona
                }
            }
        }
        return null
    }
}
