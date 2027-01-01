package es.ryoukai.spix.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

/** What a recording changes in the sound of the phone. [restore] puts it back. */
class Surroundings(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var focus: AudioFocusRequest? = null
    private var headset = false

    /** Players stop while this is on and go on by themselves afterwards. The ones that had been stopped stay so. */
    fun pauseMusic() {
        if (!audio.isMusicActive) return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .build()
        if (audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) focus = request
    }

    /** @return the microphone to record with, or null if there is no headset. Android brings up its link meanwhile. */
    @SuppressLint("NewApi") // only offered from HEADSET_SDK on
    fun useHeadset(): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT < HEADSET_SDK) return null
        val out = audio.availableCommunicationDevices.firstOrNull { it.type in HEADSETS } ?: return null
        headset = runCatching { audio.setCommunicationDevice(out) }.getOrDefault(false)
        if (!headset) return null
        return audio.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == out.type && it.address == out.address }
    }

    @SuppressLint("NewApi")
    fun restore() {
        focus?.let { audio.abandonAudioFocusRequest(it) }
        focus = null
        if (headset) audio.clearCommunicationDevice()
        headset = false
    }

    companion object {
        /** Android 12 is the first that lets an app choose the headset without permission to see the Bluetooth devices. */
        const val HEADSET_SDK = 31
        @SuppressLint("InlinedApi")
        private val HEADSETS = intArrayOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)
    }
}
