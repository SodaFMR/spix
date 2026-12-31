package es.vidaqr.freeflow.dictation

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import es.vidaqr.freeflow.core.TranscriptText
import es.vidaqr.freeflow.data.History
import es.vidaqr.freeflow.data.PendingTake
import es.vidaqr.freeflow.data.SecretStore
import es.vidaqr.freeflow.data.Settings
import es.vidaqr.freeflow.data.Stats
import es.vidaqr.freeflow.groq.Cooldowns
import es.vidaqr.freeflow.groq.GroqClient
import es.vidaqr.freeflow.groq.GroqException
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Audio file in, final text out: Groq Whisper, then optional cleanup. Blocking; run on a worker thread. */
class DictationPipeline(context: Context) {
    private val app = context.applicationContext
    private val settings = Settings(app)
    private val secrets = SecretStore(app)
    private val stats = Stats(app)
    private val history = History(app)

    sealed class Outcome {
        data class Text(val text: String, val note: String?) : Outcome()
        object NothingHeard : Outcome()
        /** [retryable]: the audio was kept in [PendingTake] and can be retried from the dashboard. */
        data class Failure(val message: String, val retryable: Boolean) : Outcome()
    }

    /** Consumes [audio]: deleted on success, moved to [PendingTake] on a retryable failure. */
    fun process(audio: File, audioMs: Long): Outcome {
        val outcome = run(audio, audioMs)
        if (outcome is Outcome.Failure && outcome.retryable && audio.exists()) {
            PendingTake(app).save(audio, audioMs, outcome.message)
        } else {
            audio.delete()
        }
        return outcome
    }

    private fun fail(message: String, retryable: Boolean = true) = Outcome.Failure(message, retryable)

    private fun run(audio: File, audioMs: Long): Outcome {
        try {
            val key = secrets.getApiKey() ?: return fail("Conecta tu cuenta de Groq en la app")
            if (!isOnline()) return fail("Sin conexión a internet")
            val client = GroqClient(key)

            // Vocabulary doubles as a Whisper spelling prompt (Whisper reads at most ~224 tokens).
            val sttPrompt = settings.vocabulary.joinToString(", ").take(600)
            val refine = settings.refineEnabled
            // Keep the TLS session only if a cleanup request will almost certainly follow.
            val willRefine = refine && listOf(settings.refineModel, settings.refineFallbackModel)
                .any { it.isNotBlank() && !Cooldowns.isCooling(it) }
            var raw = client.transcribe(audio, settings.sttModel, settings.language, sttPrompt, keepAlive = willRefine)
            if (TranscriptText.isPromptEcho(raw, sttPrompt)) raw = ""
            if (raw.isBlank()) return Outcome.NothingHeard

            var text = raw
            var model: String? = null
            var note: String? = null
            if (refine) {
                val r = Refiner(
                    chat = { m, s, u, extra -> client.chat(m, s, u, extra) },
                    primary = settings.refineModel,
                    fallback = settings.refineFallbackModel,
                    dictationLanguage = Settings.LANGUAGES[settings.language].takeIf { settings.language.isNotEmpty() }.orEmpty(),
                    extraInstructions = settings.extraInstructions,
                    vocabulary = settings.vocabulary,
                    instructionGuard = settings.instructionGuard,
                ).refine(raw)
                text = r.text
                model = r.model
                note = r.note
            }
            if (text.isBlank()) return Outcome.NothingHeard

            stats.record(TranscriptText.wordCount(text), audioMs)
            if (settings.keepHistory) {
                history.add(History.Item(System.currentTimeMillis(), raw, text, model, audioMs))
            }
            return Outcome.Text(text, note)
        } catch (e: GroqException) {
            // 413 (too long) can never succeed on retry; everything else (429, 5xx, auth fixed later) can.
            return fail(e.message ?: "Error de Groq", retryable = e.status != 413)
        } catch (e: UnknownHostException) {
            return fail("Sin conexión con Groq")
        } catch (e: SocketTimeoutException) {
            return fail("Groq tardó demasiado en responder")
        } catch (e: IOException) {
            return fail("Error de red: ${e.message ?: "desconocido"}")
        } catch (e: Exception) {
            return fail("Error inesperado: ${e.javaClass.simpleName}", retryable = false)
        }
    }

    private fun isOnline(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
