package com.oldlauncher.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Sounds for the SOS button, on the alarm volume. Starting the countdown turns that right up, along with everything
 * else, so it is heard even when the volume has been turned right down.
 */
object SosSound {
    /** The words in each of the [HELPER_VOICES], so the SOS sounds like the voice helper. Recorded with Gemini. */
    val RECORDINGS = mapOf(
        "Sulafat" to R.raw.sos_sulafat,
        "Vindemiatrix" to R.raw.sos_vindemiatrix,
        "Achernar" to R.raw.sos_achernar,
        "Aoede" to R.raw.sos_aoede,
        "Kore" to R.raw.sos_kore,
    )

    private var talking: MediaPlayer? = null

    /** Whether the countdown has to beep, as the spoken words could not be played. */
    var mustBeep = false
        private set

    /** As soon as the button is touched, so they know holding it does something. */
    fun pressed() = play(ToneGenerator.TONE_PROP_BEEP, 120)

    /**
     * Says what is happening and how to stop it, as the countdown starts. The words are a recording in the app, so they
     * need no internet and start straight away. [voice] is the one chosen for the voice helper.
     */
    fun say(context: Context, voice: String) {
        stopTalking()
        val player = MediaPlayer()
        talking = player
        mustBeep = runCatching {
            player.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
            )
            player.setOnErrorListener { _, what, extra ->
                Log.w("SosSound", "The spoken words stopped: $what $extra")
                mustBeep = true
                true
            }
            context.resources.openRawResourceFd(RECORDINGS.getValue(voice)).use {
                player.setDataSource(it.fileDescriptor, it.startOffset, it.length)
            }
            player.prepare()
            player.start()
        }.onFailure { Log.w("SosSound", "Could not say the words, so beeping instead", it) }.isFailure
    }

    /** When it is cancelled, or starts getting in touch, so as not to sound over the call. */
    fun stopTalking() {
        talking?.release()
        talking = null
    }

    /** Each second of the countdown, when the words can't be played. */
    fun tick() = play(ToneGenerator.TONE_PROP_BEEP, 250)

    private fun play(tone: Int, ms: Int) {
        val sound = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME) }.getOrNull() ?: return
        sound.startTone(tone, ms)
        Handler(Looper.getMainLooper()).postDelayed(sound::release, ms + 300L)
    }
}
