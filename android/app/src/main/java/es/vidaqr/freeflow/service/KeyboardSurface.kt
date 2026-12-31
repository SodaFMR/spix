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
 * A picture hung from the keyboard's own window (Android 14+), so it slides in and out with the keyboard, frame by
 * frame. It takes no touches and has no accessibility: a transparent window at the same place does that.
 *
 * What is attached is an empty holder with the picture in a layer inside. Android keeps hold of everything a service
 * attaches until the service stops, even after it is detached, so there is one holder for good and the pictures come
 * and go. With a new one each time, the system would end up running out of layers.
 */
@TargetApi(34)
internal class KeyboardSurface(private val service: AccessibilityService) {
    private val holder = SurfaceControl.Builder().setName("Spix").build()
    private var layer: Layer? = null

    /** Null while it hangs from nothing. */
    var windowId: Int? = null
        private set

    /** To be repeated each time the keyboard comes back: when it closes, Android destroys what this hung from. */
    fun attach(windowId: Int) {
        this.windowId = windowId
        SurfaceControl.Transaction().use { it.setLayer(holder, 1).setVisibility(holder, true).apply() }
        service.attachAccessibilityOverlayToWindow(windowId, holder)
    }

    fun detach() {
        if (windowId == null) return
        windowId = null
        SurfaceControl.Transaction().use { t ->
            layer?.let { t.reparent(it.control, null) }
            t.reparent(holder, null).apply()
        }
        layer?.release()
        layer = null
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

        fun release() {
            surface.release()
            control.release()
        }
    }

    /**
     * Puts the picture at [x], [y], measured from the corner of the keyboard's window. A new size gets a new layer, which
     * replaces the old one once it is painted. False if the system doesn't let it draw.
     */
    fun show(x: Int, y: Int, width: Int, height: Int, paint: (Canvas) -> Unit): Boolean {
        val old = layer
        if (old != null && old.width == width && old.height == height) {
            if (x != old.x || y != old.y) SurfaceControl.Transaction().use { it.setPosition(old.control, x.toFloat(), y.toFloat()).apply() }
            old.x = x
            old.y = y
            return true
        }
        val new = Layer(holder, width, height)
        new.x = x
        new.y = y
        layer = new
        val drawn = draw(paint)
        SurfaceControl.Transaction().use {
            it.setPosition(new.control, x.toFloat(), y.toFloat()).setVisibility(new.control, true)
            if (old != null) it.reparent(old.control, null)
            it.apply()
        }
        old?.release()
        return drawn
    }

    fun draw(paint: (Canvas) -> Unit): Boolean {
        val surface = layer?.surface ?: return false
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
