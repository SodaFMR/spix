package es.vidaqr.freeflow.dictation

import es.vidaqr.freeflow.R
import es.vidaqr.freeflow.core.Message
import es.vidaqr.freeflow.core.ModelOptions
import es.vidaqr.freeflow.core.Prompts
import es.vidaqr.freeflow.core.TranscriptText
import es.vidaqr.freeflow.groq.Cooldowns
import es.vidaqr.freeflow.groq.GroqClient
import es.vidaqr.freeflow.groq.GroqException
import java.net.SocketTimeoutException

fun interface ChatFn {
    fun chat(model: String, system: String, user: String, extra: Map<String, Any>): String
}

/**
 * Optional LLM cleanup pass (FreeFlow's post-processing): primary model, one fallback on 429 / 400 / 404 / empty
 * output / suspected instruction execution, and the raw transcript as the safe exit. It never loses the dictation.
 */
class Refiner(
    private val chat: ChatFn,
    private val primary: String,
    private val fallback: String,
    private val dictationLanguage: String,
    private val extraInstructions: String,
    private val vocabulary: List<String>,
    private val instructionGuard: Boolean,
) {
    data class Result(val text: String, val model: String?, val note: Message? = null)

    private class SoftFailure : Exception()

    fun refine(raw: String): Result {
        val transcript = raw.trim()
        // A handful of words: an LLM round trip costs more (battery, latency, quota) than it can fix.
        if (TranscriptText.wordCount(transcript) <= SKIP_MAX_WORDS) return Result(transcript, null)

        val models = listOf(primary.trim(), fallback.trim()).filter { it.isNotEmpty() }.distinct()
        val available = models.filterNot { Cooldowns.isCooling(it) }
        if (available.isEmpty()) return Result(transcript, null, Message(R.string.raw_limit))

        val system = Prompts.cleanupSystem(dictationLanguage, extraInstructions, vocabulary)
        val user = Prompts.cleanupUser(transcript)
        var note: Message? = null
        for (model in available) {
            try {
                return Result(attempt(model, system, user, transcript), model)
            } catch (e: GroqException) {
                when (e.status) {
                    429 -> {
                        Cooldowns.set(model, e.retryAfterSec ?: Cooldowns.DEFAULT_SEC)
                        note = Message(R.string.raw_limit)
                        continue
                    }
                    // Retired model or unsupported parameter: the fallback may still work.
                    400, 404 -> {
                        note = Message(R.string.raw_no_model)
                        continue
                    }
                }
                return Result(transcript, null, Message(R.string.raw_because, GroqClient.messageFor(e.status)))
            } catch (e: SoftFailure) {
                continue
            } catch (e: Exception) {
                // Network/timeout/parse: keep the raw text rather than retrying and draining battery.
                val why = if (e is SocketTimeoutException) R.string.raw_slow else R.string.raw_dropped
                return Result(transcript, null, Message(R.string.raw_because, Message(why)))
            }
        }
        return Result(transcript, null, note)
    }

    private fun attempt(model: String, system: String, user: String, raw: String): String {
        val opts = ModelOptions.forModel(model)
        var content = chat.chat(model, system, user, opts.extra)
        if (opts.stripThinkTags) content = TranscriptText.stripThinkTags(content)
        val cleaned = TranscriptText.sanitizeRefined(content)
        // Includes the EMPTY sentinel: never let the cleanup step discard words Whisper actually heard.
        if (cleaned.isBlank()) throw SoftFailure()
        if (instructionGuard && TranscriptText.appearsToHaveExecutedInstruction(raw, cleaned)) throw SoftFailure()
        return cleaned
    }

    companion object {
        const val SKIP_MAX_WORDS = 4
    }
}
