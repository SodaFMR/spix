package es.ryoukai.spix.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import es.ryoukai.spix.data.PendingTake
import java.io.File

/**
 * Records speech as AAC (platform encoder): 16 kHz mono at 24 kbps is ~180 KB/min, so the upload (radio time is
 * the expensive part) stays tiny and encoding is a trivial CPU load. Main thread only.
 */
class Recorder(private val context: Context) {

    data class Take(val file: File, val durationMs: Long, val peakAmplitude: Int)

    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L
    private var peak = 0
    private val surroundings = Surroundings(context)

    val isRecording: Boolean get() = recorder != null

    /**
     * @param pauseMusic whether what is playing stops until the recording ends.
     * @param headset whether to use the microphone of a Bluetooth headset, if there is one.
     * @param onMaxDuration invoked (main thread) when [maxDurationMs] is reached.
     * @param onError invoked when the media server fails mid-take (the take is then unusable).
     * @throws Exception if no audio source could be started (e.g. a call holds the mic).
     */
    fun start(maxDurationMs: Int, pauseMusic: Boolean, headset: Boolean, onMaxDuration: () -> Unit, onError: () -> Unit) {
        check(recorder == null) { "already recording" }
        val out = File(context.cacheDir, "dictation-${System.currentTimeMillis()}.m4a")
        // VOICE_RECOGNITION is tuned for ASR, but some OEMs reject it (sometimes only at start()); MIC always exists.
        if (pauseMusic) surroundings.pauseMusic()
        val mic = if (headset) surroundings.useHeadset() else null
        val r = try {
            try {
                startWith(MediaRecorder.AudioSource.VOICE_RECOGNITION, out, maxDurationMs, mic)
            } catch (e: Exception) {
                startWith(MediaRecorder.AudioSource.MIC, out, maxDurationMs, mic)
            }
        } catch (e: Exception) {
            surroundings.restore()
            throw e
        }
        r.setOnInfoListener { _, what, _ ->
            if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) onMaxDuration()
        }
        r.setOnErrorListener { _, _, _ -> onError() }
        recorder = r
        file = out
        peak = 0
        startedAt = SystemClock.elapsedRealtime()
    }

    private fun startWith(source: Int, out: File, maxDurationMs: Int, mic: AudioDeviceInfo?): MediaRecorder {
        val r = create()
        try {
            r.setAudioSource(source)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(16_000)
            r.setAudioEncodingBitRate(24_000)
            r.setMaxDuration(maxDurationMs)
            r.setOutputFile(out.absolutePath)
            r.prepare()
            if (mic != null && Build.VERSION.SDK_INT >= 28) r.setPreferredDevice(mic)
            r.start()
            return r
        } catch (e: Exception) {
            r.release()
            out.delete()
            throw e
        }
    }

    /** Max amplitude (0..32767) since the previous call; also tracks the take's peak. */
    fun pollAmplitude(): Int {
        val a = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
        if (a > peak) peak = a
        return a
    }

    /** Stops and returns the take, or null if nothing usable was captured. */
    fun stop(): Take? {
        val r = recorder ?: return null
        val f = file
        pollAmplitude()
        val duration = SystemClock.elapsedRealtime() - startedAt
        val ok = runCatching { r.stop() }.isSuccess // throws if stopped before any data was written
        r.release()
        surroundings.restore()
        recorder = null
        file = null
        if (!ok || f == null || !f.exists() || f.length() == 0L) {
            f?.delete()
            return null
        }
        val done = File(f.parentFile, PendingTake.finishedName(duration))
        return Take(if (f.renameTo(done)) done else f, duration, peak)
    }

    fun cancel() {
        val r = recorder ?: return
        runCatching { r.stop() }
        r.release()
        surroundings.restore()
        recorder = null
        file?.delete()
        file = null
    }

    private fun create(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
}
