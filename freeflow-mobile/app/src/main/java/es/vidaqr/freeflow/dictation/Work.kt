package es.vidaqr.freeflow.dictation

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * One process-wide worker thread for all dictation processing (bubble and dashboard retry), so pipelines never
 * run concurrently: no races on stats/history/pending files, and never two uploads competing for the radio.
 * An idle parked thread costs nothing.
 */
object Work {
    val executor: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { r -> Thread(r, "freeflow-work").apply { isDaemon = true } }
    }

    /** True while the dashboard's retry is queued or running (survives activity recreation). */
    @Volatile var retryRunning = false
}
