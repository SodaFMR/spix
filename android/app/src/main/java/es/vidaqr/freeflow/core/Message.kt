package es.vidaqr.freeflow.core

import android.content.Context

/**
 * A text for the user, as a string resource and its argument (which can be another message). The code below the
 * screens returns these, so it needs no Context and its tests run on the JVM.
 */
data class Message(val id: Int, val arg: Any? = null) {
    fun text(context: Context): String = when (arg) {
        null -> context.getString(id)
        is Message -> context.getString(id, arg.text(context))
        else -> context.getString(id, arg)
    }
}
