package es.vidaqr.freeflow.core

/**
 * Parses Groq rate-limit durations: "2", "7.66s", "120ms", "2m59.56s", "1h0m0s".
 * Returns null for malformed/negative input so a bad header never yields a bogus cooldown.
 */
object GroqDuration {
    private val SEGMENT = Regex("(\\d+(?:\\.\\d+)?)(ms|h|m|s)")

    fun parseSeconds(value: String?): Double? {
        val v = value?.trim().orEmpty()
        if (v.isEmpty()) return null
        v.toDoubleOrNull()?.let { return if (it.isFinite() && it >= 0) it else null }
        var total = 0.0
        var consumed = 0
        for (m in SEGMENT.findAll(v)) {
            if (m.range.first != consumed) return null
            consumed = m.range.last + 1
            val n = m.groupValues[1].toDouble()
            total += when (m.groupValues[2]) {
                "h" -> n * 3600
                "m" -> n * 60
                "s" -> n
                else -> n / 1000
            }
        }
        return if (consumed == v.length && consumed > 0) total else null
    }
}
