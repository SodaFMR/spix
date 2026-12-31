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
    fun listModels(): List<String> = exclusive {
        val conn = open("models", "GET", timeoutMs = 10_000, keepAlive = false)
        val body = execute(conn)
        val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
        (0 until data.length()).mapNotNull { data.optJSONObject(it)?.optString("id")?.ifEmpty { null } }.sorted()
    }

    /** POST /audio/transcriptions with the file streamed (not buffered) into the request body. */
    fun transcribe(audio: File, model: String, language: String, prompt: String, keepAlive: Boolean): String =
        exclusive { upload(audio, model, language, prompt, keepAlive) }

    private fun upload(audio: File, model: String, language: String, prompt: String, keepAlive: Boolean): String {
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
            .append("Content-Type: audio/mp4\r\n\r\n")
        val headBytes = head.toString().toByteArray(Charsets.UTF_8)
        val tailBytes = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)

        val conn = open("audio/transcriptions", "POST", timeoutMs = 20_000, keepAlive = keepAlive)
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
    fun chat(model: String, system: String, user: String, extra: Map<String, Any>, timeoutMs: Int = 8_000): String =
        exclusive { complete(model, system, user, extra, timeoutMs) }

    private fun complete(model: String, system: String, user: String, extra: Map<String, Any>, timeoutMs: Int): String {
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
        val conn = connect(path, method, timeoutMs, keepAlive)
        conn.setRequestProperty("Authorization", "Bearer $apiKey")
        conn.setRequestProperty("Accept", "application/json")
        return conn
    }

    private fun execute(conn: HttpURLConnection): String {
        val status = conn.responseCode
        if (status in 200..299) return conn.inputStream.use { readCapped(it) }
        conn.errorStream?.use { readCapped(it) } // read to the end so the connection can be reused
        val retry = if (status == 429) rateLimitSeconds(conn) else null
        throw GroqException(status, friendlyMessage(status), retry)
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
            ?: Cooldowns.DEFAULT_SEC
    }

    companion object {
        const val BASE_URL = "https://api.groq.com/openai/v1"
        private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024

        /** True when the last request asked to keep its socket, so an idle one may be waiting in the pool. */
        @Volatile private var socketLeftOpen = false

        /** A recording is running and nothing has been sent for it yet. */
        @Volatile private var warmUpWanted = false

        /**
         * One request at a time, pings included: the pool then holds one socket at most and [socketLeftOpen]
         * describes it. Two at once (a take cancelled while its warm-up was still connecting) left a second socket
         * open that nothing closed.
         */
        private val oneAtATime = Any()

        private inline fun <T> exclusive(block: () -> T): T = synchronized(oneAtATime) {
            warmUpWanted = false
            try {
                block()
            } catch (e: GroqException) {
                throw e // an HTTP error: the socket is still good
            } catch (e: IOException) {
                socketLeftOpen = false // a broken socket is not pooled: nothing to close afterwards
                throw e
            }
        }

        private fun connect(path: String, method: String, timeoutMs: Int, keepAlive: Boolean): HttpURLConnection {
            val conn = URL("$BASE_URL/$path").openConnection() as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = 6_000
            conn.readTimeout = timeoutMs
            conn.useCaches = false
            if (!keepAlive) conn.setRequestProperty("Connection", "close")
            socketLeftOpen = keepAlive
            return conn
        }

        /**
         * Opens the TLS session while the user is still speaking, so the upload starts without the handshake. Sends
         * no key and ignores the answer. Returns at once; failures don't matter, the upload opens its own connection.
         */
        fun warmUp() {
            warmUpWanted = true
            inBackground { if (warmUpWanted) ping(keepAlive = true) }
        }

        /**
         * Closes a socket nobody will reuse; left alone it would wake the radio when it expires, five minutes later.
         * Returns at once. A warm-up that has not started yet is dropped; one in flight is waited for and then closed.
         */
        fun closeIdle() {
            warmUpWanted = false
            inBackground { if (socketLeftOpen) ping(keepAlive = false) }
        }

        private fun inBackground(block: () -> Unit) =
            Thread({ synchronized(oneAtATime) { block() } }, "freeflow-net").start()

        private fun ping(keepAlive: Boolean) {
            runCatching { connect("models", "HEAD", timeoutMs = 5_000, keepAlive).responseCode }
                .onFailure { socketLeftOpen = false }
        }

        /** Short enough for the bubble's notice: two lines hold about 60 characters. */
        fun friendlyMessage(status: Int): String = when (status) {
            401 -> "Groq rechaza la clave"
            403 -> "La clave no tiene permiso para este modelo"
            404 -> "Groq ya no ofrece el modelo elegido"
            413 -> "El audio es demasiado largo para Groq"
            429 -> "Límite de peticiones de Groq alcanzado"
            in 500..599 -> "Groq no responde (HTTP $status)"
            else -> "Error de Groq (HTTP $status)"
        }
    }
}
