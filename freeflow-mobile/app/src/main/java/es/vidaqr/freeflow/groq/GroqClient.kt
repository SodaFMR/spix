package es.vidaqr.freeflow.groq

import es.vidaqr.freeflow.core.GroqDuration
import es.vidaqr.freeflow.core.TranscriptText
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** HTTP error from Groq. [retryAfterSec] is set for 429s so callers can cool the model down. */
class GroqException(
    val status: Int,
    message: String,
    val retryAfterSec: Double? = null,
) : IOException(message)

/**
 * Minimal Groq (OpenAI-compatible) client on HttpURLConnection: no extra libraries.
 * All methods block; call them off the main thread.
 */
class GroqClient(private val apiKey: String) {

    /** GET /models. Doubles as API-key validation. */
    fun listModels(): List<String> {
        val conn = open("models", "GET", timeoutMs = 10_000, keepAlive = false)
        val body = execute(conn)
        val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
        return (0 until data.length()).mapNotNull { data.optJSONObject(it)?.optString("id")?.ifEmpty { null } }.sorted()
    }

    /** POST /audio/transcriptions with the file streamed (not buffered) into the request body. */
    fun transcribe(audio: File, model: String, language: String, prompt: String, keepAlive: Boolean): String {
        val boundary = "ff-" + UUID.randomUUID().toString()
        val head = StringBuilder()
        fun field(name: String, value: String) {
            head.append("--").append(boundary).append("\r\n")
                .append("Content-Disposition: form-data; name=\"").append(name).append("\"\r\n\r\n")
                .append(value).append("\r\n")
        }
        field("model", model)
        field("response_format", "verbose_json")
        field("temperature", "0")
        if (language.isNotBlank()) field("language", language)
        if (prompt.isNotBlank()) field("prompt", prompt)
        head.append("--").append(boundary).append("\r\n")
            .append("Content-Disposition: form-data; name=\"file\"; filename=\"").append(audio.name).append("\"\r\n")
            .append("Content-Type: ").append(contentType(audio.name)).append("\r\n\r\n")
        val headBytes = head.toString().toByteArray(Charsets.UTF_8)
        val tailBytes = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)

        val conn = open("audio/transcriptions", "POST", timeoutMs = 30_000, keepAlive = keepAlive)
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        conn.setFixedLengthStreamingMode(headBytes.size + audio.length() + tailBytes.size)
        conn.outputStream.use { out ->
            out.write(headBytes)
            audio.inputStream().use { it.copyTo(out, 16 * 1024) }
            out.write(tailBytes)
        }
        return TranscriptText.parseTranscription(execute(conn))
    }

    /** POST /chat/completions, returns choices[0].message.content. Always the last request of a dictation. */
    fun chat(model: String, system: String, user: String, extra: Map<String, Any>, timeoutMs: Int = 20_000): String {
        val payload = JSONObject()
            .put("model", model)
            .put("temperature", 0)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", user))
            )
        extra.forEach { (k, v) -> payload.put(k, v) }
        val bytes = payload.toString().toByteArray(Charsets.UTF_8)

        val conn = open("chat/completions", "POST", timeoutMs, keepAlive = false)
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setFixedLengthStreamingMode(bytes.size)
        conn.outputStream.use { it.write(bytes) }
        val json = JSONObject(execute(conn))
        val message = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            ?: throw IOException("Respuesta inválida del modelo")
        return if (message.isNull("content")) "" else message.optString("content", "")
    }

    /**
     * [keepAlive] = false sends `Connection: close`, so the socket is torn down with the response instead of idling
     * in the pool, where its eventual close (minutes later) would wake the cellular radio again. Only the
     * transcription that is about to be followed by a cleanup request keeps the TLS session for reuse.
     */
    private fun open(path: String, method: String, timeoutMs: Int, keepAlive: Boolean): HttpURLConnection {
        val conn = URL("$BASE_URL/$path").openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 10_000
        conn.readTimeout = timeoutMs
        conn.useCaches = false
        conn.setRequestProperty("Authorization", "Bearer $apiKey")
        conn.setRequestProperty("Accept", "application/json")
        if (!keepAlive) conn.setRequestProperty("Connection", "close")
        return conn
    }

    private fun execute(conn: HttpURLConnection): String {
        val status = conn.responseCode
        if (status in 200..299) return conn.inputStream.use { readCapped(it) }
        val errBody = conn.errorStream?.use { readCapped(it) }.orEmpty()
        val retry = if (status == 429) rateLimitSeconds(conn) else null
        throw GroqException(status, friendlyMessage(status, errBody), retry)
    }

    private fun readCapped(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_RESPONSE_BYTES) throw IOException("Respuesta demasiado grande")
        }
        return out.toString("UTF-8")
    }

    private fun rateLimitSeconds(conn: HttpURLConnection): Double {
        val remaining = conn.getHeaderField("x-ratelimit-remaining-requests")?.trim()?.toDoubleOrNull()
        if (remaining != null && remaining <= 0) {
            GroqDuration.parseSeconds(conn.getHeaderField("x-ratelimit-reset-requests"))?.let { return it }
        }
        return GroqDuration.parseSeconds(conn.getHeaderField("retry-after"))
            ?: GroqDuration.parseSeconds(conn.getHeaderField("x-ratelimit-reset-tokens"))
            ?: DEFAULT_COOLDOWN_SEC
    }

    companion object {
        const val BASE_URL = "https://api.groq.com/openai/v1"
        const val DEFAULT_COOLDOWN_SEC = 10.0
        private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024

        fun contentType(name: String): String = when (name.substringAfterLast('.').lowercase()) {
            "wav" -> "audio/wav"
            "ogg", "opus" -> "audio/ogg"
            "mp3" -> "audio/mpeg"
            "webm" -> "audio/webm"
            else -> "audio/mp4"
        }

        fun friendlyMessage(status: Int, body: String): String {
            val apiMsg = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }.getOrNull()
            return when (status) {
                401 -> "Clave de Groq inválida. Revisa la conexión en Ajustes."
                403 -> "La clave de Groq no tiene permiso para este modelo."
                404 -> "Modelo no disponible en Groq. Elige otro en Ajustes."
                413 -> "Audio demasiado largo para Groq. Prueba una grabación más corta."
                429 -> "Límite gratuito de Groq alcanzado. Espera un momento."
                in 500..599 -> "Groq no responde ahora mismo (HTTP $status). Inténtalo de nuevo."
                else -> "Error de Groq (HTTP $status)" + (apiMsg?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: "")
            }
        }
    }
}
