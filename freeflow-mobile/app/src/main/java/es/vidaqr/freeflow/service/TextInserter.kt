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
 * dictation can never land in a field the user already left). Order: type it like a keyboard (Android 13+),
 * SET_TEXT (keeps the clipboard untouched, then verified), paste, clipboard.
 */
object TextInserter {

    enum class Result { INSERTED, PASTED, COPIED }

    /** Apps that apply SET_TEXT on their next frame (e.g. Compose) need a moment before we can verify. */
    private const val VERIFY_DELAY_MS = 250L

    fun insert(service: AccessibilityService, handler: Handler, text: String, preferPaste: Boolean, done: (Result) -> Unit) {
        if (!preferPaste && type(service, text)) {
            done(Result.INSERTED)
            return
        }
        val node = focusedTextField(service)
        if (node == null) {
            // Web pages expose no node to paste into, so typing is the only way there.
            if (preferPaste && type(service, text)) {
                done(Result.INSERTED)
                return
            }
            copy(service, text)
            done(Result.COPIED)
            return
        }
        val existing = textOf(node)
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
                // A fresh findFocus, never node.refresh(): looking a node up by id makes the system forward every
                // text, scroll and click event of every app to this process until the service restarts.
                handler.postDelayed({
                    val current = focusedTextField(service)
                    val unchanged = current != null && current == node && textOf(current) == existing
                    val result = if (unchanged) paste(service, current!!, span) else Result.INSERTED
                    current?.recycleCompat()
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

    /**
     * Commits [text] at the cursor through the accessibility input connection, as a keyboard would: it replaces the
     * selection and leaves the rest of the field (mentions, formatting) and the clipboard alone.
     * @return false when no field is connected, so the caller can use the node actions.
     */
    private fun type(service: AccessibilityService, text: String): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        val im = service.inputMethod ?: return false
        val ic = im.currentInputConnection ?: return false
        val field = im.currentInputEditorInfo ?: return false
        if (!im.currentInputStarted || InputTypes.isPassword(field.inputType)) return false
        val around = ic.getSurroundingText(4, 1, 0) ?: return false // the app didn't answer
        val s = around.text
        val from = minOf(around.selectionStart, around.selectionEnd).coerceIn(0, s.length)
        val to = maxOf(around.selectionStart, around.selectionEnd).coerceIn(0, s.length)
        ic.commitText(TextMerge.fit(text, s.subSequence(0, from), s.subSequence(to, s.length)), 1, null)
        return true
    }

    /** The input-focused node if it's an editable, non-password field; caller recycles. */
    fun focusedTextField(service: AccessibilityService): AccessibilityNodeInfo? {
        val node = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return null
        if (node.isEditable && !isPassword(node)) return node
        node.recycleCompat()
        return null
    }

    fun isPassword(node: AccessibilityNodeInfo): Boolean = node.isPassword || InputTypes.isPassword(node.inputType)

    private fun textOf(node: AccessibilityNodeInfo): String =
        if (node.isShowingHintText) "" else node.text?.toString().orEmpty()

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
