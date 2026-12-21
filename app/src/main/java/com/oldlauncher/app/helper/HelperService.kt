package com.oldlauncher.app.helper

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.text.format.DateFormat
import android.util.Log
import androidx.core.app.NotificationCompat
import com.oldlauncher.app.MainActivity
import com.oldlauncher.app.R
import com.oldlauncher.app.app
import com.oldlauncher.app.deviceName
import com.oldlauncher.app.has
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps the helper running while other apps are open: holds the microphone, the speaker and the connection to
 * Gemini, runs what Gemini asks for, and stops when she asks, when the screen goes off, when a call starts, or after
 * a few quiet minutes.
 */
class HelperService : Service(), HelperHost {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var audio: HelperAudio
    private lateinit var tools: HelperTools
    private var session: LiveSession? = null
    @Volatile private var ready = false
    private var handle: String? = null
    /** The model in use, and those already refused this time. */
    private var model = LiveProtocol.MODELS.first()
    private val refused = mutableSetOf<String>()
    private var everReady = false
    private var reconnects = 0
    /** Whether the last connection was cut off mid-conversation, rather than moved on from on Gemini's notice. */
    private var resumeAfterDrop = false

    /** Her last words, and its reply so far, to pick up from if the connection drops mid-reply. */
    private val herWords = StringBuilder()
    private val itsWords = StringBuilder()
    private val toolJobs = ConcurrentHashMap<String, Job>()
    private val oneAtATime = Mutex()
    @Volatile private var finishing = false
    @Volatile private var stopWhenQuiet = false
    private var focus: AudioFocusRequest? = null
    private var receiverOn = false

    // When she last did something, and how many reminders she's had since.
    @Volatile private var lastHerAt = 0L
    @Volatile private var lastWorkAt = 0L
    private var reminders = 0
    private var goodbyeAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            finish("the notification")
            return START_NOT_STICKY
        }
        if (Helper.service != null) return START_NOT_STICKY
        Helper.service = this
        if (!goForeground()) return START_NOT_STICKY
        begin()
        return START_NOT_STICKY
    }

    private fun goForeground(): Boolean = try {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification())
        }
        true
    } catch (e: Exception) {
        // Android only lets the microphone be used from the front, which pressing the button on the home screen is.
        Log.w(TAG, "Couldn't start in the foreground", e)
        fail("couldn't start", "Sorry, the helper couldn't start. Please try again from the home screen.")
        false
    }

    private fun begin() {
        val key = app.store.geminiKey.trim()
        when {
            key.isEmpty() -> return fail("no Gemini key", "Sorry, the helper hasn't been set up yet.")
            !has(Manifest.permission.RECORD_AUDIO) -> return fail("no microphone permission", "Sorry, the helper isn't allowed to use the microphone yet.")
        }
        // Nor while something Gemini asked for is still being done, which it waits for.
        audio = HelperAudio { pcm -> if (ready && !finishing && toolJobs.isEmpty()) session?.send(LiveProtocol.audio(pcm)) }
        if (!audio.start()) return fail("microphone", "Sorry, the helper couldn't use the microphone.")
        tools = HelperTools(this, this)
        // Numbers from an earlier session mean nothing to this one.
        ScreenHelper.running?.forget()
        val now = SystemClock.elapsedRealtime()
        lastHerAt = now
        lastWorkAt = now
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        receiverOn = true
        takeAudioFocus()
        // Starts with whichever model worked last time, so a refused one doesn't slow every start.
        model = app.store.helperModel.takeIf { it in LiveProtocol.MODELS } ?: LiveProtocol.MODELS.first()
        connect(key)
        scope.launch { tick() }
    }

    private fun connect(key: String) {
        val config = app.store.config.value
        // Switched on counts, even if Android hasn't connected it yet, as it does a moment after a restart.
        val canSee = ScreenHelper.running != null || ScreenHelper.isTurnedOn(this)
        val system = HelperPrompt.build(
            name = config.helperName,
            device = deviceName,
            people = config.people.map { "${it.name} (${it.method.label})" },
            apps = app.apps.all.value.map { it.label }.distinct(),
            notes = config.helperNotes,
            canSee = canSee,
            today = DateFormat.format("EEEE d MMMM yyyy, h:mm a", Date()).toString(),
            bigButtons = config.bigNavBar && BigNavBar.isThreeButton(this),
        )
        val setup = LiveProtocol.setup(model, system, config.helperVoice, tools.declarations(canSee), handle)
        val next = LiveSession(key, setup)
        session = next
        ready = false
        next.open()
        scope.launch {
            for (event in next.events) {
                if (session !== next) break
                handle(event, key)
            }
        }
    }

    private fun handle(event: Any, key: String) {
        when (event) {
            LiveEvent.SetupComplete -> {
                ready = true
                reconnects = 0
                Helper.set(HelperState.LISTENING)
                if (!everReady) {
                    everReady = true
                    Log.i(TAG, "Connected to $model")
                    app.store.helperModel = model
                    session?.send(LiveProtocol.note(HelperPrompt.greeting(app.store.config.value.helperName), reply = true))
                } else {
                    Log.i(TAG, "Reconnected")
                    // Whatever it was in the middle of was lost with the old connection.
                    if (resumeAfterDrop) {
                        session?.send(LiveProtocol.note(HelperPrompt.resume(herWords.toString(), itsWords.toString()), reply = true))
                    }
                    resumeAfterDrop = false
                }
            }
            is LiveEvent.Audio -> audio.play(event.pcm)
            is LiveEvent.Heard -> {
                if (itsWords.isNotEmpty()) {
                    // She is starting a new turn.
                    herWords.clear()
                    itsWords.clear()
                }
                herWords.append(event.text)
                lastHerAt = SystemClock.elapsedRealtime()
                reminders = 0
                goodbyeAt = 0L
                Log.i(TAG, "Her: ${event.text}")
            }
            is LiveEvent.Said -> {
                itsWords.append(event.text)
                Log.i(TAG, "Gemini: ${event.text}")
            }
            LiveEvent.Interrupted -> audio.flush()
            LiveEvent.TurnComplete -> Unit
            is LiveEvent.ToolCalls -> event.calls.forEach(::runTool)
            is LiveEvent.ToolCancelled -> event.ids.forEach { toolJobs.remove(it)?.cancel() }
            is LiveEvent.Resumable -> handle = event.handle
            is LiveEvent.GoAway -> {
                Log.i(TAG, "Connection ending in ${event.timeLeft}: moving to a new one")
                reconnect(key, dropped = false)
            }
            is LiveEvent.Usage -> Log.d(TAG, "Tokens so far: ${event.totalTokens}")
            is Closed -> if (!event.byUs && !finishing) {
                if (!everReady) {
                    refused += model
                    val next = LiveProtocol.MODELS.firstOrNull { it !in refused }
                    // Not for no internet, where none would work. A wrong key is refused by every model in turn.
                    if (next != null && event.code in MODEL_REFUSED) {
                        Log.i(TAG, "$model refused (${event.code} ${event.reason.take(80)}), trying $next")
                        model = next
                        connect(key)
                    } else {
                        fail("connection ${event.code} ${event.reason}", "Sorry, the helper can't connect right now. Please try again later.")
                    }
                } else reconnect(key)
            }
        }
    }

    private fun reconnect(key: String, dropped: Boolean = true) {
        if (finishing) return
        resumeAfterDrop = dropped
        if (++reconnects > MAX_RECONNECTS) {
            return fail("lost the connection", "Sorry, the helper has lost its connection. Please try again later.")
        }
        Helper.set(HelperState.RECONNECTING)
        val old = session
        session = null
        ready = false
        old?.close()
        scope.launch {
            delay(500L * reconnects)
            if (!finishing) connect(key)
        }
    }

    private fun runTool(call: LiveEvent.ToolCall) {
        Log.i(TAG, "Tool ${call.name} ${call.args}")
        lastWorkAt = SystemClock.elapsedRealtime()
        val job = scope.launch {
            // One at a time, in the order asked, as each changes what the next one sees.
            val result = oneAtATime.withLock { tools.run(call.name, call.args) }
            Log.i(TAG, "Tool ${call.name} -> ${result.toString().take(400)}")
            lastWorkAt = SystemClock.elapsedRealtime()
            if (isActive) session?.send(LiveProtocol.toolResponse(call.id, call.name, result))
        }
        toolJobs[call.id] = job
        job.invokeOnCompletion { toolJobs.remove(call.id) }
    }

    /** Once a second: what to show, whether she has gone quiet, and whether a call has started. */
    private suspend fun tick() {
        val audioManager = getSystemService(AudioManager::class.java)
        while (scope.isActive && !finishing) {
            delay(1000)
            val now = SystemClock.elapsedRealtime()
            val speaking = audio.speaking
            if (ready) {
                Helper.set(
                    when {
                        speaking -> HelperState.SPEAKING
                        toolJobs.isNotEmpty() -> HelperState.WORKING
                        else -> HelperState.LISTENING
                    },
                )
            }
            if (speaking || toolJobs.isNotEmpty()) lastWorkAt = now
            if (audioManager != null && audioManager.mode in CALL_MODES) return finish("a call")
            if (stopWhenQuiet && !speaking && now - lastWorkAt > 800) return finish("she said goodbye")
            if (goodbyeAt > 0 && now - goodbyeAt > GOODBYE_MS && !speaking) return finish("nobody was talking")

            // Quiet counts from when she last spoke or touched something, not from Gemini's own reminders.
            val quiet = now - maxOf(lastHerAt, if (reminders == 0) lastWorkAt else 0L)
            val due = (quiet / REMINDER_MS).toInt()
            if (ready && !speaking && toolJobs.isEmpty() && due > reminders && goodbyeAt == 0L) {
                reminders = due
                Log.i(TAG, "Quiet for $due minute(s)")
                session?.send(LiveProtocol.note(HelperPrompt.reminder(due, QUIET_MINUTES), reply = true))
                if (due >= QUIET_MINUTES) goodbyeAt = now
            }
        }
    }

    fun noteTouch() {
        lastHerAt = SystemClock.elapsedRealtime()
        if (reminders > 0 && goodbyeAt == 0L) reminders = 0
    }

    fun highlightPressed(label: String, pressed: Boolean, app: String) {
        // When a press of the helper's own changed the screen, the result already says so.
        if (toolJobs.isNotEmpty()) return
        noteTouch()
        Log.i(TAG, if (pressed) "She pressed \"$label\"" else "The screen changed under \"$label\", now $app")
        if (ready) session?.send(LiveProtocol.note(HelperPrompt.pressed(label, pressed, app), reply = true))
    }

    fun typed(text: String) {
        herWords.clear().append(text)
        itsWords.clear()
        lastHerAt = SystemClock.elapsedRealtime()
        Log.i(TAG, "Her (typed): $text")
        session?.send(LiveProtocol.text(text))
    }

    override fun sendPicture(jpeg: ByteArray) {
        session?.send(LiveProtocol.image(jpeg))
    }

    override fun stopAfterSpeaking() {
        stopWhenQuiet = true
        lastWorkAt = SystemClock.elapsedRealtime()
    }

    override fun stopNow(why: String) = finish(why)

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = finish("the screen turning off")
    }

    private fun takeAudioFocus() {
        val audioManager = getSystemService(AudioManager::class.java) ?: return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener { change ->
                // A call ringing, or a video or music starting, takes the sound away: the helper gets out of the way.
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    finish("another app taking the sound")
                }
            }
            .build()
        focus = request
        audioManager.requestAudioFocus(request)
    }

    /** Ends everything. Safe to call more than once, from anywhere. */
    fun finish(why: String) {
        if (finishing) return
        finishing = true
        Log.i(TAG, "Stopping: $why")
        ready = false
        session?.close()
        session = null
        if (::audio.isInitialized) audio.stop()
        focus?.let { getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(it) }
        if (receiverOn) runCatching { unregisterReceiver(screenOff) }
        receiverOn = false
        ScreenHelper.running?.clearHighlight()
        Helper.set(HelperState.OFF)
        if (Helper.service === this) Helper.service = null
        if (everReady) offTone()
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Says what went wrong out loud, with Android's own voice, as Gemini isn't there to. */
    private fun fail(why: String, say: String) {
        Log.w(TAG, "Couldn't help: $why")
        val context = applicationContext
        var tts: TextToSpeech? = null
        tts = TextToSpeech(context) { status ->
            val speech = tts ?: return@TextToSpeech
            if (status == TextToSpeech.SUCCESS) {
                speech.language = Locale.UK
                speech.speak(say, TextToSpeech.QUEUE_FLUSH, null, "helper")
            }
            android.os.Handler(context.mainLooper).postDelayed({ speech.shutdown() }, 10_000)
        }
        finish(why)
    }

    private fun offTone() {
        val tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 70) }.getOrNull() ?: return
        tone.startTone(ToneGenerator.TONE_PROP_ACK, 200)
        android.os.Handler(mainLooper).postDelayed(tone::release, 500)
    }

    override fun onDestroy() {
        finish("the service ending")
        super.onDestroy()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Helper", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, HelperService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_helper)
            .setContentTitle("The helper is listening")
            .setContentText("Press Stop to switch it off")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private companion object {
        const val TAG = "Helper"
        const val CHANNEL = "helper"
        const val NOTIFICATION_ID = 7
        const val ACTION_STOP = "com.oldlauncher.app.STOP_HELPER"
        const val MAX_RECONNECTS = 3
        const val REMINDER_MS = 60_000L
        const val QUIET_MINUTES = 3
        const val GOODBYE_MS = 20_000L

        /** Out of allowance, or a model this key can't use or that doesn't take these settings. */
        val MODEL_REFUSED = setOf(1007, 1008, 1011)

        val CALL_MODES = setOf(AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION) +
            (if (Build.VERSION.SDK_INT >= 30) setOf(AudioManager.MODE_CALL_SCREENING) else emptySet())
    }
}
