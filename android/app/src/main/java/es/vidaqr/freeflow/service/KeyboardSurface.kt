package es.vidaqr.freeflow.service

import android.accessibilityservice.AccessibilityService
import android.annotation.TargetApi
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.view.Surface
import android.view.SurfaceControl

/**
 * Pictures hung from the keyboard's own window (Android 14+), so they slide in and out with the keyboard, frame by
 * frame. They take no touches and have no accessibility: a transparent window at the same place does that.
 *
 * What is attached is an empty holder with the pictures in layers inside. Android keeps hold of everything a service
 * attaches until the service stops, even after it is detached, so there is one holder for good and the pictures come
 * and go. With a new one each time, the system would end up running out of layers.
 *
 * What moves and what doesn't are different pictures, and the screen puts them together, so each frame only paints the
 * part that moves.
 */
@TargetApi(34)
internal class KeyboardSurface(private val service: AccessibilityService) {
    private val holder = SurfaceControl.Builder().setName("Spix").build()
    private val layers = arrayOfNulls<Layer>(BubbleView.PARTS)

    private var all = 1f

    /** Null while it hangs from nothing. */
    var windowId: Int? = null
        private set

    /** To be repeated each time the keyboard comes back: when it closes, Android destroys what this hung from. */
    fun attach(windowId: Int) {
        this.windowId = windowId
        SurfaceControl.Transaction().use { it.setLayer(holder, 1).setVisibility(holder, all > 0f).setAlpha(holder, all).apply() }
        service.attachAccessibilityOverlayToWindow(windowId, holder)
    }

    fun detach() {
        if (windowId == null) return
        windowId = null
        SurfaceControl.Transaction().use { t ->
            for (l in layers) l?.let { t.reparent(it.control, null) }
            t.reparent(holder, null).apply()
        }
        for (i in layers.indices) {
            layers[i]?.release()
            layers[i] = null
        }
    }

    fun release() {
        detach()
        holder.release()
    }

    private class Layer(parent: SurfaceControl, val width: Int, val height: Int) {
        val control: SurfaceControl = SurfaceControl.Builder()
            .setName("Spix picture")
            .setParent(parent)
            .setBufferSize(width, height)
            .setFormat(PixelFormat.RGBA_8888)
            .build()
        val surface = Surface(control)
        var x = 0
        var y = 0
        var alpha = 1f

        fun release() {
            surface.release()
            control.release()
        }
    }

    /**
     * Puts a picture at [x], [y], measured from the corner of the keyboard's window. [width] and [height] are those of
     * the picture, which is shown [scale] times as large. A new size gets a new layer, which replaces the old one once it
     * is painted; [alpha] is only for that one. False if the system doesn't let it draw.
     */
    fun show(part: Int, x: Int, y: Int, width: Int, height: Int, scale: Int, alpha: Float, paint: (Canvas) -> Unit): Boolean {
        val old = layers[part]
        if (old != null && old.width == width && old.height == height) {
            if (x != old.x || y != old.y) SurfaceControl.Transaction().use { it.setPosition(old.control, x.toFloat(), y.toFloat()).apply() }
            old.x = x
            old.y = y
            return true
        }
        val new = Layer(holder, width, height)
        new.x = x
        new.y = y
        new.alpha = alpha
        layers[part] = new
        val drawn = draw(part, paint)
        SurfaceControl.Transaction().use {
            it.setPosition(new.control, x.toFloat(), y.toFloat()).setScale(new.control, scale.toFloat(), scale.toFloat())
                .setAlpha(new.control, alpha)
                .setLayer(new.control, part).setVisibility(new.control, true)
            if (old != null) it.reparent(old.control, null)
            it.apply()
        }
        old?.release()
        return drawn
    }

    fun hide(part: Int) {
        val old = layers[part] ?: return
        layers[part] = null
        SurfaceControl.Transaction().use { it.reparent(old.control, null).apply() }
        old.release()
    }

    /** Fades one picture. */
    fun alpha(part: Int, alpha: Float) {
        val layer = layers[part] ?: return
        if (layer.alpha == alpha) return
        layer.alpha = alpha
        SurfaceControl.Transaction().use { it.setAlpha(layer.control, alpha).apply() }
    }

    /** Fades everything. */
    fun alpha(alpha: Float) {
        if (all == alpha) return
        all = alpha
        SurfaceControl.Transaction().use { it.setAlpha(holder, alpha).setVisibility(holder, alpha > 0f).apply() }
    }

    fun draw(part: Int, paint: (Canvas) -> Unit): Boolean {
        val surface = layers[part]?.surface ?: return false
        return try {
            val canvas = surface.lockCanvas(null)
            try {
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                paint(canvas)
            } finally {
                surface.unlockCanvasAndPost(canvas)
            }
            true
        } catch (e: Exception) {
            false // the system has already taken the surface away
        }
    }
}
