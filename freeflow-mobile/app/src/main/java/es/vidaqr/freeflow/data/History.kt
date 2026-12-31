package es.vidaqr.freeflow.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Last N dictations, kept locally only (never uploaded). Small JSON file, capped. */
class History(context: Context) {
    private val file = File(context.applicationContext.filesDir, "history.json")

    data class Item(
        val time: Long,
        val raw: String,
        val text: String,
        val refinedBy: String?,
        val audioMs: Long,
    )

    fun add(item: Item) = synchronized(LOCK) {
        val items = load().toMutableList() // reentrant
        items.add(0, item)
        save(items.take(MAX))
    }

    fun load(): List<Item> = synchronized(LOCK) {
        if (!file.exists()) return emptyList()
        runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Item(
                    time = o.optLong("t"),
                    raw = o.optString("raw"),
                    text = o.optString("text"),
                    refinedBy = o.optString("model").ifEmpty { null },
                    audioMs = o.optLong("ms"),
                )
            }
        }.getOrElse { emptyList() }
    }

    fun clear() = synchronized(LOCK) {
        file.delete()
        Unit
    }

    private fun save(items: List<Item>) {
        val arr = JSONArray()
        items.forEach {
            arr.put(
                JSONObject().put("t", it.time).put("raw", it.raw).put("text", it.text)
                    .put("model", it.refinedBy ?: "").put("ms", it.audioMs)
            )
        }
        val tmp = File(file.parentFile, "history.json.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file)
    }

    companion object {
        const val MAX = 50
        private val LOCK = Any() // process-wide: every caller builds its own History instance
    }
}
