package es.ryoukai.spix.core

/** The version in "v1.2.0" or "1.0.0-rc.1". */
data class Version(val numbers: List<Int>, val preview: String) : Comparable<Version> {

    override fun compareTo(other: Version): Int {
        for (i in 0 until maxOf(numbers.size, other.numbers.size)) {
            val d = numbers.getOrElse(i) { 0 }.compareTo(other.numbers.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        // 1.0.0-rc.1 comes before 1.0.0.
        if (preview.isEmpty() || other.preview.isEmpty()) return preview.isEmpty().compareTo(other.preview.isEmpty())
        return preview.compareTo(other.preview)
    }

    override fun toString() = numbers.joinToString(".") + if (preview.isEmpty()) "" else "-$preview"

    companion object {
        private val FORMAT = Regex("v?(\\d{1,6}(?:\\.\\d{1,6})*)(?:-([0-9A-Za-z.-]+))?")

        /** Null if it isn't one. */
        fun parse(text: String): Version? {
            val (numbers, preview) = FORMAT.matchEntire(text.trim())?.destructured ?: return null
            return Version(numbers.split('.').map { it.toInt() }, preview)
        }
    }
}
