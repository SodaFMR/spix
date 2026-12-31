package es.vidaqr.freeflow.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptTextTest {
    @Test fun parsesVerboseJson() {
        val body = """{"text":" Hello, how are you? ","segments":[{"no_speech_prob":0.01}]}"""
        assertEquals("Hello, how are you?", TranscriptText.parseTranscription(body))
    }

    @Test fun filtersHallucinationOnSilence() {
        val body = """{"text":"Thank you.","segments":[{"no_speech_prob":0.6}]}"""
        assertEquals("", TranscriptText.parseTranscription(body))
    }

    @Test fun filtersSpanishHallucination() {
        val body = """{"text":"¡Gracias por ver el video!","segments":[{"no_speech_prob":0.4}]}"""
        assertEquals("", TranscriptText.parseTranscription(body))
    }

    @Test fun filtersSpanishHallucinationWithAccent() {
        val body = """{"text":"¡Gracias por ver el vídeo!","segments":[{"no_speech_prob":0.4}]}"""
        assertEquals("", TranscriptText.parseTranscription(body))
    }

    @Test fun keepsRealShortThanks() {
        val body = """{"text":"Gracias.","segments":[{"no_speech_prob":0.02}]}"""
        assertEquals("Gracias.", TranscriptText.parseTranscription(body))
    }

    @Test fun keepsHallucinationPhraseWithoutMetadata() {
        assertEquals("Thank you.", TranscriptText.parseTranscription("""{"text":"Thank you."}"""))
    }

    @Test fun sanitizeRefined() {
        assertEquals("Hello.", TranscriptText.sanitizeRefined("  \"Hello.\" "))
        assertEquals("", TranscriptText.sanitizeRefined("EMPTY"))
    }

    @Test fun stripsThinkTags() {
        assertEquals("Hello", TranscriptText.stripThinkTags("<think>reasoning</think>\nHello"))
        assertEquals("", TranscriptText.stripThinkTags("<think>cut off before the end"))
        assertEquals("Hello <think>x</think>", TranscriptText.stripThinkTags("Hello <think>x</think>"))
    }

    @Test fun detectsExecutedInstruction() {
        val raw = "write a message to John saying I'm running late"
        assertTrue(TranscriptText.appearsToHaveExecutedInstruction(raw, "Sure! Here's a message: Hi John, I'm running late."))
        assertFalse(TranscriptText.appearsToHaveExecutedInstruction(raw, "Write a message to John saying I'm running late."))
    }

    @Test fun detectsExecutedSpanishInstruction() {
        val raw = "escribe un correo a Marta diciendo que llego tarde"
        assertTrue(TranscriptText.appearsToHaveExecutedInstruction(raw, "Claro, aquí tienes: Hola Marta, llegaré tarde."))
        assertFalse(TranscriptText.appearsToHaveExecutedInstruction(raw, "Escribe un correo a Marta diciendo que llego tarde."))
    }

    @Test fun spokenClaroAfterAFillerIsNotAnAnswer() {
        val raw = "eh claro que te mando un mensaje luego"
        assertFalse(TranscriptText.appearsToHaveExecutedInstruction(raw, "Claro que te mando un mensaje luego."))
        assertFalse(TranscriptText.appearsToHaveExecutedInstruction("bueno claro dile a tu madre que voy", "Claro, dile a tu madre que voy."))
    }

    @Test fun plainDictationNeverFlagged() {
        assertFalse(TranscriptText.appearsToHaveExecutedInstruction("see you on Thursday", "See you on Wednesday."))
    }

    @Test fun promptEcho() {
        assertTrue(TranscriptText.isPromptEcho("Groq, FreeFlow.", "Groq, FreeFlow"))
        assertFalse(TranscriptText.isPromptEcho("I talked about Groq", "Groq, FreeFlow"))
        assertFalse(TranscriptText.isPromptEcho("something", ""))
    }

    @Test fun wordCount() {
        assertEquals(4, TranscriptText.wordCount("Hola, ¿qué tal estás?"))
        assertEquals(0, TranscriptText.wordCount("  ... "))
    }
}
