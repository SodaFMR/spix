package es.vidaqr.freeflow.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlowTest {
    /** Each colour is its own step, so the brightness of a pixel can be read back. */
    private val ramp = IntArray(Glow.STEPS + 1) { 0xFF shl 24 or it }

    private fun IntArray.light() = map { it and 0xFF }.average()

    @Test fun theButtonGrowsBrighterWithTheVoice() {
        val chip = ChipGlow(110, 54f, 3f, ramp)
        val light = listOf(0f, 0.25f, 0.5f, 0.75f, 1f).map { chip.listen(it, 1f); chip.pixels.light() }
        assertEquals(light.sorted(), light)
        assertTrue("$light", light.last() > light.first() * 1.8)
    }

    @Test fun theIconKeepsADarkCentre() {
        val chip = ChipGlow(110, 54f, 3f, ramp)
        chip.listen(1f, 0f)
        val centre = chip.pixels[55 * 110 + 55] and 0xFF
        assertTrue("$centre", centre < Glow.STEPS * 0.35)
    }

    @Test fun theButtonIsADisc() {
        val chip = ChipGlow(110, 54f, 3f, ramp)
        chip.rest(1f)
        assertEquals(0, chip.pixels[0])
        assertEquals(255, chip.pixels[55 * 110 + 55] ushr 24)
        val inside = chip.pixels.count { it ushr 24 == 255 }
        assertEquals(Math.PI * 54 * 54, inside.toDouble(), 250.0)
    }

    @Test fun theBarIsLitFromItsTop() {
        val w = 110
        val bar = barGlow(w, 300, 36f, 3f, ramp).toList()
        assertEquals("a round corner", 0, bar[0] ushr 24)
        assertEquals(255, bar[150 * w + 55] ushr 24)
        fun light(rows: IntRange) = rows.flatMap { bar.subList(it * w + 10, it * w + 100) }.map { it and 0xFF }.average()
        assertTrue(light(40..80) > light(220..260) * 1.2)
    }

    @Test fun theStripRisesWithTheVoiceAndCalmsDown() {
        val strip = StripGlow(640, 66, 1.5f, true, ramp)
        fun speak(voice: Float) = strip.run { repeat(40) { pass(0.05f, voice) }; paint(1f, 1f, voice, -1f); pixels.light() }
        val quiet = speak(0f)
        val normal = speak(0.5f)
        val loud = speak(1f)
        assertTrue("$quiet $normal $loud", normal > quiet * 1.4 && loud > normal * 1.2)
        assertEquals(quiet, speak(0f), 0.5)
    }

    /** The peaks start in the middle and take a moment to reach the sides. */
    @Test fun theVoiceRunsFromTheMiddleToTheSides() {
        val strip = StripGlow(640, 66, 1.5f, true, ramp)
        fun part(from: Int, to: Int) = (from until to).sumOf { x -> (10 until 50).sumOf { y -> strip.pixels[y * 640 + x] and 0xFF } }
        repeat(40) { strip.pass(0.05f, 0f) }
        strip.paint(0f, 1f, 0f, -1f)
        val quiet = part(270, 370)
        repeat(4) { strip.pass(0.05f, 1f) }
        strip.paint(0f, 1f, 1f, -1f)
        val middle = part(270, 370)
        assertTrue("$quiet $middle", middle > quiet * 2)
        assertTrue("${part(60, 160)} $middle", part(60, 160) < middle / 4)
        repeat(12) { strip.pass(0.05f, 1f) }
        strip.paint(0f, 1f, 1f, -1f)
        assertTrue("${part(60, 160)} $middle", part(60, 160) > middle / 3)
    }

    @Test fun aFloatingStripHasRoundEnds() {
        val strip = StripGlow(320, 72, 1.5f, false, ramp)
        strip.paint(0f, 1f, 0f, -1f)
        for (corner in listOf(0, 319, 71 * 320, 72 * 320 - 1)) assertEquals(0, strip.pixels[corner] ushr 24)
        assertEquals(255, strip.pixels[36 * 320 + 160] ushr 24)
    }

    @Test fun paintsAnySize() {
        for (density in listOf(0.75f, 1f, 1.5f, 2.625f, 3.5f, 4f)) {
            ChipGlow((40 * density).toInt(), 18 * density, density, ramp).run { rest(0f); listen(1f, 9f); work(0.5f) }
            StripGlow((60 * density).toInt(), (44 * density).toInt(), density, true, ramp).run { pass(3f, 1f); paint(2f, 0.5f, 1f, 0.5f) }
        }
    }
}
