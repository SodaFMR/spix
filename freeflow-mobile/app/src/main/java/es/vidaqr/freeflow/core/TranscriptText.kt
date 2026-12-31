package es.vidaqr.freeflow.core

import org.json.JSONObject

/** Pure text helpers (ported/adapted from FreeFlow's TranscriptTextCore). No Android deps: unit-tested on the JVM. */
object TranscriptText {

    // Whisper emits these stock phrases on silence/noise. Only suppressed when the segment metadata
    // independently reports a high no-speech probability, so genuine short dictations survive.
    private val HALLUCINATIONS = setOf(
        "thank you", "thank you for watching", "thank you very much", "thank you so much",
        "thanks for watching", "please subscribe", "like and subscribe", "subtitles by",
        "subtitles by the amara.org community", "you",
        // Spanish equivalents seen on silent audio.
        "gracias", "muchas gracias", "gracias por ver", "gracias por ver el video", "gracias por ver el vídeo",
        "suscríbete", "subtitulado por la comunidad de amara.org",
        "subtítulos realizados por la comunidad de amara.org", "subtítulos por la comunidad de amara.org",
    )
    private const val NO_SPEECH_THRESHOLD = 0.1

    /** Parses a Groq transcription response (verbose_json). Anything else throws: a web page must never be typed. */
    fun parseTranscription(body: String): String {
        val json = JSONObject(body)
        val text = json.optString("text", "")
        return if (isHallucination(text, json)) "" else text.trim()
    }

    private fun isHallucination(text: String, json: JSONObject): Boolean {
        val normalized = text.lowercase().trim { it.isWhitespace() || isPunctuation(it) }
        if (normalized !in HALLUCINATIONS) return false
        val segments = json.optJSONArray("segments") ?: return false
        if (segments.length() == 0) return false
        val first = segments.optJSONObject(0) ?: return false
        if (!first.has("no_speech_prob")) return false
        return first.optDouble("no_speech_prob", 0.0) >= NO_SPEECH_THRESHOLD
    }

    /** Whisper sometimes echoes the vocabulary prompt back on near-silent audio. */
    fun isPromptEcho(transcript: String, prompt: String): Boolean {
        if (prompt.isBlank() || transcript.isBlank()) return false
        fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        return norm(transcript) == norm(prompt)
    }

    /** Strips surrounding quotes and the EMPTY sentinel from LLM output. */
    fun sanitizeRefined(value: String): String {
        var result = value.trim()
        if (result.length > 1 && result.startsWith("\"") && result.endsWith("\"")) {
            result = result.substring(1, result.length - 1).trim()
        }
        return if (result == "EMPTY") "" else result
    }

    /** Removes leading <think>…</think> blocks, and an unclosed trailing one (truncated output). */
    fun stripThinkTags(text: String): String {
        var cleaned = text.replace(Regex("^(?:\\s*<think>[\\s\\S]*?</think>)+"), "")
        cleaned = cleaned.replace(Regex("^\\s*<think>[\\s\\S]*$"), "")
        return cleaned.trim()
    }

    private val INSTRUCTION_MARKERS = setOf(
        "ask", "answer", "compose", "create", "draft", "email", "generate", "make", "message", "prompt",
        "reply", "respond", "response", "summarize", "tell", "translate", "write", "claude", "chatgpt", "ai", "llm",
        // Spanish
        "escribe", "escribir", "redacta", "redactar", "responde", "responder", "resume", "resumir", "traduce",
        "traducir", "genera", "generar", "crea", "crear", "dile", "pregunta", "mensaje", "correo",
    )
    private val ASSISTANT_PREAMBLE = Regex(
        "(?i)^\\s*(sure|certainly|absolutely|here(?:'s| is)|i(?:'d| would) be happy to|i can|claro|por supuesto|aquí tienes|aquí está)\\b"
    )
    private val STOP_WORDS = setOf(
        "a", "an", "and", "are", "as", "at", "be", "but", "by", "can", "could", "for", "from", "had", "has",
        "have", "he", "her", "him", "his", "i", "if", "in", "into", "is", "it", "its", "just", "me", "my", "of",
        "on", "or", "our", "please", "she", "so", "that", "the", "their", "them", "then", "there", "this", "to",
        "um", "uh", "was", "we", "were", "what", "when", "where", "who", "with", "would", "you", "your",
        "de", "la", "el", "en", "y", "que", "los", "las", "un", "una", "por", "con", "para", "es", "lo", "se",
        "del", "al", "le", "me", "mi", "tu", "te", "eh", "pues", "bueno",
    )

    /**
     * Heuristic guard (from FreeFlow): true when the "cleaned" text looks like the model answered or executed
     * the dictation instead of cleaning it.
     */
    fun appearsToHaveExecutedInstruction(raw: String, cleaned: String): Boolean {
        val rawTokens = significantTokens(raw)
        val cleanedTokens = significantTokens(cleaned)
        if (rawTokens.isEmpty() || cleanedTokens.isEmpty()) return false
        val rawMarkers = rawTokens intersect INSTRUCTION_MARKERS
        if (rawMarkers.isEmpty()) return false
        val preserved = rawMarkers intersect cleanedTokens
        val overlapRatio = (rawTokens intersect cleanedTokens).size.toDouble() / rawTokens.size
        // "eh, claro que te mando un mensaje" loses its filler and then starts with "Claro": the speaker said it.
        val preamble = ASSISTANT_PREAMBLE.find(cleaned)?.groupValues?.get(1)
        val newPreamble = preamble != null && !raw.contains(preamble, ignoreCase = true)
        return newPreamble || (preserved.isEmpty() && overlapRatio < 0.35)
    }

    private fun significantTokens(text: String): Set<String> =
        text.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length > 1 && it !in STOP_WORDS }
            .toSet()

    fun wordCount(text: String): Int = text.split(Regex("\\s+")).count { t -> t.any { it.isLetterOrDigit() } }

    fun isPunctuation(c: Char): Boolean = when (Character.getType(c).toByte()) {
        Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
        Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
        Character.OTHER_PUNCTUATION -> true
        else -> false
    }
}
