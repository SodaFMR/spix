package es.vidaqr.freeflow.core

/** Inserts dictated text at the cursor/selection with sensible spacing. Pure and unit-tested. */
object TextMerge {

    /** [start]..[cursor] is the inserted span (including smart spaces) inside [text]. */
    data class Result(val text: String, val start: Int, val cursor: Int)

    private const val NO_SPACE_BEFORE = ".,;:!?)]}…%»"
    private const val NO_SPACE_AFTER = "([{¿¡«/@#"

    /**
     * [dictated] as it goes between [before] and [after], the text on each side of the cursor (a few characters are
     * enough): with the spaces it needs and, after a comma, a semicolon or a colon on the same line, without the
     * capital letter that the transcription puts on every first word.
     */
    fun fit(dictated: String, before: CharSequence, after: CharSequence): String {
        var s = dictated.trim()
        if (s.isEmpty()) return s
        val gap = before.takeLastWhile { it.isWhitespace() }
        val mark = before.getOrNull(before.length - gap.length - 1)
        val word = s.takeWhile { it.isLetter() }
        // "I", acronyms and names such as McDonald keep their capitals.
        if (mark != null && mark in ",;:" && '\n' !in gap && word != "I" && word.drop(1).none { it.isUpperCase() }) {
            s = s.replaceFirstChar { it.lowercaseChar() }
        }
        val prev = before.lastOrNull()
        val next = after.firstOrNull()
        if (prev != null && !prev.isWhitespace() && prev !in NO_SPACE_AFTER && s.first() !in NO_SPACE_BEFORE) s = " $s"
        if (next != null && !next.isWhitespace() && next !in NO_SPACE_BEFORE) s = "$s "
        return s
    }

    fun insert(existing: String, selStart: Int, selEnd: Int, dictated: String): Result {
        val len = existing.length
        // Unknown selection (-1) means "append at the end".
        var start = if (selStart in 0..len) selStart else len
        var end = if (selEnd in 0..len) selEnd else start
        if (start > end) start = end.also { end = start }

        val before = existing.substring(0, start)
        val after = existing.substring(end)
        if (dictated.isBlank()) return Result(existing, start, start)
        val insert = fit(dictated, before, after)
        return Result(before + insert + after, before.length, before.length + insert.length)
    }
}
