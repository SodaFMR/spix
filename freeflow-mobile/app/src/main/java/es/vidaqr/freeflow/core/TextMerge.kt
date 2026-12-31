package es.vidaqr.freeflow.core

/** Inserts dictated text at the cursor/selection with sensible spacing. Pure and unit-tested. */
object TextMerge {

    /** [start]..[cursor] is the inserted span (including smart spaces) inside [text]. */
    data class Result(val text: String, val start: Int, val cursor: Int)

    private const val NO_SPACE_BEFORE = ".,;:!?)]}…%»"
    private const val NO_SPACE_AFTER = "([{¿¡«/@#"

    fun insert(existing: String, selStart: Int, selEnd: Int, dictated: String, smartSpacing: Boolean = true): Result {
        val len = existing.length
        // Unknown selection (-1) means "append at the end".
        var start = if (selStart in 0..len) selStart else len
        var end = if (selEnd in 0..len) selEnd else start
        if (start > end) start = end.also { end = start }

        val before = existing.substring(0, start)
        val after = existing.substring(end)
        var insert = dictated.trim()
        if (insert.isEmpty()) return Result(existing, start, start)

        if (smartSpacing) {
            val prev = before.lastOrNull()
            if (prev != null && !prev.isWhitespace() && prev !in NO_SPACE_AFTER && insert.first() !in NO_SPACE_BEFORE) {
                insert = " $insert"
            }
            val next = after.firstOrNull()
            if (next != null && !next.isWhitespace() && next !in NO_SPACE_BEFORE) {
                insert = "$insert "
            }
        }
        return Result(before + insert + after, before.length, before.length + insert.length)
    }
}
