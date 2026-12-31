package es.vidaqr.freeflow.service

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.view.accessibility.AccessibilityNodeInfo
import es.vidaqr.freeflow.core.InputTypes
import es.vidaqr.freeflow.core.TextMerge

/**
 * Puts the dictated text into whatever field has input focus *now* (no node is held while Groq works, so a
 * dictation can never land in a field the user already left). Order: SET_TEXT (keeps the clipboard untouched,
 * then verified), paste, clipboard.
 */
object TextInserter {

    enum class Result { INSERTED, PASTED, COPIED }

    /** Apps that apply SET_TEXT on their next frame (e.g. Compose) need a moment before we can verify. */
    private const val VERIFY_DELAY_MS = 250L

    fun insert(service: AccessibilityService, handler: Handler, text: String, preferPaste: Boolean, done: (Result) -> Unit) {
        val node = focusedTextField(service)
        if (node == null) {
            copy(service, text)
            done(Result.COPIED)
            return
        }
        val existing = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        val merged = TextMerge.insert(existing, node.textSelectionStart, node.textSelectionEnd, text)
        val span = merged.text.substring(merged.start, merged.cursor)

        if (!preferPaste && supports(node, AccessibilityNodeInfo.ACTION_SET_TEXT)) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, merged.text)
            }
            if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                val sel = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, merged.cursor)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, merged.cursor)
                }
                node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
                // Some apps report success and ignore the change. Only if the field is provably unchanged *and*
                // still focused do we paste; any change counts as landed (apps may reformat), so no duplicates.
                handler.postDelayed({
                    val refreshed = node.refresh()
                    val now = if (!refreshed) null else if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
                    val result = when {
                        now == null || now != existing -> Result.INSERTED
                        else -> {
                            val current = focusedTextField(service)
                            val sameField = current != null && current == node
                            current?.recycleCompat()
                            if (sameField) paste(service, node, span) else copy(service, text).let { Result.COPIED }
                        }
                    }
                    node.recycleCompat()
                    done(result)
                }, VERIFY_DELAY_MS)
                return
            }
        }
        val result = paste(service, node, span)
        node.recycleCompat()
        done(result)
    }

    /** The input-focused node if it's an editable, non-password field; caller recycles. */
    fun focusedTextField(service: AccessibilityService): AccessibilityNodeInfo? {
        val node = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return null
        if (node.isEditable && !isPassword(node)) return node
        node.recycleCompat()
        return null
    }

    fun isPassword(node: AccessibilityNodeInfo): Boolean = node.isPassword || InputTypes.isPassword(node.inputType)

    private fun paste(service: AccessibilityService, node: AccessibilityNodeInfo, span: String): Result {
        copy(service, span)
        return if (node.performAction(AccessibilityNodeInfo.ACTION_PASTE)) Result.PASTED else Result.COPIED
    }

    fun copy(service: AccessibilityService, text: String) {
        val cm = service.getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(ClipData.newPlainText("FreeFlow", text.trim()))
    }

    private fun supports(node: AccessibilityNodeInfo, actionId: Int): Boolean =
        node.actionList.any { it.id == actionId }
}

/** Node pooling only exists before Android 13; recycling there avoids piling up native objects until GC. */
@Suppress("DEPRECATION")
fun AccessibilityNodeInfo.recycleCompat() {
    if (Build.VERSION.SDK_INT < 33) runCatching { recycle() }
}
