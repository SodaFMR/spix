package es.vidaqr.freeflow.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MiscCoreTest {
    @Test fun groqDurations() {
        assertEquals(2.0, GroqDuration.parseSeconds("2")!!, 1e-9)
        assertEquals(7.66, GroqDuration.parseSeconds("7.66s")!!, 1e-9)
        assertEquals(0.12, GroqDuration.parseSeconds("120ms")!!, 1e-9)
        assertEquals(179.56, GroqDuration.parseSeconds("2m59.56s")!!, 1e-9)
        assertEquals(3600.0, GroqDuration.parseSeconds("1h0m0s")!!, 1e-9)
        assertNull(GroqDuration.parseSeconds(""))
        assertNull(GroqDuration.parseSeconds("-3"))
        assertNull(GroqDuration.parseSeconds("abc"))
        assertNull(GroqDuration.parseSeconds("5x"))
        assertNull(GroqDuration.parseSeconds("nan"))
    }

    @Test fun passwordInputTypes() {
        assertTrue(InputTypes.isPassword(0x1 or 0x80))   // text password
        assertTrue(InputTypes.isPassword(0x1 or 0x90))   // visible password
        assertTrue(InputTypes.isPassword(0x1 or 0xe0))   // web password
        assertTrue(InputTypes.isPassword(0x2 or 0x10))   // numeric PIN
        assertTrue(!InputTypes.isPassword(0x1 or 0x20))  // email address
        assertTrue(!InputTypes.isPassword(0x1 or 0x4000)) // text + cap sentences
        assertTrue(!InputTypes.isPassword(0x2))          // plain number
    }

    @Test fun streak() {
        val today = LocalDate.of(2026, 10, 17)
        val days = setOf(today, today.minusDays(1), today.minusDays(2), today.minusDays(4))
        assertEquals(3, StatsMath.streak(days, today))
        // Not dictated yet today: yesterday's streak still counts.
        assertEquals(2, StatsMath.streak(setOf(today.minusDays(1), today.minusDays(2)), today))
        assertEquals(0, StatsMath.streak(setOf(today.minusDays(3)), today))
    }

    @Test fun savedTimeAndWpm() {
        assertEquals(120, StatsMath.speakingWpm(120, 60_000))
        assertEquals(0, StatsMath.speakingWpm(10, 500))
        assertEquals(2.0, StatsMath.minutesSaved(120, 60_000), 1e-9) // 3 min typing - 1 min speaking
        assertEquals(0.0, StatsMath.minutesSaved(1, 60_000), 1e-9)
    }

    @Test fun modelOptions() {
        val oss = ModelOptions.forModel("openai/gpt-oss-20b")
        assertEquals("low", oss.extra["reasoning_effort"])
        assertEquals(false, oss.stripThinkTags)
        val qwen = ModelOptions.forModel("qwen3.8-27b")
        assertEquals("none", qwen.extra["reasoning_effort"])
        assertTrue(qwen.stripThinkTags)
        assertTrue(ModelOptions.forModel("llama-3.1-8b-instant").extra.isEmpty())
        assertTrue(ModelOptions.isChatModel("llama-3.1-8b-instant"))
        assertTrue(!ModelOptions.isChatModel("whisper-large-v3"))
    }

    @Test fun promptIncludesLanguageVocabAndExtras() {
        val p = Prompts.cleanupSystem("Spanish", "Tutea siempre", listOf("Groq", "FreeFlow"))
        assertTrue(p.startsWith("You are a literal dictation cleanup layer"))
        assertTrue(p.contains("primarily in Spanish"))
        assertTrue(p.contains("Tutea siempre"))
        assertTrue(p.contains("Groq, FreeFlow"))
        val plain = Prompts.cleanupSystem("", "", emptyList())
        assertEquals(Prompts.CLEANUP_SYSTEM, plain)
        assertTrue(Prompts.cleanupUser("hola").contains("<<<RAW_TRANSCRIPTION\nhola\nRAW_TRANSCRIPTION"))
    }
}
