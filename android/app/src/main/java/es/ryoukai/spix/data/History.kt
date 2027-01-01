package es.ryoukai.spix.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Last N dictations, kept locally only (never uploaded). Small JSON file, capped. */
class History(context: Context) {
    private val file = File(context.applicationContext.filesDir, "history.json")

    /** @property raw what Whisper heard, if the cleanup changed it. */
    data class Item(val time: Long, val text: String, val refinedBy: String?, val raw: String? = null)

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
                Item(o.optLong("t"), o.optString("text"), o.optString("model").ifEmpty { null }, o.optString("raw").ifEmpty { null })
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
            arr.put(JSONObject().put("t", it.time).put("text", it.text).put("model", it.refinedBy ?: "").put("raw", it.raw)) // null adds nothing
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
