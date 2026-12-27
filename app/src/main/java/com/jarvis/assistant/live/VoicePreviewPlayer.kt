package com.jarvis.assistant.live

import android.content.Context
import com.jarvis.assistant.audio.AudioSessionRouter
import com.jarvis.assistant.audio.PcmPlayer
import com.jarvis.assistant.data.JarvisConstants
import com.jarvis.assistant.data.JarvisPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Previews the Fenrir voice (Classic/Deep/Fun style comes from settings)
 * with a short Gemini Live session.
 *
 * A failed preview never changes the saved voice: this class does not
 * write the voice preference at all. Each preview carries a generation
 * token, so callbacks/timeouts from an old preview can never stop or
 * clear the state of a newer one.
 */
class VoicePreviewPlayer(
    private val context: Context,
    private val prefs: JarvisPreferences
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val generation = AtomicInteger(0)
    private var currentClient: GeminiLiveClient? = null
    private var currentPlayer: PcmPlayer? = null
    private var currentRouter: AudioSessionRouter? = null
    private var timeoutJob: Job? = null

    fun playPreview(
        voiceName: String,
        onState: (playingVoice: String?) -> Unit,
        onError: (String) -> Unit
    ) {
        // Fenrir only, whatever was requested; previewing does not save it.
        val voice = JarvisConstants.DEFAULT_VOICE
        val gen = generation.incrementAndGet()
        stopCurrent()

        val apiKey = prefs.getApiKey()
        if (apiKey.isNullOrBlank()) {
            onError("add your api key in settings")
            onState(null)
            return
        }

        onState(voice)
        // Same ducking as the live session: other sound lowers while
        // the Fenrir preview speaks, restores exactly after.
        val router = AudioSessionRouter(
            context,
            onGainChanged = { gain -> currentPlayer?.setOutputGain(gain) }
        ).also { it.acquire() }
        val player = PcmPlayer(
            onLevel = {},
            onPlaybackStateChanged = { playing -> router.setSpeaking(playing) }
        ).also { it.start() }
        val client = GeminiLiveClient()

        currentRouter = router
        currentPlayer = player
        currentClient = client

        timeoutJob = scope.launch {
            delay(12_000L)
            if (gen == generation.get()) {
                stop()
                onState(null)
            }
        }

        // Same Fenrir preview line + style direction as the settings preview.
        val styleDirection = JarvisConstants.fenrirStyleDirection(prefs.getFenrirStyle())
        client.connect(
            apiKey = apiKey,
            voiceName = voice,
            systemInstruction = "You are Jarvis. Speak Hindi only, concisely " +
                "and naturally. $styleDirection",
            includeTools = false,
            listener = object : GeminiLiveClient.Listener {
                private fun isCurrent() = gen == generation.get()

                override fun onSetupComplete() {
                    if (isCurrent()) {
                        client.sendClientUserText(
                            "Say only this, in Hindi: " +
                                JarvisConstants.FENRIR_PREVIEW_LINE_HINDI
                        )
                    }
                }

                override fun onAudioChunk(pcmBytes: ByteArray) {
                    if (isCurrent()) player.enqueue(pcmBytes)
                }

                override fun onInterrupted() {
                    if (isCurrent()) player.interrupt()
                }

                override fun onTurnComplete() {
                    if (!isCurrent()) return
                    scope.launch {
                        player.awaitDrain(6_000L)
                        if (isCurrent()) {
                            stop()
                            onState(null)
                        }
                    }
                }

                override fun onInputTranscription(text: String) {}
                override fun onToolCalls(calls: List<GeminiLiveClient.FunctionCallItem>) {}
                override fun onGoAway() {}

                override fun onClosed(code: Int, reason: String) {
                    if (isCurrent()) {
                        stop()
                        onState(null)
                    }
                }

                override fun onFailure(errorSummary: String, isTransient: Boolean) {
                    if (isCurrent()) {
                        stop()
                        onError(errorSummary)
                        onState(null)
                    }
                }
            }
        )
    }

    fun stop() {
        generation.incrementAndGet()
        stopCurrent()
    }

    private fun stopCurrent() {
        timeoutJob?.cancel()
        timeoutJob = null
        runCatching { currentClient?.close(1000, "preview_done") }
        currentClient = null
        runCatching { currentPlayer?.stop() }
        currentPlayer = null
        runCatching { currentRouter?.release() }
        currentRouter = null
    }
}
