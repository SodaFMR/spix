package es.ryoukai.spix.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.View
import android.view.WindowInsets
import android.widget.Toast
import es.ryoukai.spix.R
import es.ryoukai.spix.core.Brand
import es.ryoukai.spix.data.Settings as AppSettings
import es.ryoukai.spix.service.SpixAccessibilityService
import java.util.Locale

/**
 * Edge-to-edge (enforced on targetSdk 35+): the fixed [header] is padded by the status bar; the root takes the sides, the navigation bar and the keyboard.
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
    val me = ComponentName(context, SpixAccessibilityService::class.java)
    val splitter = TextUtils.SimpleStringSplitter(':').apply { setString(enabled) }
    return splitter.any { ComponentName.unflattenFromString(it) == me }
}

/**
 * Sends the person to the accessibility settings. The first time, after a prominent disclosure (Play policy and plain
 * honesty: say what the service can see before asking for it).
 */
fun Activity.turnOnAccessibility(settings: AppSettings) {
    if (settings.a11yStep != AppSettings.A11Y_NONE) return openAccessibilitySettings(settings)
    AlertDialog.Builder(this)
        .setTitle(R.string.disclosure_title)
        .setMessage(R.string.disclosure_body)
        .setPositiveButton(R.string.disclosure_accept) { _, _ -> openAccessibilitySettings(settings) }
        .setNegativeButton(R.string.cancel, null)
        .show()
}

private fun Activity.openAccessibilitySettings(settings: AppSettings) {
    val grey = unlockStep(this, settings) == 0 // Android greys the row out until the person allows it, and the first tap is what it needs
    // The last step of the guide stays put if it fails; the person can go back from it.
    if (settings.a11yStep != AppSettings.A11Y_DONE && settings.a11yStep != AppSettings.A11Y_INFO) settings.a11yStep = AppSettings.A11Y_TRIED
    val me = ComponentName(this, SpixAccessibilityService::class.java).flattenToString()
    // Android's own settings app scrolls to the row with this key and highlights it. Others ignore the extras.
    startActivity(
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .putExtra(ROW_KEY, me)
            .putExtra(":settings:show_fragment_args", Bundle().apply { putString(ROW_KEY, me) }),
    )
    val name = getString(R.string.a11y_label)
    val hint = serviceGroup()?.let { getString(if (grey) R.string.disclosure_next_in_grey else R.string.disclosure_next_in, getString(it), name) }
        ?: getString(if (grey) R.string.disclosure_next_grey else R.string.disclosure_next, name)
    Toast.makeText(this, hint, Toast.LENGTH_LONG).show()
}

/** The one chosen for this app, which Android 13 and later let differ from the phone's. Locale.getDefault() may be either. */
val Context.locale: Locale get() = resources.configuration.locales[0]

val brand = Brand.of(Build.MANUFACTURER, Build.BRAND)

/** Where this phone's accessibility settings keep the services of apps; null if they are in the first list, as in Android's own. */
fun serviceGroup(): Int? = when (brand) {
    Brand.SAMSUNG -> R.string.group_installed_apps
    Brand.XIAOMI, Brand.OPPO -> R.string.group_downloaded_apps
    Brand.HONOR -> R.string.group_installed_services
    else -> null
}

/** What to change so that this phone doesn't close Spix. */
fun careSteps(): Int = when (brand) {
    Brand.SAMSUNG -> R.array.care_samsung
    Brand.XIAOMI -> R.array.care_xiaomi
    Brand.HONOR -> R.array.care_honor
    Brand.OPPO -> R.array.care_oppo
    Brand.VIVO -> R.array.care_vivo
    else -> R.array.care_other
}

private const val ROW_KEY = ":settings:fragment_args_key"

fun Activity.openAppInfo() =
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

/**
 * Android 13+ blocks the accessibility service of an app installed from a file. The person has to try to turn it on,
 * be refused, and then choose "Allow restricted settings" in the app info page, which only offers it after the refusal.
 * An app can't read how far that has got, so this goes by where the install came from and by what the person did last.
 *
 * @return which of R.array.unlock_steps comes next (0, 1 or 2), or -1 if there is nothing to unlock.
 */
fun unlockStep(context: Context, settings: AppSettings): Int {
    if (Build.VERSION.SDK_INT < 33) return -1
    val source = runCatching { context.packageManager.getInstallSourceInfo(context.packageName).packageSource }
        .getOrDefault(PackageInstaller.PACKAGE_SOURCE_UNSPECIFIED)
    val fromFile = source == PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE || source == PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE
    return when (settings.a11yStep) {
        AppSettings.A11Y_DONE -> -1
        AppSettings.A11Y_NONE -> if (fromFile) 0 else -1
        AppSettings.A11Y_AGAIN -> 0
        AppSettings.A11Y_TRIED -> if (source == PackageInstaller.PACKAGE_SOURCE_STORE) -1 else 1
        else -> 2
    }
}

/** Spoken state ("done"/"pending") for TalkBack on Android 11+; older versions just read the labels. */
fun View.stateDescriptionCompat(state: String) {
    if (Build.VERSION.SDK_INT >= 30) stateDescription = state
}
