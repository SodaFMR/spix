package es.vidaqr.freeflow.core

/** Per-model request options, mirroring FreeFlow's ModelConfiguration for the Groq models we expose. */
object ModelOptions {

    const val STT_DEFAULT = "whisper-large-v3"
    val STT_MODELS = listOf("whisper-large-v3", "whisper-large-v3-turbo")

    const val REFINE_DEFAULT = "openai/gpt-oss-20b"
    const val REFINE_FALLBACK_DEFAULT = "qwen/qwen3.8-27b"
    val REFINE_MODELS = listOf(
        "openai/gpt-oss-20b",
        "qwen/qwen3.8-27b",
        "llama-3.1-8b-instant",
        "openai/gpt-oss-120b",
        "llama-3.3-70b-versatile",
    )

    data class Options(val extra: Map<String, Any>, val stripThinkTags: Boolean)

    fun forModel(model: String): Options {
        return when (val m = normalize(model)) {
            "openai/gpt-oss-20b" -> Options(
                mapOf("max_completion_tokens" to 4096, "reasoning_effort" to "low", "include_reasoning" to false),
                stripThinkTags = false,
            )
            "openai/gpt-oss-120b" -> Options(
                mapOf("reasoning_effort" to "low", "include_reasoning" to false),
                stripThinkTags = false,
            )
            "qwen/qwen3-32b" -> Options(emptyMap(), stripThinkTags = true)
            else -> if (m.startsWith("qwen/qwen3.")) {
                Options(mapOf("reasoning_effort" to "none", "include_reasoning" to false), stripThinkTags = true)
            } else {
                Options(emptyMap(), stripThinkTags = false)
            }
        }
    }

    fun normalize(model: String): String {
        val m = model.trim().lowercase()
        return when {
            m.startsWith("qwen3") -> "qwen/$m"
            m.startsWith("gpt-oss-") -> "openai/$m"
            else -> m
        }
    }

    /** Filters a Groq /models listing down to chat models suitable for text cleanup. */
    fun isChatModel(id: String): Boolean {
        val m = id.lowercase()
        val excluded = listOf("whisper", "tts", "orpheus", "playai", "guard", "safeguard", "compound", "allam")
        return excluded.none { it in m }
    }
}
