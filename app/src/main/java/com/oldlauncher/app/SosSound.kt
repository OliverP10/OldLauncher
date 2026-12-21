package com.oldlauncher.app

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper

/**
 * Sounds for the SOS button. They use the alarm volume, which the volume buttons on the home page don't change,
 * so they are heard even when everything else has been turned right down.
 */
object SosSound {
    /** As soon as the button is touched, so they know holding it does something. */
    fun pressed() = play(ToneGenerator.TONE_PROP_BEEP, 120)

    /** Each second of the countdown. Once it is getting in touch it stays quiet, so as not to sound over the call. */
    fun tick() = play(ToneGenerator.TONE_PROP_BEEP, 250)

    private fun play(tone: Int, ms: Int) {
        val sound = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME) }.getOrNull() ?: return
        sound.startTone(tone, ms)
        Handler(Looper.getMainLooper()).postDelayed(sound::release, ms + 300L)
    }
}
