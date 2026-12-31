package es.vidaqr.freeflow.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLevelTest {
    private val step = 0.05f

    /** What it says after hearing [amplitude] for [seconds]. */
    private fun VoiceLevel.hear(amplitude: Int, seconds: Float): Float {
        var last = 0f
        repeat((seconds / step).toInt()) { last = next(amplitude, step) }
        return last
    }

    /** Syllables of [peak] with gaps of [noise]. Returns the highest and the lowest of the last second. */
    private fun VoiceLevel.speech(peak: Int, noise: Int, seconds: Float): Pair<Float, Float> {
        val heard = (0 until (seconds / step).toInt()).map { next(if (it % 6 < 3) peak else noise, step) }.takeLast(20)
        return heard.max() to heard.min()
    }

    @Test fun silenceIsZero() {
        for (noise in listOf(0, 40, 120, 400)) assertEquals("$noise", 0f, VoiceLevel().apply { hear(noise, 2f) }.hear(noise, 3f), 0f)
    }

    @Test fun aNormalVoiceMovesItAndGapsBringItBack() {
        val (high, low) = VoiceLevel().apply { hear(120, 1f) }.speech(2500, 120, 4f)
        assertTrue("$high", high in 0.5f..0.8f)
        assertEquals(0f, low, 0.05f)
    }

    @Test fun louderIsHigher() {
        val level = VoiceLevel().apply { hear(120, 1f) }
        val soft = level.speech(900, 120, 2f).first
        val normal = level.speech(2500, 120, 2f).first
        val loud = level.speech(12000, 120, 2f).first
        assertTrue("$soft $normal $loud", soft > 0.15f && normal > soft + 0.1f && loud > normal + 0.2f)
        val after = level.speech(2500, 120, 1f).first
        assertTrue("after a shout, $after", after in 0.3f..0.7f)
    }

    /** Some phones give a much weaker signal, and so does a whisper. */
    @Test fun adaptsToAWeakSignal() {
        val high = VoiceLevel().apply { hear(40, 1f) }.speech(500, 40, 8f).first
        assertTrue("$high", high > 0.3f)
    }

    @Test fun aNoisyPlaceIsNotAVoice() {
        val level = VoiceLevel()
        assertTrue(level.hear(900, 12f) < 0.35f)
        val high = level.speech(9000, 900, 3f).first
        assertTrue("$high", high > 0.4f)
    }

    @Test fun staysInRange() {
        val level = VoiceLevel()
        for (a in listOf(0, 32767, -1, 0, 5, 32767, 200)) assertTrue(level.next(a, step) in 0f..1f)
    }
}
