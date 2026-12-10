package com.oldlauncher.app

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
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

    /** [used] is how the person was contacted, or null if nothing worked. */
    data class Done(val used: Method?) : SosState
}

/** The ways to try, in order: the one the carer chose, then anything else that might still get through. */
fun sosOrder(chosen: Method): List<Method> =
    listOf(chosen, Method.WHATSAPP_CALL, Method.PHONE, Method.WHATSAPP_MESSAGE).distinct()

/** Counts down, then contacts the chosen person. */
class Sos(private val context: Context, private val store: Store, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<SosState>(SosState.Idle)
    val state: StateFlow<SosState> = _state.asStateFlow()
    private var job: Job? = null

    fun start() {
        if (_state.value is SosState.Countdown) return
        job?.cancel()
        job = scope.launch {
            val vibrator = context.getSystemService(Vibrator::class.java)
            for (second in COUNTDOWN_SECONDS downTo 1) {
                _state.value = SosState.Countdown(second)
                vibrator?.vibrate(VibrationEffect.createOneShot(200, VibrationEffect.DEFAULT_AMPLITUDE))
                delay(1000)
            }
            contact()
        }
    }

    /** Tries again straight away, without another countdown. */
    fun retry() {
        job?.cancel()
        job = scope.launch { contact() }
    }

    private suspend fun contact() {
        val config = store.config.value
        val person = config.sosPerson
        val used = if (person == null) null else sosOrder(config.sosMethod).firstOrNull {
            Reach.start(context, person, it, config.sosMessage)
        }
        _state.value = SosState.Done(used)
    }

    /** Stops the countdown, or closes the screen that follows it. */
    fun close() {
        job?.cancel()
        _state.value = SosState.Idle
    }

    private companion object {
        const val COUNTDOWN_SECONDS = 5
    }
}
