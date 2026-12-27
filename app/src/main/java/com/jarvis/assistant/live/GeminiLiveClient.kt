package com.jarvis.assistant.live

import android.util.Base64
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.data.JarvisConstants
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit

/**
 * Low-latency OkHttp WebSocket client for the Gemini Live BidiGenerateContent API.
 *
 * Auth: the API key goes in the `x-goog-api-key` header only, never in
 * the URL (URLs leak into logs, proxies and crash reports). There is
 * deliberately no query-key fallback: if header auth is rejected the
 * failure is reported as-is rather than putting the key in a URL.
 *
 * Every callback is identity-guarded: events from a replaced/closed socket
 * (reconnect races) are ignored. All server JSON/Base64 parsing is guarded -
 * a malformed frame is dropped, never crashes the session. Audio sends are
 * backpressured: when OkHttp's queue is backed up, stale audio is dropped
 * instead of growing latency.
 */
class GeminiLiveClient(
    private val okHttpClient: OkHttpClient = defaultClient()
) {

    data class FunctionCallItem(val id: String, val name: String, val args: JsonObject)

    interface Listener {
        fun onSetupComplete()
        fun onAudioChunk(pcmBytes: ByteArray)
        fun onInterrupted()
        fun onTurnComplete()
        fun onInputTranscription(text: String)
        fun onOutputTranscription(text: String)
        fun onToolCalls(calls: List<FunctionCallItem>)
        fun onGoAway()
        fun onClosed(code: Int, reason: String)
        fun onFailure(errorSummary: String, isTransient: Boolean)
    }

    private val gson = Gson()
    @Volatile private var webSocket: WebSocket? = null
    // Generation token for identity guarding (assigned before the socket
    // exists, so an early onOpen can never be mistaken for a stale socket).
    private val socketGen = java.util.concurrent.atomic.AtomicInteger(0)

    fun connect(
        apiKey: String,
        voiceName: String,
        systemInstruction: String,
        includeTools: Boolean,
        listener: Listener
    ) {
        val request = Request.Builder()
            .url(JarvisConstants.GEMINI_WS_ENDPOINT)
            .header("x-goog-api-key", apiKey)
            .build()

        // Build the setup frame BEFORE connecting so onOpen sends it in
        // the same instant the socket opens - no JSON building sits
        // between the handshake and the greeting.
        val setupJson = gson.toJson(
            buildSetupPayload(voiceName, systemInstruction, includeTools)
        )
        val gen = socketGen.incrementAndGet()
        val ws = okHttpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                if (gen != socketGen.get()) return
                ws.send(setupJson)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                if (gen != socketGen.get()) return
                handleJsonMessage(text, listener)
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                if (gen != socketGen.get()) return
                // Gemini Live sends UTF-8 JSON inside binary WebSocket frames.
                handleJsonMessage(runCatching { bytes.utf8() }.getOrNull() ?: return, listener)
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                if (gen != socketGen.get()) return
                runCatching { ws.close(code, reason) }
                listener.onClosed(code, reason)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (gen != socketGen.get()) return
                listener.onClosed(code, reason)
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (gen != socketGen.get()) return
                val httpCode = response?.code
                val msg = when {
                    httpCode != null -> "http $httpCode"
                    !t.message.isNullOrBlank() -> t.message!!.take(32).lowercase()
                    else -> "socket failed"
                }
                val isTransient = httpCode == null || httpCode >= 500 || httpCode == 429
                listener.onFailure(msg, isTransient)
            }
        })
        webSocket = ws
    }

    /** Returns false when dropped (no socket / backpressure / send failed). */
    fun sendAudioChunk(pcmBytes: ByteArray): Boolean {
        val ws = webSocket ?: return false
        // Drop stale audio rather than queueing seconds of latency.
        if (runCatching { ws.queueSize() }.getOrDefault(0L) > MAX_QUEUED_BYTES) return false
        val b64 = Base64.encodeToString(pcmBytes, Base64.NO_WRAP)
        val root = JsonObject().apply {
            add("realtimeInput", JsonObject().apply {
                add("audio", JsonObject().apply {
                    addProperty("mimeType", "audio/pcm;rate=16000")
                    addProperty("data", b64)
                })
            })
        }
        return runCatching { ws.send(gson.toJson(root)) }.getOrDefault(false)
    }

    fun sendClientUserText(text: String): Boolean {
        val ws = webSocket ?: return false
        val turn = JsonObject().apply {
            addProperty("role", "user")
            add("parts", JsonArray().apply {
                add(JsonObject().apply { addProperty("text", text) })
            })
        }
        val root = JsonObject().apply {
            add("clientContent", JsonObject().apply {
                add("turns", JsonArray().apply { add(turn) })
                addProperty("turnComplete", true)
            })
        }
        return runCatching { ws.send(gson.toJson(root)) }.getOrDefault(false)
    }

    fun sendToolResponses(responses: List<Pair<FunctionCallItem, JsonObject>>): Boolean {
        val ws = webSocket ?: return false
        val list = JsonArray()
        for ((call, resultObj) in responses) {
            list.add(JsonObject().apply {
                if (call.id.isNotEmpty()) addProperty("id", call.id)
                addProperty("name", call.name)
                add("response", JsonObject().apply { add("result", resultObj) })
            })
        }
        val root = JsonObject().apply {
            add("toolResponse", JsonObject().apply {
                add("functionResponses", list)
            })
        }
        return runCatching { ws.send(gson.toJson(root)) }.getOrDefault(false)
    }

    fun close(code: Int = 1000, reason: String = "done") {
        // Invalidate first: any late callback from this socket is rejected.
        socketGen.incrementAndGet()
        val ws = webSocket
        webSocket = null
        runCatching { ws?.close(code, reason) }
    }

    private fun handleJsonMessage(raw: String, listener: Listener) {
        val root = runCatching {
            JsonParser.parseString(raw).takeIf { it.isJsonObject }?.asJsonObject
        }.getOrNull() ?: return

        runCatching {
            if (root.has("setupComplete")) {
                listener.onSetupComplete()
            }
            if (root.has("goAway")) {
                listener.onGoAway()
            }
            root.obj("toolCall")?.let { toolCall ->
                val calls = parseToolCalls(toolCall)
                if (calls.isNotEmpty()) listener.onToolCalls(calls)
            }
            root.obj("serverContent")?.let { sc ->
                if (sc.bool("interrupted")) listener.onInterrupted()
                sc.obj("inputTranscription")?.str("text")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { listener.onInputTranscription(it) }
                sc.obj("outputTranscription")?.str("text")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { listener.onOutputTranscription(it) }
                sc.obj("modelTurn")?.arr("parts")?.forEach { el ->
                    val inline = (el as? JsonElement)
                        ?.takeIf { it.isJsonObject }?.asJsonObject?.obj("inlineData")
                        ?: return@forEach
                    val mime = inline.str("mimeType").orEmpty()
                    val data = inline.str("data").orEmpty()
                    if (mime.startsWith("audio/pcm") && data.isNotEmpty() &&
                        data.length <= MAX_AUDIO_B64_CHARS
                    ) {
                        val decoded = runCatching {
                            Base64.decode(data, Base64.DEFAULT)
                        }.getOrNull()
                        if (decoded != null && decoded.isNotEmpty()) {
                            listener.onAudioChunk(decoded)
                        }
                    }
                }
                if (sc.bool("turnComplete")) listener.onTurnComplete()
            }
        }
    }

    private fun parseToolCalls(toolCall: JsonObject): List<FunctionCallItem> {
        val arr = toolCall.arr("functionCalls") ?: return emptyList()
        val result = ArrayList<FunctionCallItem>(arr.size())
        for (el in arr) {
            val obj = el?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val name = obj.str("name").orEmpty()
            if (name.isEmpty()) continue
            result.add(
                FunctionCallItem(
                    id = obj.str("id").orEmpty(),
                    name = name,
                    args = obj.obj("args") ?: JsonObject()
                )
            )
        }
        return result
    }

    private fun JsonObject.obj(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.arr(key: String): JsonArray? =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray

    private fun JsonObject.str(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.let {
            runCatching { it.asString }.getOrNull()
        }

    private fun JsonObject.bool(key: String): Boolean =
        get(key)?.takeIf { it.isJsonPrimitive }?.let {
            runCatching { it.asBoolean }.getOrDefault(false)
        } ?: false

    private fun buildSetupPayload(
        voiceName: String,
        systemInstructionText: String,
        includeTools: Boolean
    ): JsonObject {
        // Persona voices only (Jarvis=Fenrir, Angel=Aoede, Anisha=Leda,
        // Maya=Kore, Kuttus=Puck - all Gemini prebuilt voices). Any
        // other name falls back to Fenrir; no random voice ever.
        val safeVoice = JarvisConstants.ALL_VOICES.firstOrNull {
            it.equals(voiceName.trim(), ignoreCase = true)
        } ?: JarvisConstants.DEFAULT_VOICE
        val prebuilt = JsonObject().apply {
            addProperty("voiceName", safeVoice)
        }
        val voiceConfig = JsonObject().apply { add("prebuiltVoiceConfig", prebuilt) }
        val speechConfig = JsonObject().apply { add("voiceConfig", voiceConfig) }
        val modalities = JsonArray().apply { add("AUDIO") }
        val generationConfig = JsonObject().apply {
            add("responseModalities", modalities)
            add("speechConfig", speechConfig)
        }

        val setup = JsonObject().apply {
            addProperty("model", JarvisConstants.GEMINI_MODEL)
            add("generationConfig", generationConfig)
            if (systemInstructionText.isNotBlank()) {
                val sysParts = JsonArray().apply {
                    add(JsonObject().apply { addProperty("text", systemInstructionText) })
                }
                add("systemInstruction", JsonObject().apply { add("parts", sysParts) })
            }
            // 750 ms silence ends the turn: fast response, still long
            // enough not to cut a long command at a natural pause.
            // High start sensitivity hears a quiet onset; low end
            // sensitivity keeps quiet word-tails/pauses inside the turn
            // instead of ending it early. Prefix padding keeps the
            // first (possibly quiet) syllable.
            val vad = JsonObject().apply {
                addProperty("disabled", false)
                addProperty("startOfSpeechSensitivity", "START_SENSITIVITY_HIGH")
                addProperty("endOfSpeechSensitivity", "END_SENSITIVITY_LOW")
                addProperty("prefixPaddingMs", 350)
                addProperty("silenceDurationMs", 750)
            }
            add("realtimeInputConfig", JsonObject().apply {
                add("automaticActivityDetection", vad)
            })
            add("inputAudioTranscription", JsonObject())
            // Live subtitles of exactly what the assistant says.
            add("outputAudioTranscription", JsonObject())
            if (includeTools) {
                val toolEntry = JsonObject().apply {
                    add("functionDeclarations", ToolDeclarations.buildFunctionDeclarations())
                }
                add("tools", JsonArray().apply { add(toolEntry) })
            }
        }

        return JsonObject().apply { add("setup", setup) }
    }

    companion object {
        private const val MAX_QUEUED_BYTES = 256L * 1024
        private const val MAX_AUDIO_B64_CHARS = 2_000_000

        // ONE shared client: its connection pool keeps TCP/TLS warm
        // between sessions, so the next wake connects faster. A fresh
        // client per session threw that warmth away.
        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .pingInterval(20, TimeUnit.SECONDS)
                .build()
        }

        fun defaultClient(): OkHttpClient = sharedClient

        /**
         * Warm DNS + TCP/TLS to the Gemini host in the background (no API
         * key is sent). Called at startup and right after a session ends,
         * so a wake seconds later reuses the pooled connection.
         */
        fun warmConnection() {
            runCatching {
                val request = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/")
                    .head()
                    .build()
                sharedClient.newCall(request).enqueue(object : okhttp3.Callback {
                    override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {}
                    override fun onResponse(call: okhttp3.Call, response: Response) {
                        runCatching { response.close() }
                    }
                })
            }
        }

        suspend fun testConnection(apiKey: String): Boolean {
            val trimmed = apiKey.trim()
            if (trimmed.isEmpty()) return false
            val result = CompletableDeferred<Boolean>()
            val client = GeminiLiveClient()
            client.connect(
                apiKey = trimmed,
                voiceName = JarvisConstants.DEFAULT_VOICE,
                systemInstruction = "",
                includeTools = false,
                listener = object : Listener {
                    override fun onSetupComplete() { result.complete(true) }
                    override fun onAudioChunk(pcmBytes: ByteArray) {}
                    override fun onInterrupted() {}
                    override fun onTurnComplete() {}
                    override fun onInputTranscription(text: String) {}
                    override fun onOutputTranscription(text: String) {}
                    override fun onToolCalls(calls: List<FunctionCallItem>) {}
                    override fun onGoAway() {}
                    override fun onClosed(code: Int, reason: String) {
                        result.complete(false)
                    }
                    override fun onFailure(errorSummary: String, isTransient: Boolean) {
                        result.complete(false)
                    }
                }
            )
            val ok = withTimeoutOrNull(9_000L) { result.await() } ?: false
            client.close()
            return ok
        }
    }
}
