package com.oldlauncher.app.helper

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the helper is doing, with what the glow and the Stop button say and the colours they turn. White words show on all of them. */
enum class HelperState(val says: String, val colour: Int, val glow: Int) {
    OFF("", VIOLET, VIOLET_GLOW),
    STARTING("Starting…", BLUE, BLUE_GLOW),
    LISTENING("Listening…", GREEN, GREEN_GLOW),
    SPEAKING("Speaking…", VIOLET, VIOLET_GLOW),
    WORKING("Thinking…", BLUE, BLUE_GLOW),
    RECONNECTING("Reconnecting…", BLUE, BLUE_GLOW),
}

private const val VIOLET = 0xFF5B3FD9.toInt()
private const val VIOLET_GLOW = 0xFFAA8CFF.toInt()
private const val GREEN = 0xFF15803D.toInt()
private const val GREEN_GLOW = 0xFF6EE79A.toInt()
private const val BLUE = 0xFF1565C0.toInt()
private const val BLUE_GLOW = 0xFF82B8FF.toInt()

/** The voice helper: Gemini, listening and talking, until she or something else stops it. */
object Helper {
    private val _state = MutableStateFlow(HelperState.OFF)
    val state: StateFlow<HelperState> = _state.asStateFlow()
    val isOn get() = _state.value != HelperState.OFF

    @Volatile internal var service: HelperService? = null

    /** Shown on the home screen's button, in the notification and on the glowing edge over other apps. */
    internal fun set(state: HelperState) {
        if (_state.value == state) return
        _state.value = state
        ScreenHelper.running?.showOn(state)
    }

    /** Needs the microphone permission and a Gemini key, which the home screen checks first. */
    fun start(context: Context) {
        if (isOn) return
        set(HelperState.STARTING)
        ContextCompat.startForegroundService(context, Intent(context, HelperService::class.java))
    }

    fun stop(context: Context, why: String) {
        val running = service
        if (running != null) running.finish(why) else {
            Log.i(TAG, "Stopped before it started: $why")
            set(HelperState.OFF)
            context.stopService(Intent(context, HelperService::class.java))
        }
    }

    fun toggle(context: Context) = if (isOn) stop(context, "the home screen button") else start(context)

    /** She touched or typed something in an app, so she isn't idle. */
    fun noteTouch() = service?.noteTouch()

    /**
     * She pressed what the helper pointed at, or, where the app can't say so, the screen changed under it.
     * [app] is what is in front now, [instead] something else she pressed, and [at] when it was.
     */
    fun highlightPressed(label: String, pressed: Boolean, app: String, instead: String?, at: Long) =
        service?.highlightPressed(label, pressed, app, instead, at)

    /** Whether the helper is doing something itself just now, so what changes on screen isn't her doing. */
    val isWorking get() = service?.isWorking == true

    /** Something has happened with the text box she is using. */
    fun boxNews(name: String, news: BoxNews, passedOver: List<String>, empty: List<String> = emptyList()) = service?.boxNews(name, news, passedOver, empty)

    /** What she has said she will type in the box called [name], if she has. */
    fun expectedIn(name: String): String? = service?.expectedIn(name)

    /** The app called [app] has something new to show her. */
    fun arrived(app: String) = service?.arrived(app)

    /** She pressed the big Back or Home button. */
    fun navPressed(button: String) = service?.navPressed(button)

    /** A call is ringing or has started in another app. */
    fun callStarted(context: Context) {
        if (isOn) stop(context, "a call")
    }

    /** The screen helper was just turned on, or came back: it shows the edge if the helper is already running. */
    fun screenHelperChanged() {
        ScreenHelper.running?.showOn(_state.value)
    }

    /** For testing on the emulator: words typed in as if she had said them. */
    fun typed(text: String) = service?.typed(text)

    /** For testing on the emulator: 16-bit mono sound, at [LiveProtocol.INPUT_RATE], heard as if she had said it. [then] is run at the end of it. */
    fun hears(pcm: ByteArray, then: () -> Unit) {
        var at = 0
        HelperAudio.insteadOfMic = { wanted ->
            if (at >= pcm.size) {
                HelperAudio.insteadOfMic = null
                then()
                null
            } else pcm.copyOfRange(at, minOf(at + wanted, pcm.size)).also { at += wanted }
        }
    }

    private const val TAG = "Helper"
}
