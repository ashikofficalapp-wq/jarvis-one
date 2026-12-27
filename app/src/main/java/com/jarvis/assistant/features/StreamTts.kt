package com.jarvis.assistant.features

/**
 * v41 stream TTS (user spec): split AI text into sentences (Bangla
 * danda । . ? !, comma-break for a long first sentence) and speak the
 * first sentence as soon as it exists, queueing the rest. Own voice
 * only via [speakSentence]; never phone/substitute TTS.
 */
object StreamTts {
    fun splitSentences(text: String, splitOnComma: Boolean = true, minCommaChars: Int = 16): List<String> {
        var buffer = text.replace(Regex("\\s+"), " ").trim()
        val out = mutableListOf<String>()
        val strong = Regex("([।?!\\n]+|\\.(?!\\d))")
        while (buffer.isNotEmpty()) {
            val m = strong.find(buffer)
            if (m != null) {
                val end = m.range.last + 1
                val seg = buffer.substring(0, end).trim()
                if (seg.isNotEmpty()) out.add(seg)
                buffer = buffer.substring(end).trim()
                continue
            }
            if (splitOnComma && out.isEmpty()) {
                val c = buffer.indexOfFirst { it == ',' || it == '،' }
                if (c >= minCommaChars) {
                    out.add(buffer.substring(0, c).trim())
                    buffer = buffer.substring(c + 1).trim()
                    continue
                }
            }
            break
        }
        if (buffer.isNotEmpty()) out.add(buffer)
        return out.filter { it.isNotBlank() }
    }

    /** Speak sentence by sentence; first sentence starts immediately. */
    fun speakStream(text: String, speakSentence: (String) -> Unit) {
        for (sentence in splitSentences(text)) speakSentence(sentence)
    }
}
