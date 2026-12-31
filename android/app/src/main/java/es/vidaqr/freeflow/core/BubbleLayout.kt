package es.vidaqr.freeflow.core

import kotlin.math.roundToInt

/** Plain integer rectangle so the bubble geometry stays JVM-testable (android.graphics.Rect is a stub there). */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    operator fun contains(o: Box): Boolean = o.left >= left && o.top >= top && o.right <= right && o.bottom <= bottom
    fun grow(by: Int) = Box(left - by, top - by, right + by, bottom + by)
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
        var apps = false
        for (w in windows) {
            if (w.type == TYPE_INPUT_METHOD) {
                // Some IMEs keep an empty window around while hidden.
                if (w.bounds.height <= 0) continue
                return if (cover != null && cover.intersects(w.bounds)) Ime.Covered else Ime.Visible(w.bounds)
            }
            if (w.type == TYPE_APPLICATION) apps = true
            // Accessibility/magnification overlays (ours, screen dimmers) never take focus from the keyboard.
            if ((w.focused || w.active) && (w.type == TYPE_SYSTEM || w.type == TYPE_APPLICATION)) cover = w.bounds
        }
        // Recent Android versions list nothing but the shade or the lock screen while it is up: the app and its
        // keyboard are behind it and come back with it.
        return if (cover != null && !apps) Ime.Covered else Ime.None
    }
}

/** Bubble placement relative to the keyboard. All values in px unless noted; the places are the bubble's centre. */
object BubbleLayout {

    /**
     * Gboard's top row and the microphone at its right end, for when Gboard can't be asked. The row grows with the
     * keyboard, whose height is a setting: 132 of 1008 px on one phone and 147 of 1120 on another, both at density 3.
     */
    private const val ROW = 0.1313f
    private const val ROW_MIN_DP = 40
    private const val ROW_MAX_DP = 49
    private const val MIC_FROM_RIGHT_DP = 23
    private const val KEY_MIN_DP = 20
    /** In landscape they get wide. */
    private const val KEY_WIDTH_DP = 120
    private const val KEY_HEIGHT_DP = 80

    private fun rowHeight(kb: Box, density: Float) = (kb.height * ROW).coerceIn(ROW_MIN_DP * density, ROW_MAX_DP * density).roundToInt()

    /** What the description of a keyboard's microphone has in it. Some keyboards are only in English. */
    fun voiceWords(language: String): List<String> = listOfNotNull(
        when (language) {
            "es", "gl", "pt" -> "voz"
            "ca" -> "veu"
            "fr", "it" -> "vocal"
            "de" -> "sprach"
            "eu" -> "ahots"
            else -> null
        },
        "voice",
        "mic",
    )

    /** The size of a key or of a toolbar's button, and not one that is out of sight at the end of a toolbar. */
    fun isKey(box: Box, kb: Box, density: Float): Boolean {
        return box.width.toFloat() in KEY_MIN_DP * density..KEY_WIDTH_DP * density && box.height <= KEY_HEIGHT_DP * density &&
            box.left >= kb.left && box.right <= kb.right && (box.top + box.bottom) / 2 in kb.top..kb.bottom
    }

    /** Landscape "extract" IMEs cover nearly the whole screen with their own text box and keys. Others just take up three quarters of it. */
    fun isFullscreenIme(kb: Box, usable: Box): Boolean =
        usable.height > 0 && kb.height >= usable.height * 0.85f && kb.width >= usable.width * 0.8f

    /** Where a keyboard that is sliding in or out (its box hangs below the screen) sits once it stops. */
    fun atRest(kb: Box, screenBottom: Int): Box {
        val over = (kb.bottom - screenBottom).coerceAtLeast(0)
        return if (over == 0) kb else kb.copy(top = kb.top - over, bottom = kb.bottom - over)
    }

    /** On top of the keyboard's own microphone. [radius] is the circle's: the glow may run off the screen. */
    fun onMicrophone(kb: Box, usable: Box, radius: Int, density: Float): Pair<Int, Int> = inside(
        usable, radius, radius,
        minOf(kb.right, usable.right) - (MIC_FROM_RIGHT_DP * density).roundToInt(),
        kb.top + rowHeight(kb, density) / 2,
    )

    /**
     * Where the person dropped it.
     * @param reach room kept between the bubble and the top of the screen.
     * @param x place across the screen, 0 (left) to 1 (right).
     * @param lift gap between the bubble's ring and the top of the keyboard; negative over the keys.
     */
    fun free(kb: Box, usable: Box, reach: Int, radius: Int, x: Float, lift: Int): Pair<Int, Int> =
        inside(usable, reach, radius, usable.left + (x * usable.width).roundToInt(), kb.top - lift - reach)

    /**
     * A fullscreen keyboard has no edge to sit on: the side opposite the extract view's action button (Done/Send), a
     * quarter of the way down. The text starts in the top corner, and the keys take the lower half or more.
     */
    fun overExtract(usable: Box, reach: Int, margin: Int, rtl: Boolean): Pair<Int, Int> = inside(
        usable, reach, reach,
        if (rtl) usable.right - margin - reach else usable.left + margin + reach,
        usable.top + usable.height * 26 / 100,
    )

    /** Gboard's own voice strip: the keyboard's whole top row. */
    fun dockedStrip(kb: Box, density: Float): Box = kb.copy(bottom = kb.top + rowHeight(kb, density))

    /**
     * Away from the keyboard the strip floats, with the tick where the idle button was, so a second tap at the same
     * place finishes, and at least [margin] from the sides of the screen. It reaches towards the side of the screen with more room.
     */
    fun floatingStrip(usable: Box, cx: Int, cy: Int, width: Int, height: Int, margin: Int): Box {
        val w = width.coerceAtMost(usable.width - 2 * margin)
        val left = (if (tickOnRight(usable, cx)) cx + height / 2 - w else cx - height / 2)
            .coerceIn(usable.left + margin, usable.right - margin - w)
        val top = (cy - height / 2).coerceIn(usable.top, (usable.bottom - height).coerceAtLeast(usable.top))
        return Box(left, top, left + w, top + height)
    }

    /** Room for the button, which stays where it is, and for the cross at [apart] from it, towards the middle of the screen. */
    fun withCross(usable: Box, cx: Int, cy: Int, side: Int, apart: Int): Box {
        val left = cx - side / 2 - if (tickOnRight(usable, cx)) apart else 0
        return Box(left, cy - side / 2, left + side + apart, cy - side / 2 + side)
    }

    /** What finishes goes at the right, and what discards at the left, unless the button is on the left half of the screen. */
    fun tickOnRight(usable: Box, cx: Int): Boolean = cx > (usable.left + usable.right) / 2

    private fun inside(usable: Box, top: Int, side: Int, x: Int, y: Int): Pair<Int, Int> {
        val minX = usable.left + side
        val minY = usable.top + top
        return x.coerceIn(minX, (usable.right - side).coerceAtLeast(minX)) to
            y.coerceIn(minY, (usable.bottom - side).coerceAtLeast(minY))
    }

    /** What to remember after a drag ends with the bubble centred at [centerX]. */
    fun xAfterDrag(usable: Box, centerX: Int): Float = (centerX - usable.left) / usable.width.coerceAtLeast(1).toFloat()

    /** Lift (dp) to remember after a drag ends with the bubble centred at [centerY]. */
    fun liftAfterDrag(kbTop: Int, reach: Int, centerY: Int, density: Float): Int =
        ((kbTop - reach - centerY) / density).roundToInt()
}
