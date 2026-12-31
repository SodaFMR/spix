package es.vidaqr.freeflow.dictation

import es.vidaqr.freeflow.R
import es.vidaqr.freeflow.core.Message
import es.vidaqr.freeflow.groq.Cooldowns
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
        dictationLanguage = "English",
        extraInstructions = "",
        vocabulary = emptyList(),
        instructionGuard = true,
    )

    @Test fun usesPrimary() {
        val r = refiner { "Hello, how are you today?" }.refine("hello how are you today")
        assertEquals("Hello, how are you today?", r.text)
        assertEquals("primary", r.model)
        assertEquals(listOf("primary"), calls)
    }

    @Test fun skipsVeryShortDictation() {
        val r = refiner { error("should not be called") }.refine("there in ten minutes")
        assertEquals("there in ten minutes", r.text)
        assertNull(r.model)
    }

    @Test fun fallsBackOn429AndCoolsDown() {
        val ref = refiner { m -> if (m == "primary") throw GroqException(429, "limit", 30.0) else "This text is clean." }
        assertEquals("fb", ref.refine("this text ends up clean here").model)
        calls.clear()
        // Primary is cooling down: goes straight to the fallback.
        ref.refine("this text ends up clean here")
        assertEquals(listOf("fb"), calls)
        now += 31_000
        calls.clear()
        ref.refine("this text ends up clean here")
        assertEquals("primary", calls.first())
    }

    @Test fun bothCoolingReturnsRaw() {
        val ref = refiner { throw GroqException(429, "limit", 60.0) }
        val r = ref.refine("one two three four five six")
        assertEquals("one two three four five six", r.text)
        calls.clear()
        val again = ref.refine("one two three four five six")
        assertEquals(emptyList<String>(), calls)
        assertNull(again.model)
    }

    @Test fun emptyOutputTriesFallback() {
        val r = refiner { m -> if (m == "primary") "  " else "One, two, three, four, five." }.refine("one two three four five")
        assertEquals("One, two, three, four, five.", r.text)
    }

    @Test fun emptySentinelNeverDropsTheTranscript() {
        val r = refiner { "EMPTY" }.refine("one two three four five")
        assertEquals("one two three four five", r.text)
        assertEquals(listOf("primary", "fb"), calls)
    }

    @Test fun retiredModelTriesFallback() {
        val r = refiner { m -> if (m == "primary") throw GroqException(404, "gone") else "One, two, three, four, five." }.refine("one two three four five")
        assertEquals("One, two, three, four, five.", r.text)
        assertEquals("fb", r.model)
    }

    @Test fun authErrorStopsWithoutFallback() {
        val r = refiner { throw GroqException(401, "bad key") }.refine("one two three four five")
        assertEquals("one two three four five", r.text)
        assertEquals(listOf("primary"), calls)
    }

    @Test fun executedInstructionFallsBackThenRaw() {
        val raw = "write an email to Martha saying I'm running late"
        val r = refiner { "Sure, here it is: Hi Martha, I'll be late." }.refine(raw)
        assertEquals(raw, r.text)
        assertEquals(listOf("primary", "fb"), calls)
    }

    @Test fun networkErrorKeepsRawWithoutRetry() {
        val r = refiner { throw IOException("timeout") }.refine("one two three four five")
        assertEquals("one two three four five", r.text)
        assertEquals(listOf("primary"), calls)
    }

    @Test fun notesSayWhyTheTextIsRaw() {
        fun note(e: Exception) = refiner { throw e }.refine("one two three four five").note
        assertEquals(Message(R.string.raw_because, Message(R.string.raw_dropped)), note(IOException("failed to connect")))
        assertEquals(Message(R.string.raw_because, Message(R.string.raw_slow)), note(SocketTimeoutException("timeout")))
        assertEquals(Message(R.string.raw_because, Message(R.string.groq_down, 503)), note(GroqException(503, "HTTP 503")))
        assertEquals(Message(R.string.raw_limit), note(GroqException(429, "HTTP 429", 5.0)))
    }

    @Test fun noFallbackConfigured() {
        val r = refiner(fallback = "") { throw GroqException(429, "limit", 5.0) }.refine("one two three four five")
        assertEquals("one two three four five", r.text)
        assertEquals(listOf("primary"), calls)
    }

    @Test fun stripsThinkTagsForQwen() {
        val ref = Refiner(
            chat = { _, _, _, _ -> "<think>hmm</think>One, two, three, four, five." },
            primary = "qwen/qwen3.8-27b", fallback = "", dictationLanguage = "", extraInstructions = "",
            vocabulary = emptyList(), instructionGuard = true,
        )
        assertEquals("One, two, three, four, five.", ref.refine("one two three four five").text)
    }
}
