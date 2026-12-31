package es.vidaqr.freeflow.core

import kotlin.math.exp
import kotlin.math.log10

/**
 * How loud the voice is, from the microphone's amplitude: 0 when nobody speaks, around [USUAL] for the voice the person
 * usually has, and up to 1 when it is raised.
 *
 * Phones differ a lot in how strong the signal is, and so do a whisper and a street, so the scale adapts to the noise in
 * the background and to the voice. It works in decibels, because that is how loudness is heard.
 */
class VoiceLevel {
    private var noise = START_NOISE
    private var voice = START_VOICE

    /** @param amplitude the highest since the last call, 0..32767. @param seconds since then. */
    fun next(amplitude: Int, seconds: Float): Float {
        val db = 20 * log10(amplitude.coerceAtLeast(QUIETEST).toFloat())
        // The background is what is left between words: down at once, and up so slowly that speech doesn't raise it.
        noise = if (db < noise) noise + (db - noise) * 0.5f else (noise + NOISE_RISE * seconds).coerceAtMost(MAX_NOISE)
        val from = noise + ABOVE_NOISE
        if (db <= from) return 0f
        // It takes some seconds of a louder or a softer voice to get used to it, so raising it shows.
        voice = if (db > voice) voice + (db - voice) * (1 - exp(-seconds / GET_USED_S)) else voice - VOICE_FALL * seconds
        voice = voice.coerceAtLeast(maxOf(from + MIN_RANGE, MIN_VOICE))
        return (if (db < voice) USUAL * (db - from) / (voice - from) else USUAL + (1 - USUAL) * (db - voice) / RAISED).coerceIn(0f, 1f)
    }

    private companion object {
        const val USUAL = 0.6f
        const val QUIETEST = 32
        const val START_NOISE = 46f
        const val MAX_NOISE = 62f
        const val START_VOICE = 67f
        const val MIN_VOICE = 57f
        const val NOISE_RISE = 1.5f
        const val VOICE_FALL = 1.2f
        const val GET_USED_S = 4f
        /** Breathing and small noises stay below this. */
        const val ABOVE_NOISE = 9f
        const val MIN_RANGE = 10f
        /** Decibels over the usual voice that fill the scale. */
        const val RAISED = 10f
    }
}
