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

    @Test fun sitsAboveKeyboardOnPreferredSide() {
        val (cx, cy) = BubbleLayout.center(keyboard, screen, reach = 40, margin = 10, lift = 150, right = true, rtl = false)
        assertEquals(1080 - 10 - 40, cx)
        assertEquals(1500 - 150 - 40, cy)
        val (lx, _) = BubbleLayout.center(keyboard, screen, 40, 10, 150, right = false, rtl = false)
        assertEquals(50, lx)
    }

    @Test fun slidingKeyboardIsPlacedWhereItWillRest() {
        val rest = Box(0, 1560, 1080, 2400)
        assertEquals(rest, BubbleLayout.atRest(Box(0, 2370, 1080, 3210), 2400))
        assertEquals(rest, BubbleLayout.atRest(rest, 2400))
        val floating = Box(100, 1200, 700, 1700)
        assertEquals(floating, BubbleLayout.atRest(floating, Int.MAX_VALUE))
    }

    @Test fun followsFloatingKeyboardCorner() {
        val floating = Box(100, 1200, 700, 1700)
        val (cx, cy) = BubbleLayout.center(floating, screen, 40, 10, 150, right = true, rtl = false)
        assertEquals(700 - 10 - 40, cx)
        assertEquals(1200 - 150 - 40, cy)
    }

    @Test fun floatingKeyboardAtTopGoesBelowIt() {
        val top = Box(100, 90, 700, 600)
        val (_, cy) = BubbleLayout.center(top, screen, 40, 10, 150, right = true, rtl = false)
        assertEquals(600 + 10 + 40, cy)
    }

    @Test fun tightLiftWhenLittleRoom() {
        val tall = Box(0, 200, 1080, 2340) // tall but not "fullscreen" in width terms below
        val narrow = Box(0, 200, 700, 2340)
        assertFalse(BubbleLayout.isFullscreenIme(narrow, screen))
        val (_, cy) = BubbleLayout.center(narrow, screen, 40, 10, 150, right = true, rtl = false)
        assertEquals(200 - 10 - 40, cy)
        assertTrue(BubbleLayout.isFullscreenIme(tall, screen))
    }

    @Test fun fullscreenExtractImeAvoidsActionButton() {
        val land = Box(0, 0, 2340, 1080)
        val extract = Box(0, 0, 2340, 1080)
        val (cx, cy) = BubbleLayout.center(extract, land, 40, 10, 150, right = true, rtl = false)
        assertEquals(50, cx) // leading edge, away from "Done"
        assertEquals(280, cy) // under the first lines of the text, above the keys
        val (rx, _) = BubbleLayout.center(extract, land, 40, 10, 150, right = false, rtl = true)
        assertEquals(2340 - 50, rx)
    }

    @Test fun neverLeavesTheScreen() {
        val offscreen = Box(-200, 2300, 900, 2600)
        val (cx, cy) = BubbleLayout.center(offscreen, screen, 40, 10, 0, right = false, rtl = false)
        assertTrue(cx >= screen.left + 40)
        assertTrue(cy <= screen.bottom - 40 && cy >= screen.top + 40)
    }

    @Test fun liftAfterDrag() {
        assertEquals(50, BubbleLayout.liftAfterDrag(kbTop = 1500, reach = 40, centerY = 1360, density = 2f))
        assertEquals(0, BubbleLayout.liftAfterDrag(1500, 40, 1600, 2f)) // dropped onto the keyboard
        assertEquals(BubbleLayout.MAX_LIFT_DP, BubbleLayout.liftAfterDrag(1500, 40, -5000, 2f))
    }
}
