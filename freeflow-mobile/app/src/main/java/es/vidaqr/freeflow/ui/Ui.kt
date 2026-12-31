package es.vidaqr.freeflow.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.view.View
import android.view.WindowInsets
import android.widget.Toast
import es.vidaqr.freeflow.R
import es.vidaqr.freeflow.service.FlowAccessibilityService
import java.util.Locale

/**
 * Edge-to-edge (enforced on targetSdk 35+): the fixed [header] is padded by the status bar, so its colour runs
 * behind the clock; the root takes the sides, the navigation bar and the keyboard.
 */
fun Activity.applySystemInsets(root: View, header: View) {
    val headerTop = header.paddingTop
    root.setOnApplyWindowInsetsListener { v, insets ->
        val (l, t, r, b) = if (Build.VERSION.SDK_INT >= 30) {
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
            listOf(i.left, i.top, i.right, i.bottom)
        } else {
            @Suppress("DEPRECATION")
            listOf(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
        }
        v.setPadding(l, 0, r, b)
        header.setPadding(header.paddingLeft, headerTop + t, header.paddingRight, header.paddingBottom)
        insets
    }
    if (Build.VERSION.SDK_INT >= 35) {
        // Edge-to-edge is already enforced by the platform.
    } else if (Build.VERSION.SDK_INT >= 30) {
        @Suppress("DEPRECATION")
        window.setDecorFitsSystemWindows(false)
    } else {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }
}

fun isAccessibilityServiceEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        ?: return false
    val me = ComponentName(context, FlowAccessibilityService::class.java)
    val splitter = TextUtils.SimpleStringSplitter(':').apply { setString(enabled) }
    return splitter.any { ComponentName.unflattenFromString(it) == me }
}

fun formatCount(n: Long): String = when {
    n >= 1_000_000 -> String.format(Locale.getDefault(), "%.1fM", n / 1_000_000.0)
    n >= 10_000 -> String.format(Locale.getDefault(), "%.1fk", n / 1000.0)
    else -> "%,d".format(n).replace(',', '.')
}

fun formatMinutes(min: Double): String = when {
    min < 1 -> "${(min * 60).toInt()} s"
    min < 60 -> "${min.toInt()} min"
    else -> String.format(Locale.getDefault(), "%.1f h", min / 60)
}

/**
 * Prominent disclosure before sending the user to the accessibility settings (Play policy and plain honesty:
 * say what the service can see before asking for it).
 */
fun Activity.showAccessibilityDisclosure() {
    AlertDialog.Builder(this)
        .setTitle(R.string.disclosure_title)
        .setMessage(R.string.disclosure_body)
        .setPositiveButton(R.string.disclosure_accept) { _, _ ->
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(this, "Busca «${getString(R.string.a11y_label)}» y actívala", Toast.LENGTH_LONG).show()
        }
        .setNegativeButton(R.string.cancel, null)
        .show()
}

/** Spoken state ("done"/"pending") for TalkBack on Android 11+; older versions just read the labels. */
fun View.stateDescriptionCompat(state: String) {
    if (Build.VERSION.SDK_INT >= 30) stateDescription = state
}
