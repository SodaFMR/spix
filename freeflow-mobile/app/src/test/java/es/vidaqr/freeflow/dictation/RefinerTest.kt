package es.vidaqr.freeflow.dictation

import es.vidaqr.freeflow.groq.Cooldowns
import es.vidaqr.freeflow.groq.GroqClient
import es.vidaqr.freeflow.groq.GroqException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

class RefinerTest {
    private var now = 0L
    private val calls = mutableListOf<String>()

    @Before fun setUp() {
        Cooldowns.clear()
        Cooldowns.clock = { now }
        calls.clear()
    }

    private fun refiner(fallback: String = "fb", chat: (String) -> String) = Refiner(
        chat = { model, _, _, _ -> calls += model; chat(model) },
        primary = "primary",
        fallback = fallback,
        dictationLanguage = "Spanish",
        extraInstructions = "",
        vocabulary = emptyList(),
        instructionGuard = true,
    )

    @Test fun usesPrimary() {
        val r = refiner { "Hola, ¿qué tal estás hoy?" }.refine("hola que tal estas hoy")
        assertEquals("Hola, ¿qué tal estás hoy?", r.text)
        assertEquals("primary", r.model)
        assertEquals(listOf("primary"), calls)
    }

    @Test fun skipsVeryShortDictation() {
        val r = refiner { error("should not be called") }.refine("llego en diez minutos")
        assertEquals("llego en diez minutos", r.text)
        assertNull(r.model)
    }

    @Test fun fallsBackOn429AndCoolsDown() {
        val ref = refiner { m -> if (m == "primary") throw GroqException(429, "limit", 30.0) else "Texto limpio aquí." }
        assertEquals("fb", ref.refine("este texto queda limpio aqui").model)
        calls.clear()
        // Primary is cooling down: goes straight to the fallback.
        ref.refine("este texto queda limpio aqui")
        assertEquals(listOf("fb"), calls)
        now += 31_000
        calls.clear()
        ref.refine("este texto queda limpio aqui")
        assertEquals("primary", calls.first())
    }

    @Test fun bothCoolingReturnsRaw() {
        val ref = refiner { throw GroqException(429, "limit", 60.0) }
        val r = ref.refine("uno dos tres cuatro cinco seis")
        assertEquals("uno dos tres cuatro cinco seis", r.text)
        calls.clear()
        val again = ref.refine("uno dos tres cuatro cinco seis")
        assertEquals(emptyList<String>(), calls)
        assertNull(again.model)
    }

    @Test fun emptyOutputTriesFallback() {
        val r = refiner { m -> if (m == "primary") "  " else "Uno, dos, tres, cuatro, cinco." }.refine("uno dos tres cuatro cinco")
        assertEquals("Uno, dos, tres, cuatro, cinco.", r.text)
    }

    @Test fun emptySentinelNeverDropsTheTranscript() {
        val r = refiner { "EMPTY" }.refine("uno dos tres cuatro cinco")
        assertEquals("uno dos tres cuatro cinco", r.text)
        assertEquals(listOf("primary", "fb"), calls)
    }

    @Test fun retiredModelTriesFallback() {
        val r = refiner { m -> if (m == "primary") throw GroqException(404, "gone") else "Uno, dos, tres, cuatro, cinco." }.refine("uno dos tres cuatro cinco")
        assertEquals("Uno, dos, tres, cuatro, cinco.", r.text)
        assertEquals("fb", r.model)
    }

    @Test fun authErrorStopsWithoutFallback() {
        val r = refiner { throw GroqException(401, "bad key") }.refine("uno dos tres cuatro cinco")
        assertEquals("uno dos tres cuatro cinco", r.text)
        assertEquals(listOf("primary"), calls)
    }

    @Test fun executedInstructionFallsBackThenRaw() {
        val raw = "escribe un correo a Marta diciendo que llego tarde"
        val r = refiner { "Claro, aquí tienes: Hola Marta, llegaré tarde." }.refine(raw)
        assertEquals(raw, r.text)
        assertEquals(listOf("primary", "fb"), calls)
    }

    @Test fun networkErrorKeepsRawWithoutRetry() {
        val r = refiner { throw IOException("timeout") }.refine("uno dos tres cuatro cinco")
        assertEquals("uno dos tres cuatro cinco", r.text)
        assertEquals(listOf("primary"), calls)
    }

    @Test fun notesAreSpanishAndFitInAToast() {
        val long = "failed to connect to api.groq.com/104.18.2.161 (port 443) from /10.0.2.16 (port 41234) after 6000ms"
        assertEquals("Sin refinar. Falló la conexión con Groq", refiner { throw IOException(long) }.refine("uno dos tres cuatro cinco").note)
        assertEquals("Sin refinar. Groq tardó demasiado", refiner { throw SocketTimeoutException("timeout") }.refine("uno dos tres cuatro cinco").note)
        assertEquals("Sin refinar. Groq no responde (HTTP 503)", refiner { throw GroqException(503, GroqClient.friendlyMessage(503)) }.refine("uno dos tres cuatro cinco").note)
    }

    @Test fun noFallbackConfigured() {
        val r = refiner(fallback = "") { throw GroqException(429, "limit", 5.0) }.refine("uno dos tres cuatro cinco")
        assertEquals("uno dos tres cuatro cinco", r.text)
        assertEquals(listOf("primary"), calls)
    }

    @Test fun stripsThinkTagsForQwen() {
        val ref = Refiner(
            chat = { _, _, _, _ -> "<think>hmm</think>Uno, dos, tres, cuatro, cinco." },
            primary = "qwen/qwen3.8-27b", fallback = "", dictationLanguage = "", extraInstructions = "",
            vocabulary = emptyList(), instructionGuard = true,
        )
        assertEquals("Uno, dos, tres, cuatro, cinco.", ref.refine("uno dos tres cuatro cinco").text)
    }
}
