package es.vidaqr.freeflow.groq

/**
 * Circuit breaker for rate-limited models (FreeFlow's LLMCooldownManager, simplified): after a 429 the model
 * is skipped until its reset, so we don't burn battery and quota on requests that are bound to fail.
 */
object Cooldowns {
    /** Used when a 429 carries no usable reset header. */
    const val DEFAULT_SEC = 10.0

    private val until = HashMap<String, Long>()

    /** Monotonic milliseconds; swappable in tests. */
    var clock: () -> Long = { System.nanoTime() / 1_000_000 }

    @Synchronized
    fun isCooling(model: String): Boolean {
        val t = until[model] ?: return false
        if (clock() >= t) {
            until.remove(model)
            return false
        }
        return true
    }

    @Synchronized
    fun set(model: String, seconds: Double) {
        until[model] = clock() + (seconds.coerceIn(1.0, 86_400.0) * 1000).toLong()
    }

    @Synchronized
    fun clear() = until.clear()
}
