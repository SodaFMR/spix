package es.vidaqr.freeflow.ui

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.view.ContextThemeWrapper
import es.vidaqr.freeflow.core.Palette
import es.vidaqr.freeflow.data.Settings

/** The palette on screen: the one chosen in Settings, or [Palette.PHONE] if the resources can read the phone's own. */
fun paletteOf(context: Context, chosen: Int = Settings(context).palette): Int = chosen.takeIf { it in Palette.ALL } ?: phonePalette(context)

/**
 * Android 12 and later work out a palette from the wallpaper, and the resources read it directly. Phones without it have
 * a single colour, that of their maker's theme, and get the palette closest to it.
 */
private fun phonePalette(context: Context): Int {
    val theme = ContextThemeWrapper(context, android.R.style.Theme_DeviceDefault_Light)
    val colors = theme.obtainStyledAttributes(intArrayOf(android.R.attr.colorAccent))
    val accent = colors.getColor(0, 0)
    colors.recycle()
    if (Build.VERSION.SDK_INT >= 31) {
        val system = context.getColor(android.R.color.system_accent1_600)
        if (system !in UNTOUCHED || accent == system) return Palette.PHONE
    }
    return if (accent == 0) Palette.PHONE else Palette.nearest(accent)
}

/** Android's palette before anything is taken from the wallpaper (up to Android 14, and later). Some makers leave it so. */
private val UNTOUCHED = intArrayOf(0xFF00668B.toInt(), 0xFF475D92.toInt())

/** What makes the resources come from the folder of a palette. The rest of the configuration stays as it is. */
private fun configurationOf(palette: Int) = Configuration().apply {
    fontScale = 0f // not set; it starts as 1
    mcc = palette
}

/** A context whose colours are those of the palette on screen. */
fun Context.inPalette(palette: Int = paletteOf(this)): Context =
    if (palette == Palette.PHONE) this else createConfigurationContext(configurationOf(palette))

/** A screen in the colours chosen in Settings. */
abstract class PaletteActivity : Activity() {
    private var palette = Palette.PHONE

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        palette = paletteOf(base)
        if (palette != Palette.PHONE) applyOverrideConfiguration(configurationOf(palette))
    }

    override fun onResume() {
        super.onResume()
        if (paletteOf(this) != palette) recreate()
    }
}
