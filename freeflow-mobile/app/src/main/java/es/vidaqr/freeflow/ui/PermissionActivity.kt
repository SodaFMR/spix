package es.vidaqr.freeflow.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import es.vidaqr.freeflow.R

/**
 * Invisible trampoline: the accessibility service can't show a runtime-permission prompt itself. If the
 * permission is permanently denied, a small dialog explains it and offers the app's system settings page
 * instead of jumping there unannounced. Android reports a prompt closed with Back exactly like a permanent
 * denial, so "permanent" here means that the answer came without a prompt on screen.
 */
class PermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            finish()
            return
        }
        when {
            savedInstanceState == null -> {
                askedAt = SystemClock.elapsedRealtime()
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ)
            }
            // Recreated (rotation) while the "blocked" dialog was up: show it again instead of an invisible
            // window that swallows touches.
            savedInstanceState.getBoolean(KEY_BLOCKED) -> showBlocked()
            // Recreated while the system prompt was up: it delivers its result to this new instance.
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_BLOCKED, dialog?.isShowing == true)
    }

    override fun onDestroy() {
        // Dismiss without finishing: on rotation the new instance re-shows it.
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        when {
            granted -> {
                Toast.makeText(this, R.string.mic_ready, Toast.LENGTH_SHORT).show()
                finish()
            }
            grantResults.isNotEmpty() && SystemClock.elapsedRealtime() - askedAt < NO_PROMPT_MS -> showBlocked()
            else -> finish()
        }
    }

    /** Permanently denied: the only way back is the app's system settings page. */
    private var dialog: AlertDialog? = null
    private var askedAt = 0L

    private fun showBlocked() {
        dialog = AlertDialog.Builder(this)
            .setTitle(R.string.mic_blocked_title)
            .setMessage(R.string.mic_blocked_body)
            .setPositiveButton(R.string.action_open_settings) { _, _ ->
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            .setNegativeButton(R.string.cancel, null)
            .setOnDismissListener { finish() }
            .show()
    }

    companion object {
        private const val REQ = 1
        private const val KEY_BLOCKED = "blocked"
        /** A person needs longer than this to read and answer the system prompt. */
        const val NO_PROMPT_MS = 700L
    }
}
