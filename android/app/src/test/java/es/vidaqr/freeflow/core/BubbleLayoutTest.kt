package es.vidaqr.freeflow.core

import es.vidaqr.freeflow.core.ImeWindows.Ime
import es.vidaqr.freeflow.core.ImeWindows.TYPE_APPLICATION
import es.vidaqr.freeflow.core.ImeWindows.TYPE_INPUT_METHOD
import es.vidaqr.freeflow.core.ImeWindows.TYPE_SYSTEM
import es.vidaqr.freeflow.core.ImeWindows.Window
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleLayoutTest {
    private val screen = Box(0, 80, 1080, 2340) // portrait, status bar excluded
    private val keyboard = Box(0, 1500, 1080, 2340)
    private val app = Window(TYPE_APPLICATION, Box(0, 0, 1080, 2400), focused = true, active = true)
    private val statusBar = Window(TYPE_SYSTEM, Box(0, 0, 1080, 80), focused = false, active = false)
    private val navBar = Window(TYPE_SYSTEM, Box(0, 2340, 1080, 2400), focused = false, active = false)
    private val ime = Window(TYPE_INPUT_METHOD, keyboard, focused = false, active = false)

    @Test fun keyboardAboveFocusedApp() {
        val found = ImeWindows.find(listOf(statusBar, navBar, ime, app))
        assertTrue(found is Ime.Visible)
        assertEquals(keyboard, (found as Ime.Visible).bounds)
    }

    @Test fun noKeyboardOrEmptyKeyboard() {
        assertSame(Ime.None, ImeWindows.find(listOf(statusBar, app)))
        val hidden = Window(TYPE_INPUT_METHOD, Box(0, 2340, 1080, 2340), focused = false, active = false)
        assertSame(Ime.None, ImeWindows.find(listOf(hidden, app)))
    }

    @Test fun notificationShadeOrLockScreenCoversKeyboard() {
        val shade = Window(TYPE_SYSTEM, Box(0, 0, 1080, 2400), focused = true, active = true)
        assertSame(Ime.Covered, ImeWindows.find(listOf(shade, ime, app)))
    }

    @Test fun shadeListedAloneStillCoversKeyboard() {
        val shade = Window(TYPE_SYSTEM, Box(0, 0, 1080, 2400), focused = true, active = true)
        assertSame(Ime.Covered, ImeWindows.find(listOf(shade)))
        // In front of an app that shows no keyboard (power menu), the keyboard is closed.
        assertSame(Ime.None, ImeWindows.find(listOf(shade, app)))
        assertSame(Ime.None, ImeWindows.find(listOf(statusBar, navBar)))
    }

    @Test fun inlineReplyKeyboardAboveShadeIsVisible() {
        val shade = Window(TYPE_SYSTEM, Box(0, 0, 1080, 2400), focused = true, active = true)
        assertTrue(ImeWindows.find(listOf(ime, shade)) is Ime.Visible)
    }

    @Test fun unfocusedOverlaysDoNotCover() {
        val pip = Window(TYPE_APPLICATION, Box(600, 1400, 1000, 1700), focused = false, active = false)
        val dimmer = Window(4 /* accessibility overlay */, Box(0, 0, 1080, 2400), focused = true, active = true)
        assertTrue(ImeWindows.find(listOf(dimmer, pip, ime, app)) is Ime.Visible)
    }

    @Test fun focusedWindowElsewhereDoesNotCover() {
        val volume = Window(TYPE_SYSTEM, Box(900, 300, 1080, 1200), focused = false, active = true)
        assertTrue(ImeWindows.find(listOf(volume, ime, app)) is Ime.Visible)
    }

    /** Gboard at two keyboard heights, 1280 px wide at density 3. The microphone and the row were measured on the screen. */
    @Test fun coversTheKeyboardsOwnMicrophone() {
        val pixel = Box(0, 156, 1280, 2784)
        for ((top, mic, row) in listOf(Triple(1736, 1811, 1883), Triple(1848, 1914, 1980))) {
            val gboard = Box(0, top, 1280, 2856)
            val (cx, cy) = BubbleLayout.onMicrophone(gboard, pixel, radius = 54, density = 3f)
            assertEquals(1211, cx)
            assertEquals(mic.toFloat(), cy.toFloat(), 2f)
            assertEquals(row.toFloat(), BubbleLayout.dockedStrip(gboard, 3f).bottom.toFloat(), 1f)
        }
    }

    @Test fun largeBubbleOnTheMicrophoneStaysWhole() {
        val (cx, cy) = BubbleLayout.onMicrophone(keyboard, screen, radius = 84, density = 3f)
        assertEquals(1080 - 84, cx)
        assertEquals(1500 + 60, cy)
    }

    @Test fun microphoneOfAFloatingKeyboard() {
        val floating = Box(100, 1200, 700, 1700)
        assertEquals(700 - 46 to 1200 + 40, BubbleLayout.onMicrophone(floating, screen, 40, 2f))
    }

    @Test fun slidingKeyboardIsPlacedWhereItWillRest() {
        val rest = Box(0, 1560, 1080, 2400)
        assertEquals(rest, BubbleLayout.atRest(Box(0, 2370, 1080, 3210), 2400))
        assertEquals(rest, BubbleLayout.atRest(rest, 2400))
        val floating = Box(100, 1200, 700, 1700)
        assertEquals(floating, BubbleLayout.atRest(floating, Int.MAX_VALUE))
    }

    @Test fun freeBubbleStaysWhereItWasDropped() {
        for (spot in listOf(300 to 900, 700 to 1400, 540 to 1900, 1040 to 1550)) { // over the app and over the keys
            val x = BubbleLayout.xAfterDrag(screen, spot.first)
            val lift = BubbleLayout.liftAfterDrag(keyboard.top, 40, spot.second, 2f)
            assertEquals(spot, BubbleLayout.free(keyboard, screen, reach = 40, radius = 30, x = x, lift = lift * 2))
        }
    }

    @Test fun freeBubbleFollowsTheKeyboardsHeight() {
        val taller = keyboard.copy(top = 1300)
        val (_, before) = BubbleLayout.free(keyboard, screen, 40, 30, 1f, 150)
        val (_, after) = BubbleLayout.free(taller, screen, 40, 30, 1f, 150)
        assertEquals(1500 - 150 - 40, before)
        assertEquals(before - 200, after)
    }

    @Test fun freeBubbleNeverLeavesTheScreen() {
        val offscreen = Box(-200, 2300, 900, 2600)
        for (x in listOf(-1f, 0f, 1f, 2f)) for (lift in listOf(-5000, 0, 5000)) {
            val (cx, cy) = BubbleLayout.free(offscreen, screen, 40, 30, x, lift)
            assertTrue(cx >= screen.left + 30 && cx <= screen.right - 30)
            assertTrue(cy >= screen.top + 40 && cy <= screen.bottom - 30)
        }
    }

    @Test fun dockedStripTakesTheKeyboardsTopRow() {
        val floating = Box(100, 1200, 700, 1700)
        assertEquals(Box(100, 1200, 700, 1280), BubbleLayout.dockedStrip(floating, 2f))
    }

    @Test fun floatingStripHasTheTickWhereTheButtonWas() {
        for (cx in listOf(300, 800)) {
            val strip = BubbleLayout.floatingStrip(screen, cx, 1400, width = 600, height = 120, margin = 16)
            assertEquals(Box(strip.left, 1340, strip.left + 600, 1460), strip)
            val tick = if (BubbleLayout.tickOnRight(screen, cx)) strip.right - 60 else strip.left + 60
            assertEquals(cx, tick)
            assertTrue(strip in screen)
        }
    }

    @Test fun floatingStripStaysOnTheScreen() {
        for (cx in listOf(-50, 30, 540, 1060, 1200)) for (cy in listOf(0, 1000, 2400)) for (width in listOf(600, 5000)) {
            val strip = BubbleLayout.floatingStrip(screen, cx, cy, width, 120, 16)
            assertTrue("$cx $cy $width: $strip", strip in screen && strip.left >= 16 && strip.right <= 1080 - 16)
        }
    }

    @Test fun theButtonStaysWhereItIsWhenItGetsACross() {
        for (cx in listOf(300, 800)) {
            val box = BubbleLayout.withCross(screen, cx, 1400, side = 144, apart = 132)
            assertEquals(144 + 132, box.width)
            assertEquals(1400 - 72, box.top)
            // The cross goes towards the middle of the screen, so there is always room for it.
            assertEquals(cx, if (BubbleLayout.tickOnRight(screen, cx)) box.right - 72 else box.left + 72)
            assertTrue(box in screen)
        }
    }

    @Test fun boxContainsAndGrows() {
        assertTrue(keyboard in screen)
        assertFalse(screen in keyboard)
        assertFalse(Box(-3, 100, 50, 200) in screen)
        assertTrue(Box(-3, 100, 50, 200) in screen.grow(4))
    }

    @Test fun fullscreenExtractImeAvoidsActionButton() {
        val land = Box(0, 0, 2340, 1080)
        assertTrue(BubbleLayout.isFullscreenIme(land, land))
        val (cx, cy) = BubbleLayout.overExtract(land, 40, 10, rtl = false)
        assertEquals(50, cx) // leading edge, away from "Done"
        assertEquals(280, cy) // under the first lines of the text, above the keys
        assertEquals(2340 - 50, BubbleLayout.overExtract(land, 40, 10, rtl = true).first)
    }

    @Test fun narrowOrShortKeyboardIsNotFullscreen() {
        assertTrue(BubbleLayout.isFullscreenIme(Box(0, 200, 1080, 2340), screen))
        assertFalse(BubbleLayout.isFullscreenIme(Box(0, 200, 700, 2340), screen))
        assertFalse(BubbleLayout.isFullscreenIme(keyboard, screen))
        assertFalse(BubbleLayout.isFullscreenIme(Box(152, 447, 2856, 1280), Box(152, 152, 2856, 1280))) // tall keys in landscape
    }

    @Test fun aMicrophoneIsNamedInTheLanguageOfThePhone() {
        fun has(language: String, description: String) = BubbleLayout.voiceWords(language).any { description.contains(it, ignoreCase = true) }
        assertTrue(has("en", "Voice input"))
        assertTrue(has("es", "Entrada de voz"))
        assertTrue(has("es", "Micrófono"))
        assertTrue(has("fr", "Saisie vocale"))
        assertTrue(has("de", "Spracheingabe"))
        assertTrue(has("nl", "Voice typing"))
        assertFalse(has("es", "Ajustes"))
        val kb = Box(0, 1801, 1280, 2855)
        assertTrue(BubbleLayout.isKey(Box(242, 1801, 355, 1921), kb, 3f))
        assertTrue(BubbleLayout.isKey(Box(60, 2712, 204, 2855), kb, 3f)) // in the row of the navigation buttons
        assertFalse(BubbleLayout.isKey(Box(111, 1801, 511, 1921), kb, 3f)) // a suggestion
        assertTrue(BubbleLayout.isKey(Box(620, 1801, 865, 1921), kb, 3f)) // in landscape
        assertFalse(BubbleLayout.isKey(Box(1260, 1801, 1280, 1921), kb, 3f)) // cut by the end of a toolbar
        assertFalse(BubbleLayout.isKey(Box(1300, 1801, 1420, 1921), kb, 3f))
    }
}
