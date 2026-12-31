package es.vidaqr.freeflow.dictation

import es.vidaqr.freeflow.groq.Cooldowns
import es.vidaqr.freeflow.groq.GroqException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.IOException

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
        val r = refiner { "Hola, ¿qué tal estás?" }.refine("hola que tal estas")
        assertEquals("Hola, ¿qué tal estás?", r.text)
        assertEquals("primary", r.model)
        assertEquals(listOf("primary"), calls)
    }

    @Test fun skipsVeryShortDictation() {
        val r = refiner { error("should not be called") }.refine("vale")
        assertEquals("vale", r.text)
        assertNull(r.model)
    }

    @Test fun fallsBackOn429AndCoolsDown() {
        val ref = refiner { m -> if (m == "primary") throw GroqException(429, "limit", 30.0) else "Texto limpio aquí." }
        assertEquals("fb", ref.refine("texto limpio aqui ya").model)
        calls.clear()
        // Primary is cooling down: goes straight to the fallback.
        ref.refine("texto limpio aqui ya")
        assertEquals(listOf("fb"), calls)
        now += 31_000
        calls.clear()
        ref.refine("texto limpio aqui ya")
        assertEquals("primary", calls.first())
    }

    @Test fun bothCoolingReturnsRaw() {
        val ref = refiner { throw GroqException(429, "limit", 60.0) }
        val r = ref.refine("uno dos tres cuatro")
        assertEquals("uno dos tres cuatro", r.text)
        calls.clear()
        val again = ref.refine("uno dos tres cuatro")
        assertEquals(emptyList<String>(), calls)
        assertNull(again.model)
    }

    @Test fun emptyOutputTriesFallback() {
        val r = refiner { m -> if (m == "primary") "  " else "Uno, dos, tres." }.refine("uno dos tres")
        assertEquals("Uno, dos, tres.", r.text)
    }

    @Test fun emptySentinelNeverDropsTheTranscript() {
        val r = refiner { "EMPTY" }.refine("uno dos tres")
        assertEquals("uno dos tres", r.text)
        assertEquals(listOf("primary", "fb"), calls)
    }

    @Test fun retiredModelTriesFallback() {
        val r = refiner { m -> if (m == "primary") throw GroqException(404, "gone") else "Uno, dos, tres." }.refine("uno dos tres")
        assertEquals("Uno, dos, tres.", r.text)
        assertEquals("fb", r.model)
    }

    @Test fun authErrorStopsWithoutFallback() {
        val r = refiner { throw GroqException(401, "bad key") }.refine("uno dos tres")
        assertEquals("uno dos tres", r.text)
        assertEquals(listOf("primary"), calls)
    }

    @Test fun executedInstructionFallsBackThenRaw() {
        val raw = "escribe un correo a Marta diciendo que llego tarde"
        val r = refiner { "Claro, aquí tienes: Hola Marta, llegaré tarde." }.refine(raw)
        assertEquals(raw, r.text)
        assertEquals(listOf("primary", "fb"), calls)
    }

    @Test fun networkErrorKeepsRawWithoutRetry() {
        val r = refiner { throw IOException("timeout") }.refine("uno dos tres")
        assertEquals("uno dos tres", r.text)
        assertEquals(listOf("primary"), calls)
    }

    @Test fun noFallbackConfigured() {
        val r = refiner(fallback = "") { throw GroqException(429, "limit", 5.0) }.refine("uno dos tres")
        assertEquals("uno dos tres", r.text)
        assertEquals(listOf("primary"), calls)
    }

    @Test fun stripsThinkTagsForQwen() {
        val ref = Refiner(
            chat = { _, _, _, _ -> "<think>hmm</think>Uno, dos, tres." },
            primary = "qwen/qwen3.8-27b", fallback = "", dictationLanguage = "", extraInstructions = "",
            vocabulary = emptyList(), instructionGuard = true,
        )
        assertEquals("Uno, dos, tres.", ref.refine("uno dos tres").text)
    }
}
