package com.jarvis.assistant.wake

import com.jarvis.assistant.data.Persona

/**
 * Wake decision. Root cause of the false wake on Bengali speech
 * ("আমার কথা মন দিয়ে শোনো"): Vosk constrained-grammar decoding forces any
 * speech into the closest grammar phrase. Bengali syllables were
 * force-mapped to "jarvis" mid-sentence.
 *
 * Five assistants wake by name: "hey jarvis"/"jarvis", "hey angel"/
 * "angel", "hey maya"/"maya", "hey anisha"/"anisha", "hey kuttus"/
 * "kuttus". The small English Vosk model may not contain "anisha" or
 * "kuttus" (and possibly not "maya"), so phonetic in-vocabulary
 * aliases are in the grammar too: "a nisha" for Anisha, "cut us" for
 * Kuttus, "my a" for Maya. An out-of-vocabulary grammar word simply
 * never matches (the phrase degrades to "hey", which the matcher
 * rejects), so aliases are the reliable path for those names; bare
 * alias forms need higher confidence because they are common words.
 *
 * Rules (unchanged guards, now per persona):
 *  - The wake phrase must be at the START of the final result. A wake word
 *    buried after other words (TV / conversation) never wakes.
 *  - Wake + command in one breath is accepted: extra words after the wake
 *    phrase are returned as the trailing command instead of rejecting.
 *    "[unk]" tokens (grammar could not name the command words) count as
 *    trailing speech but carry no text.
 *  - Per-word confidence must clear the threshold for the wake words only:
 *    "hey <name>" 0.58, bare "jarvis" 0.72, bare angel/maya/anisha/kuttus
 *    0.80 (common words/names), bare aliases 0.85-0.88, strict "hey"
 *    forms 0.78. Lowered so quiet speech wakes; the start-only rule,
 *    Bengali rejection and strict/TV mode below are the false-wake
 *    guards that stay. No confidence = no wake.
 *  - Bengali script / known Bengali phrases never wake.
 *  - Partials: only "hey <name>" at the start (trailing command words
 *    allowed after it), sustained across several consecutive partials
 *    (checked by the engine), may wake - this lets continuous speech
 *    wake without waiting for a long pause, while plain bare-name
 *    partials (the Bengali false-wake shape) never do. If the partial
 *    carries per-word confidences they must clear the two-word
 *    threshold; Vosk partials usually carry none, so the engine then
 *    requires a longer exact sustain instead (see WakeWordEngine).
 *  - A partial wake cannot know whether a command follows in the same
 *    breath, so it is flagged [WakeMatch.viaPartial]: the live session
 *    must not greet over a possible command - it listens first and only
 *    asks the user to repeat if nothing was heard.
 *  - Strict mode (long continuous speech before the phrase, e.g. a TV):
 *    bare names are rejected and "hey" forms need higher confidence.
 */
object WakeMatcher {

    /** One wake phrase: tokens, persona, confidence floor, hey-form. */
    private data class Phrase(
        val tokens: List<String>,
        val persona: Persona,
        val minConf: Double,
        val heyForm: Boolean
    ) {
        val text: String get() = tokens.joinToString(" ")
    }

    private const val MIN_CONF_HEY = 0.50
    private const val MIN_CONF_HEY_STRICT = 0.68
    // Video/media playing on the phone: continuous media speech used
    // to force strict mode forever, so calling a name over a video
    // never woke. Hey-forms stay allowed at a mid threshold; bare
    // names stay rejected in strict/media mode (TV false-wake guard).
    private const val MIN_CONF_HEY_MEDIA = 0.60
    private const val MIN_CONF_BARE_JARVIS = 0.64
    private const val MIN_CONF_BARE_NAME = 0.72
    private const val MIN_CONF_BARE_ALIAS = 0.78
    private const val MIN_CONF_BARE_CUT_US = 0.80

    private val PHRASES: List<Phrase> = listOf(
        // Hey forms first within each length so "hey maya ..." is never
        // read as a bare name; the list is matched longest-first below.
        Phrase(listOf("hey", "jarvis"), Persona.JARVIS, MIN_CONF_HEY, true),
        Phrase(listOf("hey", "angel"), Persona.ANGEL, MIN_CONF_HEY, true),
        Phrase(listOf("hey", "maya"), Persona.MAYA, MIN_CONF_HEY, true),
        Phrase(listOf("hey", "my", "a"), Persona.MAYA, MIN_CONF_HEY, true),
        Phrase(listOf("hey", "anisha"), Persona.ANISHA, MIN_CONF_HEY, true),
        Phrase(listOf("hey", "a", "nisha"), Persona.ANISHA, MIN_CONF_HEY, true),
        Phrase(listOf("hey", "kuttus"), Persona.KUTTUS, MIN_CONF_HEY, true),
        Phrase(listOf("hey", "cut", "us"), Persona.KUTTUS, MIN_CONF_HEY, true),
        Phrase(listOf("jarvis"), Persona.JARVIS, MIN_CONF_BARE_JARVIS, false),
        Phrase(listOf("angel"), Persona.ANGEL, MIN_CONF_BARE_NAME, false),
        Phrase(listOf("maya"), Persona.MAYA, MIN_CONF_BARE_NAME, false),
        Phrase(listOf("my", "a"), Persona.MAYA, MIN_CONF_BARE_ALIAS, false),
        Phrase(listOf("anisha"), Persona.ANISHA, MIN_CONF_BARE_NAME, false),
        Phrase(listOf("a", "nisha"), Persona.ANISHA, MIN_CONF_BARE_ALIAS, false),
        Phrase(listOf("kuttus"), Persona.KUTTUS, MIN_CONF_BARE_NAME, false),
        Phrase(listOf("cut", "us"), Persona.KUTTUS, MIN_CONF_BARE_CUT_US, false)
    ).sortedWith(
        compareByDescending<Phrase> { it.tokens.size }
            .thenByDescending { it.heyForm }
    )

    val WAKE_PHRASES = PHRASES.map { it.text }

    private val REJECT_SUBSTRINGS = listOf(
        "শোনো", "শুনো", "কথা", "আমার", "মন দিয়ে", "বলো", "দেখো",
        "shono", "shuno", "kotha", "amar", "bolo", "dekho"
    )

    data class WakeMatch(
        val phrase: String,
        /** Recognised words after the wake phrase, or null if none/[unk] only. */
        val trailingCommand: String?,
        /** True when speech continued after the wake phrase in the same breath.
         *  On a partial wake this only means speech was still active at the
         *  moment of detection - a command may or may not be following. */
        val hasTrailingSpeech: Boolean,
        /** True when woken from a sustained partial, before any pause: a
         *  command spoken right after the wake phrase may already be under
         *  way, so the live session skips the greeting and listens first. */
        val viaPartial: Boolean = false,
        /** Which assistant was called by name. */
        val persona: Persona = Persona.JARVIS
    )

    fun isWake(finalText: String?, wordConfidences: List<Double>): Boolean =
        matchWake(finalText, wordConfidences) != null

    fun matchWake(
        finalText: String?,
        wordConfidences: List<Double>,
        strict: Boolean = false,
        mediaActive: Boolean = false
    ): WakeMatch? {
        val text = normalize(finalText) ?: return null
        val tokens = text.split(" ")
        // Longest phrase first so "hey maya ..." is not read as "maya".
        for (phrase in PHRASES) {
            val phraseTokens = phrase.tokens
            if (tokens.size < phraseTokens.size) continue
            if (tokens.subList(0, phraseTokens.size) != phraseTokens) continue
            if (strict && !phrase.heyForm) return null
            if (wordConfidences.size < phraseTokens.size) return null
            val threshold = when {
                strict && mediaActive -> MIN_CONF_HEY_MEDIA
                strict -> MIN_CONF_HEY_STRICT
                else -> phrase.minConf
            }
            if (!wordConfidences.take(phraseTokens.size).all { it >= threshold }) {
                return null
            }
            val trailing = tokens.drop(phraseTokens.size)
            val trailingWords = trailing.filter { it != "[unk]" }
            return WakeMatch(
                phrase = phrase.text,
                trailingCommand = trailingWords.joinToString(" ").ifBlank { null },
                hasTrailingSpeech = trailing.isNotEmpty(),
                persona = phrase.persona
            )
        }
        return null
    }

    /**
     * Partial-result check for continuous speech. "hey <name>" at the
     * start only - trailing command words after it are allowed (so
     * "hey maya open ..." still counts), never a bare name. Returns
     * the persona called, or null. The engine additionally requires
     * the wake phrase sustained over several consecutive reads. When
     * the partial JSON carries per-word confidences ([wordConfidences]
     * non-empty) the wake words must clear the hey threshold (0.58); a
     * partial with confidences for fewer than the wake words is
     * rejected. Empty confidences (the usual Vosk partial shape) are
     * accepted here only because the engine then demands a longer
     * sustain (5 reads).
     */
    fun partialPersonaCandidate(
        partialText: String?,
        wordConfidences: List<Double> = emptyList()
    ): Persona? {
        val text = normalize(partialText) ?: return null
        val tokens = text.split(" ")
        for (phrase in PHRASES) {
            if (!phrase.heyForm) continue
            if (tokens.size < phrase.tokens.size) continue
            if (tokens.subList(0, phrase.tokens.size) != phrase.tokens) continue
            if (wordConfidences.isEmpty()) return phrase.persona
            return if (wordConfidences.size >= phrase.tokens.size &&
                wordConfidences.take(phrase.tokens.size)
                    .all { it >= MIN_CONF_HEY }
            ) {
                phrase.persona
            } else {
                null
            }
        }
        return null
    }

    /** Back-compat boolean form of [partialPersonaCandidate]. */
    fun isSustainedPartialCandidate(
        partialText: String?,
        wordConfidences: List<Double> = emptyList()
    ): Boolean = partialPersonaCandidate(partialText, wordConfidences) != null

    private fun normalize(raw: String?): String? {
        val text = raw?.trim()?.lowercase()?.replace(Regex("""\s+"""), " ").orEmpty()
        if (text.isEmpty()) return null
        if (REJECT_SUBSTRINGS.any { text.contains(it) }) return null
        if (text.any { it.code in 0x0980..0x09FF }) return null
        return text
    }
}

/**
 * One-shot handoff of a trailing command heard in the same breath as the
 * wake phrase ("hey jarvis open youtube") and of which assistant was
 * called by name. The wake engine fills it; the live session consumes
 * it on start. Expires quickly so a stale command can never fire in a
 * later, unrelated session.
 */
object WakeHandoff {

    data class Handoff(
        val trailingCommand: String?,
        val hasTrailingSpeech: Boolean,
        /** Woken from a partial: a command may already be following. */
        val viaPartial: Boolean,
        /** Assistant called by name, or null for a manual start. */
        val persona: Persona? = null
    )

    @Volatile private var command: String? = null
    @Volatile private var setAtMs: Long = 0L
    @Volatile private var trailingSpeech: Boolean = false
    @Volatile private var partial: Boolean = false
    @Volatile private var persona: Persona? = null

    fun offer(
        trailingCommand: String?,
        hasTrailingSpeech: Boolean,
        viaPartial: Boolean = false,
        persona: Persona? = null
    ) {
        command = trailingCommand?.trim()?.ifBlank { null }
        trailingSpeech = hasTrailingSpeech
        partial = viaPartial
        this.persona = persona
        setAtMs = android.os.SystemClock.elapsedRealtime()
    }

    /** Fresh handoff without consuming it (e.g. to decide chime gating
     *  before the session decides its setup action), or null if stale. */
    fun peek(maxAgeMs: Long = 15_000L): Handoff? {
        val fresh = android.os.SystemClock.elapsedRealtime() - setAtMs <= maxAgeMs
        return if (fresh) Handoff(command, trailingSpeech, partial, persona) else null
    }

    /** Returns the handoff once, then clears. Stale = empty handoff. */
    fun consume(maxAgeMs: Long = 15_000L): Handoff {
        val result = peek(maxAgeMs) ?: Handoff(null, false, false)
        clear()
        return result
    }

    fun clear() {
        command = null
        trailingSpeech = false
        partial = false
        persona = null
    }
}
