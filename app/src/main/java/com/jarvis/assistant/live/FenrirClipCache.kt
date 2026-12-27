package com.jarvis.assistant.live

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import com.jarvis.assistant.data.JarvisConstants
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.data.Persona
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Cached voice clips on the phone: wake greeting + common local
 * announcements, generated once online with the user's key (same
 * Gemini TTS path as the style preview) and stored as raw 24 kHz
 * mono 16-bit PCM in app-private files. Jarvis clips are Fenrir per
 * Classic/Deep/Fun style (existing cache files kept as-is); Angel/
 * Anisha/Maya/Kuttus clips are generated in their own voices
 * (Aoede/Leda/Kore/Puck). A persona NEVER falls back to another
 * persona's clip: missing clip = text only, never a wrong voice.
 *
 * Why: wake greeting and phone control must be instant and local -
 * no server wait - and Jarvis's voice is ONLY Fenrir. There is no
 * phone-TTS fallback anywhere any more: a missing clip means text on
 * screen + silence for that announcement, never another voice, and
 * generation is triggered for the next online moment.
 *
 * First run / no cache yet, honestly: an online wake falls back to
 * the server Fenrir greeting for that one wake (still Fenrir, just
 * with the connect wait) while the cache generates in the
 * background; an offline wake shows the greeting as text and starts
 * listening at once. From the first successful generation on, every
 * wake greets instantly from the phone, online or offline.
 *
 * Generation is single-flight, greeting first, current style first,
 * then the other styles' greetings (so a style switch still greets
 * instantly). A failed clip backs off instead of hammering the API
 * on every watchdog tick. Dynamic announcements (battery percent,
 * time, date) have no fixed clip: they show as text only.
 */
object FenrirClipCache {

    const val CLIP_GREETING = "greeting"
    const val CLIP_INTERNET = "internet_needed"
    const val CLIP_TORCH_ON = "torch_on"
    const val CLIP_TORCH_OFF = "torch_off"
    const val CLIP_APP_OPENED = "app_opened"
    const val CLIP_APP_FAILED = "app_failed"
    const val CLIP_DONE = "done"
    const val CLIP_FAILED = "failed"
    const val CLIP_BLOCKED_APP = "blocked_app"
    const val CLIP_IDENTITY = "identity"
    const val CLIP_SONG_OFFER = "song_offer"
    const val CLIP_SONG_PLAYING = "song_playing"
    const val CLIP_OFF = "jarvis_off"
    const val CLIP_VOICE_UNKNOWN = "voice_unknown"
    const val CLIP_IMO_ASK = "imo_ask_chat"
    const val CLIP_SLOW_ACK = "slow_internet_ack"
    const val IMO_ASK_TEXT = "IMO khul gaya Ashik Bhaiya, kaunsi chat kholun, naam ya number bolo"
    const val SLOW_ACK_TEXT = "Ek minute Ashik Bhaiya, internet slow hai, saaf aur dheere bol raha hoon"
    const val VOICE_UNKNOWN_TEXT =
        "Bhai, main ye awaaz nahi pehchanta, main aapki koi madad nahi kar sakta"
    const val IDENTITY_TEXT = "Mujhe Ashik Bhaiya ne banaya hai. Woh ek coding developer hain. Ashik Bhaiya app aur website banate hain. Kya tum app ya website banwana chahte ho? Toh main Ashik Bhaiya ka contact number de sakta hoon."
    const val SONG_OFFER_TEXT = "Bhai, mere paas ek gaana hai, sunoge?"
    const val OFF_TEXT = "Theek hai Ashik Bhaiya, main off ho raha hoon"

    /** The exact wake greeting. Nothing else is ever greeted. */
    const val GREETING_TEXT = "Ashik Bhaiya, main Jarvis hoon, kya kaam karna hai batao"

    private data class Clip(val id: String, val text: String)

    // Order = generation priority. Bump CACHE_VERSION if a text ever
    // changes, so a stale clip in the old words is never played.
    // Greeting/identity/off texts are the persona's own; the rest are
    // shared words spoken in the persona's own voice.
    private fun clipsFor(persona: Persona): List<Clip> = listOf(
        Clip(CLIP_GREETING, persona.greeting),
        Clip(CLIP_INTERNET, "Internet chahiye Ashik Bhaiya, internet on karo phir bolo"),
        Clip(CLIP_TORCH_ON, "Torch jal gaya Ashik Bhaiya"),
        Clip(CLIP_TORCH_OFF, "Torch band ho gaya Ashik Bhaiya"),
        Clip(CLIP_APP_OPENED, "Khul gaya Ashik Bhaiya"),
        Clip(CLIP_DONE, "Ho gaya Ashik Bhaiya"),
        Clip(CLIP_APP_FAILED, "Khul nahi paya Ashik Bhaiya"),
        Clip(CLIP_FAILED, "Nahi ho paya Ashik Bhaiya"),
        Clip(CLIP_BLOCKED_APP, "Ashik Bhaiya, ye app main nahi khol sakta"),
        Clip(CLIP_IDENTITY, persona.identityText),
        Clip(CLIP_SONG_OFFER, SONG_OFFER_TEXT),
        Clip(CLIP_SONG_PLAYING, "Gaana chala raha hoon Ashik Bhaiya"),
        Clip(CLIP_OFF, persona.offText),
        Clip(CLIP_VOICE_UNKNOWN, VOICE_UNKNOWN_TEXT),
        Clip(CLIP_IMO_ASK, IMO_ASK_TEXT),
        Clip(CLIP_SLOW_ACK, SLOW_ACK_TEXT)
    )

    private const val CACHE_VERSION = "v3"
    private const val MIN_PCM_BYTES = 2_000
    private const val MAX_PCM_BYTES = 2_500_000
    private const val RETRY_BACKOFF_MS = 5 * 60_000L

    private val generating = AtomicBoolean(false)
    private val lastFailureMs = ConcurrentHashMap<String, Long>()

    private val memoryGreetings = ConcurrentHashMap<String, ByteArray>()
    @Volatile private var memoryGreeting: ByteArray? = null
    @Volatile private var memoryGreetingStyle: String? = null
    @Volatile private var memoryGreetingPersona: Persona? = null

    private fun cacheDir(context: Context): File =
        File(context.applicationContext.filesDir, "fenrir-cache/$CACHE_VERSION")

    private fun clipFile(
        context: Context,
        style: String,
        clipId: String,
        persona: Persona = Persona.JARVIS
    ): File = if (persona == Persona.JARVIS) {
        // Existing v29 cache filenames, kept so Jarvis clips survive.
        File(cacheDir(context), "${style.lowercase()}_$clipId.pcm")
    } else {
        File(cacheDir(context), "${persona.key}_$clipId.pcm")
    }

    /** Cheap existence check (stat only, no read) for ensure ticks. */
    private fun clipFileValid(file: File): Boolean = runCatching {
        file.isFile && file.length() in MIN_PCM_BYTES.toLong()..MAX_PCM_BYTES.toLong() &&
            file.length() % 2L == 0L
    }.getOrDefault(false)

    private fun readClip(file: File): ByteArray? = runCatching {
        if (!clipFileValid(file)) return null
        val bytes = file.readBytes()
        if (bytes.size in MIN_PCM_BYTES..MAX_PCM_BYTES && bytes.size % 2 == 0) {
            bytes
        } else {
            null
        }
    }.getOrNull()

    /** Cached clip PCM for [style], or null. Disk read; call off the
     *  main thread (wake/session threads are fine, clips are ~100 KB). */
    fun getClipPcm(
        context: Context,
        clipId: String,
        style: String,
        persona: Persona = Persona.JARVIS
    ): ByteArray? {
        val safeStyle = if (style in JarvisConstants.FENRIR_STYLES) style else "Fun"
        readClip(clipFile(context, safeStyle, clipId, persona))?.let { return it }
        if (persona == Persona.JARVIS) {
            // Fenrir in another style beats silence / another voice while
            // the selected style's clip is still generating.
            for (other in JarvisConstants.FENRIR_STYLES) {
                if (other == safeStyle) continue
                readClip(clipFile(context, other, clipId, persona))?.let { return it }
            }
        }
        // Another persona's clip is NEVER substituted: wrong voice is
        // worse than text-only. Bundled pre-generated clips shipped in
        // the APK (assets/fenrir/... for Jarvis, assets/persona/... for
        // the others) work offline from the very first wake.
        val assetNames = if (persona == Persona.JARVIS) {
            listOf("fenrir/${safeStyle.lowercase()}_$clipId.pcm", "fenrir/$clipId.pcm")
        } else {
            listOf("persona/${persona.key}_$clipId.pcm")
        }
        for (name in assetNames) {
            val bytes = runCatching {
                context.applicationContext.assets.open(name).use { it.readBytes() }
            }.getOrNull()
            if (bytes != null && bytes.size in MIN_PCM_BYTES..MAX_PCM_BYTES &&
                bytes.size % 2 == 0
            ) return bytes
        }
        return null
    }

    /** Instant greeting PCM: memory first, then disk. Null only when
     *  no greeting has ever been generated on this phone. */
    fun getGreetingPcm(
        context: Context,
        style: String,
        persona: Persona = Persona.JARVIS
    ): ByteArray? {
        val safeStyle = if (style in JarvisConstants.FENRIR_STYLES) style else "Fun"
        memoryGreetings["${persona.key}_$safeStyle"]?.let { return it }
        memoryGreeting?.let {
            if (memoryGreetingStyle == safeStyle &&
                memoryGreetingPersona == persona
            ) return it
        }
        val pcm = getClipPcm(context, CLIP_GREETING, safeStyle, persona) ?: return null
        memoryGreetings["${persona.key}_$safeStyle"] = pcm
        memoryGreeting = pcm
        memoryGreetingStyle = safeStyle
        memoryGreetingPersona = persona
        return pcm
    }

    fun hasGreeting(
        context: Context,
        style: String,
        persona: Persona = Persona.JARVIS
    ): Boolean = getGreetingPcm(context, style, persona) != null

    /**
     * Map a direct-router announcement to a cached clip, or null for
     * dynamic text (battery/time/date/percent values are shown as
     * text; the generic done/opened clips cover the rest).
     */
    fun clipForAnnouncement(
        announcementHindi: String,
        persona: Persona = Persona.JARVIS
    ): String? {
        val text = announcementHindi.trim()
        return when {
            text == "Torch jal gaya Ashik Bhaiya" -> CLIP_TORCH_ON
            text == "Torch band ho gaya Ashik Bhaiya" -> CLIP_TORCH_OFF
            text == "Ashik Bhaiya, ye app main nahi khol sakta" -> CLIP_BLOCKED_APP
            text.endsWith("khul gaya Ashik Bhaiya") -> CLIP_APP_OPENED
            text.endsWith("khul nahi paya Ashik Bhaiya") -> CLIP_APP_FAILED
            text.endsWith("percent ho gaya Ashik Bhaiya") -> CLIP_DONE
            text.contains("badal nahi paya") -> CLIP_FAILED
            text.contains("torch") && text.contains("nahi paya") -> CLIP_FAILED
            Persona.ALL.any { text == it.identityText } -> CLIP_IDENTITY
            text == IMO_ASK_TEXT -> CLIP_IMO_ASK
            text == SLOW_ACK_TEXT -> CLIP_SLOW_ACK
            text == SONG_OFFER_TEXT -> CLIP_SONG_OFFER
            text == "Gaana chala raha hoon Ashik Bhaiya" -> CLIP_SONG_PLAYING
            Persona.ALL.any { text == it.offText } -> CLIP_OFF
            else -> null
        }
    }

    /**
     * Generate whatever is missing, in the background, if online with
     * an API key. Safe to call on every wake/watchdog/session start:
     * single-flight, already-cached clips are skipped, failures back
     * off. Also preloads the greeting into memory for instant wake.
     */
    fun ensureAsync(context: Context, prefs: JarvisPreferences) {
        val app = context.applicationContext
        val style = prefs.getFenrirStyle()
        val persona = prefs.getPersona()
        val apiKey = prefs.getApiKey()
        val canGenerate = !apiKey.isNullOrBlank() && hasInternet(app)
        val greetingInMemory = memoryGreeting != null &&
            memoryGreetingStyle == style && memoryGreetingPersona == persona
        // Fast path for watchdog ticks: everything cached + greeting
        // in memory = nothing to do, no thread, no disk reads.
        if (greetingInMemory &&
            (!canGenerate || !hasMissingClip(app, style, persona))
        ) {
            return
        }
        if (!generating.compareAndSet(false, true)) return
        Thread({
            try {
                // Preload even when generation cannot run (offline
                // wake must still greet instantly from memory/disk).
                runCatching { getGreetingPcm(app, style, persona) }
                // Preload every assistant's greeting too: calling a
                // different name must greet instantly, no disk read.
                for (other in Persona.ALL) {
                    if (other != persona) {
                        runCatching { getGreetingPcm(app, style, other) }
                    }
                }
                if (canGenerate && apiKey != null) {
                    generateMissing(app, apiKey, style, persona)
                }
            } catch (_: Throwable) {
                // Best-effort cache; the next ensure retries after backoff.
            } finally {
                generating.set(false)
            }
        }, "JarvisFenrirClipCache").start()
    }

    private fun hasMissingClip(
        context: Context,
        style: String,
        persona: Persona
    ): Boolean {
        if (clipsFor(persona).any {
                !clipFileValid(clipFile(context, style, it.id, persona))
            }
        ) {
            return true
        }
        if (persona == Persona.JARVIS &&
            JarvisConstants.FENRIR_STYLES.any { other ->
                other != style &&
                    !clipFileValid(clipFile(context, other, CLIP_GREETING, persona))
            }
        ) {
            return true
        }
        // Other assistants' greetings, so waking one by name offline
        // greets in its own voice after the first online generation.
        return Persona.ALL.any { other ->
            other != persona &&
                !clipFileValid(clipFile(context, style, CLIP_GREETING, other))
        }
    }

    private fun generateMissing(
        context: Context,
        apiKey: String,
        style: String,
        persona: Persona
    ) {
        // Current assistant: every clip, greeting first, in its voice.
        // One failure must not starve the rest of the batch.
        for (clip in clipsFor(persona)) {
            generateOne(context, apiKey, style, persona, clip)
        }
        if (persona == Persona.JARVIS) {
            // Other Fenrir styles: greeting only, so switching style
            // still greets instantly.
            for (other in JarvisConstants.FENRIR_STYLES) {
                if (other == style) continue
                val greeting = clipsFor(persona).first { it.id == CLIP_GREETING }
                if (!generateOne(context, apiKey, other, persona, greeting)) return
            }
        }
        // Other assistants: greeting, so waking one by name speaks
        // in her own voice offline too.
        for (other in Persona.ALL) {
            if (other == persona) continue
            for (clip in clipsFor(other).filter {
                it.id == CLIP_GREETING
            }) {
                generateOne(context, apiKey, style, other, clip)
            }
        }
    }

    /** True = clip present (already or just generated); false = stop
     *  the batch (failure/backoff - do not hammer the API). */
    private fun generateOne(
        context: Context,
        apiKey: String,
        style: String,
        persona: Persona,
        clip: Clip
    ): Boolean {
        val file = clipFile(context, style, clip.id, persona)
        if (clipFileValid(file)) {
            if (clip.id == CLIP_GREETING && memoryGreeting == null) {
                getGreetingPcm(context, style, persona)
            }
            return true
        }
        val key = "${persona.key}/$style/${clip.id}"
        val lastFail = lastFailureMs[key] ?: 0L
        if (SystemClock.elapsedRealtime() - lastFail < RETRY_BACKOFF_MS) {
            return false
        }
        val direction = if (persona == Persona.JARVIS) {
            JarvisConstants.fenrirStyleDirection(style)
        } else {
            persona.clipDirection
        }
        val phrase = direction + clip.text
        val pcm = runCatching {
            FenrirPreview.generatePcm(apiKey, phrase, persona.voiceName)
        }.getOrNull()
        if (pcm == null || pcm.size !in MIN_PCM_BYTES..MAX_PCM_BYTES ||
            pcm.size % 2 != 0
        ) {
            lastFailureMs[key] = SystemClock.elapsedRealtime()
            return false
        }
        val written = runCatching {
            val dir = cacheDir(context)
            dir.mkdirs()
            // Atomic publish: a half-written clip is never played.
            val tmp = File(dir, file.name + ".tmp")
            tmp.writeBytes(pcm)
            if (tmp.renameTo(file)) {
                true
            } else {
                tmp.delete()
                false
            }
        }.getOrDefault(false)
        if (!written) {
            lastFailureMs[key] = SystemClock.elapsedRealtime()
            return false
        }
        lastFailureMs.remove(key)
        if (clip.id == CLIP_GREETING) {
            memoryGreeting = pcm
            memoryGreetingStyle = style
            memoryGreetingPersona = persona
        }
        return true
    }

    private fun hasInternet(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}
