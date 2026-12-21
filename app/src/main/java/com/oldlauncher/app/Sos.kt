package com.oldlauncher.app

import android.content.Context
import android.media.AudioManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import com.oldlauncher.app.helper.Helper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface SosState {
    data object Idle : SosState
    data class Countdown(val seconds: Int) : SosState

    /** [used] is how the person was contacted, or null if nothing worked. [messageSent] is whether send was pressed. */
    data class Done(val used: Method?, val messageSent: Boolean = false) : SosState
}

/**
 * The ways to try, in order: the one the carer chose, then anything else that might still get through.
 * Once the message has been sent, only calls are left to try.
 */
fun sosOrder(chosen: Method, messageSent: Boolean = false): List<Method> =
    listOf(chosen, Method.WHATSAPP_CALL, Method.PHONE, Method.WHATSAPP_MESSAGE).distinct()
        .filterNot { messageSent && it == Method.WHATSAPP_MESSAGE }

/** Counts down, then contacts the chosen person. */
class Sos(private val context: Context, private val store: Store, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<SosState>(SosState.Idle)
    val state: StateFlow<SosState> = _state.asStateFlow()
    private var job: Job? = null

    fun start() {
        if (_state.value is SosState.Countdown) return
        // The helper would talk over the countdown and hold the microphone the call needs.
        Helper.stop(context, "the SOS button")
        turnEverythingUp()
        job?.cancel()
        job = scope.launch {
            val vibrator = context.getSystemService(Vibrator::class.java)
            for (second in COUNTDOWN_SECONDS downTo 1) {
                _state.value = SosState.Countdown(second)
                vibrator?.vibrate(VibrationEffect.createOneShot(200, VibrationEffect.DEFAULT_AMPLITUDE))
                SosSound.tick()
                delay(1000)
            }
            contact()
        }
    }

    /**
     * So the call can be heard and the screen seen, whatever they were left at. They stay that way afterwards:
     * the volume and brightness buttons turn them down again.
     */
    private fun turnEverythingUp() {
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio != null && !audio.isVolumeFixed) {
            for (stream in LOUD_STREAMS) {
                // Ringing and notifications can't be changed while Do Not Disturb is on, which leaves the rest.
                runCatching { audio.setStreamVolume(stream, audio.getStreamMaxVolume(stream), 0) }
                    .onFailure { Log.w("Sos", "Could not turn up stream $stream", it) }
            }
        }
        Brightness(context).takeIf { it.allowed }?.set(BRIGHTNESS_LEVELS)
    }

    /** Tries again straight away, without another countdown. */
    fun retry() {
        job?.cancel()
        job = scope.launch { contact() }
    }

    private suspend fun contact() {
        val config = store.config.value
        val person = config.sosPerson ?: run {
            _state.value = SosState.Done(null)
            return
        }
        // The message goes first, as the call would cover the chat before send could be pressed.
        val chat = if (config.sosAutoSend && WhatsAppHelper.isRunning) Reach.whatsAppChat(context, person) else null
        val sent = chat != null && WhatsAppHelper.openAndPress(WhatsAppHelper.Button.SEND, chat) {
            Reach.start(context, person, Method.WHATSAPP_MESSAGE, config.sosMessage)
        }
        val used = if (sent && config.sosMethod == Method.WHATSAPP_MESSAGE) Method.WHATSAPP_MESSAGE else {
            if (sent) delay(MESSAGE_GOES_MS)
            sosOrder(config.sosMethod, sent).firstOrNull { Reach.start(context, person, it, config.sosMessage) }
        }
        _state.value = SosState.Done(used, sent)
    }

    /** Stops the countdown, or closes the screen that follows it. */
    fun close() {
        job?.cancel()
        _state.value = SosState.Idle
    }

    private companion object {
        const val COUNTDOWN_SECONDS = 5

        /** Calls, media, ringing, alarms (which the SOS beeps use), notifications and the tablet's own sounds. */
        val LOUD_STREAMS = listOf(
            AudioManager.STREAM_VOICE_CALL, AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING,
            AudioManager.STREAM_ALARM, AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM,
        )

        /** Time for WhatsApp to send the message before the call takes over. */
        const val MESSAGE_GOES_MS = 1500L
    }
}
