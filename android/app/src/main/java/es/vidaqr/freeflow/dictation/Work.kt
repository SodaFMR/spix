package es.vidaqr.freeflow.dictation

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * One process-wide worker thread for all dictation processing (bubble and retry from the app), so pipelines never
 * run concurrently: no races on history or pending files, and never two uploads competing for the radio.
 * An idle parked thread costs nothing.
 */
object Work {
    private val executor: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { r -> Thread(r, "freeflow-work").apply { isDaemon = true } }
    }

    /** True while a dictation is queued or running. False in a fresh process, whatever was running when it died. */
    val busy get() = queued.get() > 0
    private val queued = AtomicInteger()

    /** True while the app's retry is queued or running (survives activity recreation). */
    @Volatile var retryRunning = false

    /** Set by the main screen while it is in front, to show what has just been added. Runs on the worker thread. */
    @Volatile var onDone: (() -> Unit)? = null

    fun run(block: () -> Unit) {
        queued.incrementAndGet()
        executor.execute {
            try { block() } finally {
                queued.decrementAndGet()
                onDone?.invoke()
            }
        }
    }
}
