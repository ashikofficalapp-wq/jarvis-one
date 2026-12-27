package com.jarvis.assistant.live

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * Builds Gemini Live functionDeclarations for all screen and direct phone-control tools.
 */
object ToolDeclarations {

    fun buildFunctionDeclarations(): JsonArray {
        return JsonArray().apply {
            add(decl("inspect_screen", "Inspect labeled interactive elements on the current screen."))

            add(
                decl(
                    "tap",
                    "Tap or long-press an element from the latest inspect_screen list.",
                    props = mapOf(
                        "number" to prop("integer", "1-based element number from inspect_screen"),
                        "label" to prop("string", "Exact element label from inspect_screen"),
                        "mode" to prop("string", "tap or long_press", listOf("tap", "long_press")),
                        "user_confirmed" to prop("boolean", "True only after user confirms a risky action")
                    ),
                    required = listOf("number", "label")
                )
            )

            add(
                decl(
                    "type_text",
                    "Type text into an editable field from the latest inspect_screen list. If the text is a message to a person, it MUST be in Bengali script: convert the user's dictated Banglish/Roman/Hindi/English message to Bengali script yourself before calling, preserving meaning, names and numbers; never type a message in Roman letters. Search text, app names and URLs are typed as-is.",
                    props = mapOf(
                        "number" to prop("integer", "1-based element number"),
                        "label" to prop("string", "Exact element label"),
                        "text" to prop("string", "Text to type; a message to a person always in Bengali script, never Roman"),
                        "submit" to prop("boolean", "Whether to submit/enter after typing"),
                        "clear_first" to prop("boolean", "Whether to clear existing text first")
                    ),
                    required = listOf("number", "label", "text")
                )
            )

            add(
                decl(
                    "scroll",
                    "Scroll the current screen.",
                    props = mapOf(
                        "direction" to prop("string", "Scroll direction", listOf("down", "up", "left", "right")),
                        "amount" to prop("string", "step or page", listOf("step", "page"))
                    ),
                    required = listOf("direction")
                )
            )

            add(
                decl(
                    "press_key",
                    "Press a global navigation or IME key.",
                    props = mapOf(
                        "key" to prop("string", "Key name", listOf("back", "home", "recents", "notifications", "enter"))
                    ),
                    required = listOf("key")
                )
            )

            add(
                decl(
                    "wait",
                    "Wait briefly for a loading screen to settle and inspect it again.",
                    props = mapOf(
                        "ms" to prop("integer", "Milliseconds to wait (200..2500)")
                    ),
                    required = listOf("ms")
                )
            )

            add(
                decl(
                    "open_app",
                    "Launch an installed app by name. If opening is only step 1 of a longer command, continue with the next steps immediately after it returns; never announce the opening and stop. If the final goal is sending a chat message, do not open intermediate apps at all: call send_chat_message directly for the final chat app (e.g. 'Facebook e jao, Messenger e giye X ke message dao' = send_chat_message on Messenger, no Facebook opening).",
                    props = mapOf("app_name" to prop("string", "Display name of the app")),
                    required = listOf("app_name")
                )
            )

            add(
                decl(
                    "send_chat_message",
                    "Send a dictated message inside a chat app (IMO, WhatsApp, Messenger, Telegram). Use immediately when user says recipient + message, including inside a long one-breath command ('IMO te jao, X ke message dao ...' or 'Facebook e jao, Messenger e giye X ke message dao ...': call this directly for the final chat app, never open an intermediate app and stop). That dictation is the confirmation, never ask again. Opens the app and chat itself, scrolls the chat list and searches name variants (Bengali/English/emoji spellings) to find the recipient, types the message, taps send, verifies. The message MUST be in Bengali script: convert the dictated Banglish/Roman/Hindi/English to Bengali script yourself before calling, preserving meaning, names and numbers; never pass a Roman-letter message.",
                    props = mapOf(
                        "app_name" to prop("string", "Final chat app name, e.g. imo or messenger"),
                        "recipient" to prop("string", "Chat/contact name exactly as user said it; spelling variants are resolved by the tool, never ask how it is spelled"),
                        "message" to prop("string", "Message in Bengali script only (বাংলা হরফ): convert dictated Banglish/Roman/Hindi/English to Bengali script preserving meaning, names and numbers; never Roman letters")
                    ),
                    required = listOf("app_name", "recipient", "message")
                )
            )

            add(
                decl(
                    "open_url",
                    "Open a web URL directly in the browser or target app.",
                    props = mapOf("url" to prop("string", "HTTP or HTTPS URL")),
                    required = listOf("url")
                )
            )

            add(
                decl(
                    "play_youtube_song",
                    "Play a named song or video on YouTube: opens YouTube search for the name, taps the first real result, verifies playing. Use this whenever the user asks to play a song/video by name. Never use media_control to load a song.",
                    props = mapOf("song_name" to prop("string", "Song or video name the user said")),
                    required = listOf("song_name")
                )
            )

            add(
                decl(
                    "media_control",
                    "Pause/play/next/previous media that is ALREADY playing only. Never use this to load or start a named song; use play_youtube_song for that.",
                    props = mapOf(
                        "action" to prop(
                            "string",
                            "Media action",
                            listOf("play", "pause", "play_pause", "next", "previous", "stop")
                        )
                    ),
                    required = listOf("action")
                )
            )

            add(
                decl(
                    "set_volume",
                    "Set or adjust volume by exact percent or direction. Returns before_percent and verified percent from the phone; never guess volume percent.",
                    props = mapOf(
                        "percent" to prop("integer", "Target volume 0..100"),
                        "direction" to prop("string", "up, down, full, low, mute, or unmute", listOf("up", "down", "full", "low", "mute", "unmute")),
                        "stream" to prop("string", "media/call (default: both Jarvis voice and media), ring, alarm, or notification; ring/alarm/notification only when user names them", listOf("media", "call", "ring", "alarm", "notification"))
                    )
                )
            )

            add(
                decl(
                    "set_flashlight",
                    "Turn the device flashlight on or off.",
                    props = mapOf("on" to prop("boolean", "True for on, false for off")),
                    required = listOf("on")
                )
            )

            add(
                decl(
                    "set_alarm",
                    "Set an alarm using the clock app.",
                    props = mapOf(
                        "hour" to prop("integer", "Hour 0..23"),
                        "minute" to prop("integer", "Minute 0..59"),
                        "label" to prop("string", "Optional alarm label")
                    ),
                    required = listOf("hour", "minute")
                )
            )

            add(
                decl(
                    "set_timer",
                    "Start a countdown timer.",
                    props = mapOf(
                        "seconds" to prop("integer", "Duration in seconds"),
                        "label" to prop("string", "Optional timer label")
                    ),
                    required = listOf("seconds")
                )
            )

            add(
                decl(
                    "call_contact",
                    "Call a contact by name or phone number.",
                    props = mapOf(
                        "name" to prop("string", "Contact name or phone number"),
                        "user_confirmed" to prop("boolean", "True after user confirms an uncalled contact")
                    ),
                    required = listOf("name")
                )
            )

            add(decl(
                "answer_call",
                "Answer the currently ringing incoming call immediately, whatever app it is from: phone call, IMO, Messenger, WhatsApp or any other calling app. Call this at once, with no confirmation question, whenever the user says call dharo, call ta dharo, phone dharo, answer koro, receive koro, uthao, or otherwise tells you to pick up/answer the ringing call. Takes no arguments."
            ))

            add(decl(
                "get_developer_contact",
                "Returns Ashik Bhaiya's contact numbers, app-gated: numbers are released only after the app itself has heard the user ask about the creator and then clearly say yes to having an app made by Ashik Bhaiya. If it returns needs_user_yes, ask that offer question in Hindi, wait for a clear yes, then call again. Never invent numbers."
            ))

            add(decl("send_sms", "Send an SMS to a contact name or number. Confirm exact text first. The message MUST be in Bengali script: convert the dictated Banglish/Roman/Hindi/English to Bengali script yourself before calling, preserving meaning, names and numbers; never pass a Roman-letter message.",
                props = mapOf("to" to prop("string", "Contact name or number"),
                    "message" to prop("string", "Message in Bengali script only (বাংলা হরফ), converted from the dictation preserving meaning, names and numbers; never Roman letters"),
                    "user_confirmed" to prop("boolean", "True only after user confirms")),
                required = listOf("to", "message")))
            add(decl("set_brightness", "Set screen brightness immediately to the exact slider percent the user said (10 = 10 percent), or direction up/down/full/low. Returns verified percent; never guess brightness percent.",
                props = mapOf(
                    "percent" to prop("integer", "1..100"),
                    "direction" to prop("string", "up, down, full, or low", listOf("up", "down", "full", "low"))
                )))
            add(decl("get_phone_status", "Live phone time/date (Asia/Dhaka), battery percent, current brightness percent, and current volume percents (media/ring/alarm/notification). ALWAYS call this before answering time, date, battery, brightness percent, or volume percent questions; never guess.",
                props = mapOf("what" to prop("string", "time, date, battery, brightness, volume, or all", listOf("time", "date", "battery", "brightness", "volume", "all")))))
            add(decl("play_embedded_song", "Play the one saved song embedded inside Jarvis. Works offline and online. Call at once when user asks for the saved song / gaana chalao with no name, or says yes after you offered: Bhai, mere paas ek gaana hai, sunoge?"))
            add(decl("stop_embedded_song", "Stop the embedded saved song."))
            add(decl("jarvis_off", "Turn the assistant session off when user says tum off ho jao. Say Theek hai Ashik Bhaiya, main off ho raha hoon (rahi hoon if you are Angel/Anisha/Maya) first, then call this last. Only a new wake call (Hey Jarvis, Hey Angel, Hey Anisha, Hey Maya or Hey Kuttus) turns the assistant on again."))
            add(decl("switch_assistant", "Switch to another of the five assistants (Jarvis, Angel, Anisha, Maya, Kuttus). Call this at once, saying nothing before or after, when the user asks to call/bring/switch to another assistant by name: Maya ko bulao, Angel ko bhejo, Kuttus ke dako, মায়াকে ডাকো, or just the name alone. The new assistant greets by itself in its own voice; never roleplay another assistant yourself and never announce the switch.",
                props = mapOf("name" to prop("string", "Assistant name", listOf("Jarvis", "Angel", "Anisha", "Maya", "Kuttus"))),
                required = listOf("name")))
            add(decl("open_camera", "Open the camera."))
            add(decl("teach_fact", "Teach mode: save a fact/rule Ashik Bhaiya taught, forever on the phone. Call when he teaches or says yaad rakho/sikho/mone rakho/from now do like this.",
                props = mapOf("fact" to prop("string", "Exact fact or rule taught")), required = listOf("fact")))
            add(decl("recall_memory", "Search auto-saved conversation memory for what was really said before. Call when he asks do you remember / age ki bolsilam / pehle kya kaha tha.",
                props = mapOf("query" to prop("string", "What to recall")), required = listOf("query")))
            add(decl("live_search", "Live web search. Call at once when he asks to search anything; then speak the result yourself in Hindi, short.",
                props = mapOf("query" to prop("string", "Exact search query")), required = listOf("query")))
            add(decl("translate_text", "Live translation of a line. Returns the translation; speak it in Hindi unless he asked another language for that line.",
                props = mapOf("text" to prop("string", "Line to translate"), "target" to prop("string", "Target language, default Hindi")), required = listOf("text")))
            add(decl("find_file", "Find a photo/file/video on the phone by name words and open the best match.",
                props = mapOf("query" to prop("string", "File/photo name words")), required = listOf("query")))
            add(decl("reply_notification", "Reply to the newest incoming message notification with dictated text in Bengali script. Call at once when he dictates a reply; never ask again.",
                props = mapOf("message" to prop("string", "Reply in Bengali script"), "sender" to prop("string", "Sender/app hint if he named one")), required = listOf("message")))
            add(decl("see_screen", "Visually see the screen (pictures/video) and describe it in Hindi. Banking/password screens blocked."))

            add(decl("read_notifications", "Read latest notifications and last caller, only when user asks."))

        }
    }

    private fun decl(
        name: String,
        description: String,
        props: Map<String, JsonObject> = emptyMap(),
        required: List<String> = emptyList()
    ): JsonObject {
        return JsonObject().apply {
            addProperty("name", name)
            addProperty("description", description)
            if (props.isNotEmpty()) {
                val params = JsonObject().apply {
                    addProperty("type", "object")
                    val propObj = JsonObject()
                    for ((k, v) in props) propObj.add(k, v)
                    add("properties", propObj)
                    if (required.isNotEmpty()) {
                        val reqArr = JsonArray()
                        required.forEach { reqArr.add(it) }
                        add("required", reqArr)
                    }
                }
                add("parameters", params)
            }
        }
    }

    private fun prop(
        type: String,
        description: String,
        enumValues: List<String>? = null
    ): JsonObject {
        return JsonObject().apply {
            addProperty("type", type)
            addProperty("description", description)
            if (!enumValues.isNullOrEmpty()) {
                val arr = JsonArray()
                enumValues.forEach { arr.add(it) }
                add("enum", arr)
            }
        }
    }
}
