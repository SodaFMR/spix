package es.vidaqr.freeflow.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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

    @Test fun modelOptions() {
        val oss = ModelOptions.forModel("openai/gpt-oss-20b")
        assertEquals("low", oss.extra["reasoning_effort"])
        assertEquals(false, oss.stripThinkTags)
        val qwen = ModelOptions.forModel("qwen3.8-27b")
        assertEquals("none", qwen.extra["reasoning_effort"])
        assertTrue(qwen.stripThinkTags)
        assertTrue(ModelOptions.forModel("some/other-model").extra.isEmpty())
        assertTrue(ModelOptions.isChatModel("openai/gpt-oss-120b"))
        assertTrue(!ModelOptions.isChatModel("whisper-large-v3"))
    }

    @Test fun promptIncludesLanguageVocabAndExtras() {
        val p = Prompts.cleanupSystem("Spanish", "Use British spelling", listOf("Groq", "FreeFlow"))
        assertTrue(p.startsWith("You are a literal dictation cleanup layer"))
        assertTrue(p.contains("primarily in Spanish"))
        assertTrue(p.contains("Use British spelling"))
        assertTrue(p.contains("Groq, FreeFlow"))
        val plain = Prompts.cleanupSystem("", "", emptyList())
        assertEquals(Prompts.CLEANUP_SYSTEM, plain)
        assertTrue(Prompts.cleanupUser("hello").contains("<<<RAW_TRANSCRIPTION\nhello\nRAW_TRANSCRIPTION"))
    }
}
