package es.vidaqr.freeflow.core

import kotlin.math.roundToInt

/** Plain integer rectangle so the bubble geometry stays JVM-testable (android.graphics.Rect is a stub there). */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    fun intersects(o: Box): Boolean = left < o.right && o.left < right && top < o.bottom && o.top < bottom
}

/**
 * Where the keyboard is, from a z-ordered (topmost first) snapshot of the interactive windows.
 * Window type constants mirror android.view.accessibility.AccessibilityWindowInfo.
 */
object ImeWindows {
    const val TYPE_APPLICATION = 1
    const val TYPE_INPUT_METHOD = 2
    const val TYPE_SYSTEM = 3

    class Window(val type: Int, val bounds: Box, val focused: Boolean, val active: Boolean)

    sealed class Ime {
        /** No keyboard on screen. */
        object None : Ime()
        /** A keyboard exists but a focused system/app window sits on top of it (notification shade, lock screen). */
        object Covered : Ime()
        class Visible(val bounds: Box) : Ime()
    }

    fun find(windows: List<Window>): Ime {
        var cover: Box? = null
        for (w in windows) {
            if (w.type == TYPE_INPUT_METHOD) {
                // Some IMEs keep an empty window around while hidden.
                if (w.bounds.height <= 0) continue
                return if (cover != null && cover.intersects(w.bounds)) Ime.Covered else Ime.Visible(w.bounds)
            }
            // Accessibility/magnification overlays (ours, screen dimmers) never take focus from the keyboard.
            if ((w.focused || w.active) && (w.type == TYPE_SYSTEM || w.type == TYPE_APPLICATION)) cover = w.bounds
        }
        return Ime.None
    }
}

/** Bubble placement relative to the keyboard. All values in px; returns the bubble's centre. */
object BubbleLayout {

    /** Landscape "extract" IMEs cover nearly the whole screen with their own text box and keys. */
    fun isFullscreenIme(kb: Box, usable: Box): Boolean =
        usable.height > 0 && kb.height >= usable.height * 0.7f && kb.width >= usable.width * 0.8f

    /**
     * @param reach half the bubble's expanded size (circle radius + ring padding).
     * @param right user's preferred side.
     * @param rtl layout direction (fullscreen IMEs put their action button on the trailing side).
     */
    fun center(kb: Box, usable: Box, reach: Int, margin: Int, lift: Int, right: Boolean, rtl: Boolean): Pair<Int, Int> {
        val minX = usable.left + reach
        val maxX = (usable.right - reach).coerceAtLeast(minX)
        val minY = usable.top + reach
        val maxY = (usable.bottom - reach).coerceAtLeast(minY)
        if (isFullscreenIme(kb, usable)) {
            // No keyboard edge to sit on: top corner opposite the extract view's action button (Done/Send).
            val cx = if (rtl) usable.right - margin - reach else usable.left + margin + reach
            return cx.coerceIn(minX, maxX) to (usable.top + margin + reach).coerceIn(minY, maxY)
        }
        val cx = if (right) minOf(kb.right, usable.right) - margin - reach else maxOf(kb.left, usable.left) + margin + reach
        val above = kb.top - lift - reach
        val tight = kb.top - margin - reach
        val below = kb.bottom + margin + reach
        val cy = when {
            above >= minY -> above
            tight >= minY -> tight // floating keyboard near the top: hug it rather than overlap it
            below <= maxY -> below
            else -> minY
        }
        return cx.coerceIn(minX, maxX) to cy.coerceIn(minY, maxY)
    }

    /** Lift (dp) to remember after a drag ends with the bubble centred at [centerY]. */
    fun liftAfterDrag(kbTop: Int, reach: Int, centerY: Int, density: Float): Int =
        ((kbTop - reach - centerY) / density).roundToInt().coerceIn(0, MAX_LIFT_DP)

    const val MAX_LIFT_DP = 480
}
