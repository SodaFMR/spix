package es.vidaqr.freeflow.dictation

import es.vidaqr.freeflow.core.ModelOptions
import es.vidaqr.freeflow.groq.Cooldowns
import es.vidaqr.freeflow.groq.GroqException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Speech to text with one second chance. Groq limits each Whisper model separately, so a 429, a retired model or a
 * server error moves to the other one. A connection dropped mid-upload repeats the same model. Timeouts and a
 * missing network are not repeated: the user is waiting, and the audio is kept for later.
 */
class Transcriber(private val primary: String, private val stt: (model: String) -> String) {

    fun transcribe(): String {
        val other = ModelOptions.STT_MODELS.firstOrNull { it != primary } ?: primary
        val first = if (Cooldowns.isCooling(primary) && !Cooldowns.isCooling(other)) other else primary
        return try {
            attempt(first)
        } catch (e: GroqException) {
            val second = if (first == primary) other else primary
            if (!switchable(e.status) || second == first || Cooldowns.isCooling(second)) throw e
            attempt(second)
        } catch (e: SocketTimeoutException) {
            throw e
        } catch (e: UnknownHostException) {
            throw e
        } catch (e: IOException) {
            attempt(first)
        }
    }

    private fun attempt(model: String): String = try {
        stt(model)
    } catch (e: GroqException) {
        if (e.status == 429) Cooldowns.set(model, e.retryAfterSec ?: Cooldowns.DEFAULT_SEC)
        throw e
    }

    private fun switchable(status: Int) = status == 429 || status == 404 || status >= 500
}
