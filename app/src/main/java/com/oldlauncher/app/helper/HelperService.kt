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
import android.os.PowerManager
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
import kotlinx.coroutines.withContext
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
    /** How it is connecting, and the other ways still to try if that is refused. */
    private var attempt = LiveProtocol.Attempt(LiveProtocol.MODELS.first(), search = false)
    private var others = emptyList<LiveProtocol.Attempt>()
    private val consent = Consent()
    private var thinker: HelperThinker? = null
    private var everReady = false
    private var reconnects = 0
    /** Whether the last connection was cut off mid-conversation, rather than moved on from on Gemini's notice. */
    private var resumeAfterDrop = false

    /** Her last words, and its reply so far, to pick up from if the connection drops mid-reply. */
    private val herWords = StringBuilder()
    private val itsWords = StringBuilder()
    /** What it has said, and whether it has used any tools, in this turn alone. */
    private val turnWords = StringBuilder()
    private var turnTools = false
    /** What it said in the last turn it said anything. */
    @Volatile private var lastTurn = ""
    /** It has come out with something that can't be meant for her, so the rest of it isn't played. */
    private var garbled = false
    /** What to tell it once a reply that was cut short has finished. */
    private var cutShort = HelperPrompt.GARBLED
    private var offersCut = 0
    /** The reply it is giving isn't an answer to her, so it isn't played. */
    @Volatile private var muted = false
    /** It has been told once since she last spoke that it hasn't done what it said it would. */
    @Volatile private var toldNotDone = false
    @Volatile private var lastSoundAt = 0L
    /** How often it has said it had typed something that wasn't there since she last spoke, and how much of this turn has been checked for it. */
    @Volatile private var claimsCut = 0
    @Volatile private var claimChecked = false
    @Volatile private var clearChecked = false
    /** Whether it has used any tools since she last spoke. */
    @Volatile private var toolsSinceHer = false
    /** Its last reply was cut off by something else happening. */
    private var cutOff = false
    /** What it has said lately, to tell its own words from hers. */
    private val lately = StringBuilder()
    /** Whether what it is asking her to press in this turn has a ring round it. */
    @Volatile private var ringThisTurn = false
    /** When it last asked her to press something while guiding, and what the screen said then, in case her pressing it goes unnoticed. */
    @Volatile private var askedAt = 0L
    @Volatile private var wordsWhenAsked = emptySet<String>()
    /** When it was last given something to answer, until it starts to. Interrupted then, it would answer nothing. */
    @Volatile private var owesReplySince = 0L
    @Volatile private var nudged = false
    private val toolJobs = ConcurrentHashMap<String, Job>()
    private val oneAtATime = Mutex()

    /** Whether something Android won't let it read, such as a question about allowing something, was last in front. */
    @Volatile private var unreadable = false
    /** What is being done for Gemini now, with the id of the call that asked for it. */
    private val doing = ConcurrentHashMap<String, String>()

    /** The same for two calls that would do the same thing. */
    private val LiveEvent.ToolCall.same get() = name + listOf("name", "text", "way", "kind", "to", "subject", "message", "clear", "she_agreed", "request", "question", "minutes").joinToString("|") { args.optString(it) }
    @Volatile private var finishing = false
    /** She has asked to stop, or it has said goodbye: it finishes speaking, listens to nothing more, and ends. */
    @Volatile private var leaving = false
    @Volatile private var saidGoodbye = false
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
        // While something Gemini asked for is being done too, or she couldn't say stop until it was over.
        audio = HelperAudio { pcm -> if (ready && !finishing && !leaving) session?.send(LiveProtocol.audio(pcm)) }
        if (!audio.start()) return fail("microphone", "Sorry, the helper couldn't use the microphone.")
        tools = HelperTools(this, this)
        // Numbers from an earlier session mean nothing to this one.
        ScreenHelper.running?.forget()
        val now = SystemClock.elapsedRealtime()
        lastHerAt = now
        lastWorkAt = now
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_DREAMING_STARTED) })
        receiverOn = true
        takeAudioFocus()
        thinker = HelperThinker(key)
        val attempts = LiveProtocol.attempts(app.store.helperRefused, System.currentTimeMillis(), search = !canSee)
        attempt = attempts.first()
        others = attempts.drop(1)
        connect(key)
        scope.launch { tick() }
        scope.launch { showDoing() }
        scope.launch { watchScreen() }
    }

    /** Switched on counts, even if Android hasn't connected it yet, as it does a moment after a restart. */
    private val canSee get() = ScreenHelper.running != null || ScreenHelper.isTurnedOn(this)

    /** With [afresh], a new conversation is opened beside the one going on, rather than in its place. */
    private fun connect(key: String, afresh: Boolean = false) {
        val config = app.store.config.value
        val system = HelperPrompt.build(
            name = config.helperName,
            device = deviceName,
            people = config.people.map { "${it.name} (${it.method.label})" },
            apps = app.apps.all.value.map { it.label }.distinct(),
            notes = config.helperNotes,
            canSee = canSee,
            today = DateFormat.format("EEEE d MMMM yyyy, h:mm a", Date()).toString() + ". " + Days.ahead(java.time.LocalDate.now()).trimEnd('.'),
            bigButtons = config.bigNavBar && BigNavBar.isThreeButton(this),
            jobs = config.helperJobs,
        )
        val way = if (afresh) null else offeredFor()
        LiveProtocol.waitMs = config.helperWait
        LiveProtocol.noisy = config.helperNoisy
        val setup = LiveProtocol.setup(attempt.model, system, config.helperVoice, tools.declarations(canSee, way), if (afresh) null else handle, attempt.search)
        val next = LiveSession(key, setup)
        if (afresh) spare = Spare(next) else {
            dropSpare()
            offered = way
            tools.forgetGiven()
            session = next
            ready = false
        }
        next.open()
        scope.launch {
            for (event in next.events) {
                val waiting = spare?.takeIf { it.session === next }
                if (waiting != null) when (event) {
                    LiveEvent.SetupComplete -> waiting.ready = true
                    is LiveEvent.Resumable -> waiting.handle = event.handle
                    is LiveEvent.GoAway, is Closed -> dropSpare()
                } else if (session !== next) break
                else handle(event, key)
            }
        }
    }

    /** A new conversation, kept ready to take over from this one. */
    private class Spare(val session: LiveSession) {
        val since = SystemClock.elapsedRealtime()
        @Volatile var ready = false
        @Volatile var handle: String? = null
    }

    @Volatile private var spare: Spare? = null

    private fun dropSpare() {
        spare?.session?.close()
        spare = null
    }

    /** Roughly how much it is holding in mind. What Google counts is added up over each time it was asked for more in a turn. */
    @Volatile private var inMind = 0
    private var askedInTurn = 0
    /** The turn has finished, though Google's count for it may still be to come. */
    private var turnOver = false
    private var jobOver = false

    private fun inNewTurn() {
        if (turnOver) askedInTurn = 0
        turnOver = false
    }

    /** The last few things said, for a new conversation to carry on from. */
    private val talk = ArrayDeque<String>()

    private fun remember(who: String, words: String) {
        if (words.isBlank()) return
        synchronized(talk) {
            talk.addLast("$who: ${HelperRules.clip(words.trim(), 200)}")
            while (talk.size > TALK_KEPT) talk.removeFirst()
        }
    }

    /**
     * After a job it is holding every screen it has seen, which makes it slower and more easily muddled. So a new
     * conversation is opened behind the scenes, and takes over while the end of the last reply is still being heard,
     * when the microphone is off and nothing she says can be missed.
     */
    private fun startAfresh(key: String) {
        if (spare != null || inMind < FRESH_AT || attempt.model != LiveProtocol.MODELS.first() || !tools.isBetweenJobs) return
        Log.i(TAG, "Getting a fresh conversation ready, with about $inMind tokens in this one")
        connect(key, afresh = true)
        scope.launch {
            val mine = spare ?: return@launch
            while (spare === mine) {
                delay(50)
                if (!tools.isBetweenJobs || leaving || SystemClock.elapsedRealtime() - mine.since > SPARE_MS) return@launch dropSpare()
                if (mine.ready && audio.speaking && ScreenHelper.running?.isIdle != false && turnWords.isEmpty() && toolJobs.isEmpty() && synchronized(untold) { untold.isEmpty() } && !aboutToReply() && !unreadable) break
            }
            if (spare !== mine) return@launch
            val old = session
            session = mine.session
            spare = null
            handle = mine.handle
            offered = null
            inMind = 0
            tools.forgetGiven()
            old?.close()
            Log.i(TAG, "Fresh conversation")
            session?.send(LiveProtocol.note(HelperPrompt.carryOn(synchronized(talk) { talk.joinToString("\n") }), reply = false))
        }
    }

    /** How she wanted things done when Gemini was last told what it may use. */
    @Volatile private var offered: Boolean? = null

    /** Models that can't be told part way through are offered everything, and the app turns down what isn't right. */
    private fun offeredFor(): Boolean? = if (LiveProtocol.takesUpdates(attempt.model)) tools.way else null

    /** Being guided, she does the pressing, so Gemini isn't left with the tools to do it for her. */
    private fun matchTools() {
        val wanted = offeredFor()
        // Only guiding makes a difference to them, and none when all it does is talk.
        if (!ready || canSee || (wanted == true) == (offered == true)) return
        offered = wanted
        Log.i(TAG, if (wanted == true) "Tools for guiding her" else "Tools for doing it for her")
        session?.send(LiveProtocol.newTools(attempt.model, tools.declarations(canSee, wanted), attempt.search))
    }

    private fun handle(event: Any, key: String) {
        when (event) {
            LiveEvent.SetupComplete -> {
                ready = true
                reconnects = 0
                Helper.set(HelperState.LISTENING)
                if (!everReady) {
                    everReady = true
                    Log.i(TAG, "Connected to ${attempt.name}")
                    session?.send(LiveProtocol.note(HelperPrompt.greeting(app.store.config.value.helperName), reply = true))
                } else {
                    Log.i(TAG, "Reconnected")
                    // Whatever it was in the middle of was lost with the old connection.
                    if (resumeAfterDrop) {
                        session?.send(LiveProtocol.note(HelperPrompt.resume(herWords.toString(), itsWords.toString(), tools.goal), reply = true))
                    }
                    resumeAfterDrop = false
                }
            }
            is LiveEvent.Audio -> {
                heardHer()
                owesReplySince = 0L
                lastSoundAt = SystemClock.elapsedRealtime()
                if (!saidGoodbye && !garbled && !muted) playOnceSure(event.pcm)
            }
            is LiveEvent.Heard -> {
                if (HelperRules.isItsOwn(event.text, lately.toString(), cutOff)) {
                    Log.i(TAG, "Its own words, not hers: ${event.text}")
                    // It has said all this already, unless it was cut off before she could hear it.
                    if (!cutOff) muted = true
                    return
                }
                muted = false
                toldNotDone = false
                claimsCut = 0
                clearChecked = false
                toolsSinceHer = false
                nudged = false
                holdAgain()
                answersCut = false
                offersCut = 0
                ringThisTurn = false
                askedAt = 0L
                owesReplySince = SystemClock.elapsedRealtime()
                if (itsWords.isNotEmpty()) {
                    // She is starting a new turn.
                    consent.startsAnswering(itsWords.toString())
                    lastAsked = itsWords.toString()
                    herWords.clear()
                    itsWords.clear()
                }
                herWords.append(event.text)
                consent.hears(event.text)
                turnWords.clear()
                turnTools = false
                lastHerAt = SystemClock.elapsedRealtime()
                reminders = 0
                goodbyeAt = 0L
                Log.i(TAG, "Her: ${event.text}")
            }
            is LiveEvent.Said -> {
                heardHer()
                inNewTurn()
                owesReplySince = 0L
                if (muted || garbled) {
                    Log.i(TAG, "Not said out loud: ${event.text}")
                    return
                }
                itsWords.append(event.text)
                turnWords.append(event.text)
                lately.append(event.text)
                if (lately.length > LATELY) lately.delete(0, lately.length - LATELY)
                Log.i(TAG, "Gemini: ${event.text}")
                if (!leaving) {
                    if (HelperRules.isGarbled(turnWords.toString())) {
                        Log.w(TAG, "That wasn't meant for her: cut short")
                        cutReplyShort(HelperPrompt.GARBLED)
                    } else if (HelperRules.readsOutOrders(turnWords.toString())) {
                        Log.i(TAG, "Read out its own instructions: cut short")
                        cutReplyShort(HelperPrompt.OWN_NOTES)
                    } else if (tools.way == true && offersCut < MAX_OFFERS_CUT && HelperRules.offersToDoIt(turnWords.toString())) {
                        Log.i(TAG, "Offered to do it, though she is being guided: cut short")
                        offersCut++
                        cutReplyShort(HelperPrompt.STILL_GUIDING)
                    } else {
                        ringWhatItSays()
                        checkItIsTyped()
                        checkItIsSent()
                        checkItIsChanged()
                        checkItIsForHer()
                        checkItDidIt()
                    }
                }
            }
            LiveEvent.Interrupted -> {
                Log.i(TAG, "Interrupted")
                cutOff = true
                synchronized(held) { held.clear() }
                if (leaving) saidGoodbye = true else audio.flush()
            }
            LiveEvent.TurnComplete -> {
                heardHer()
                if (!muted) checkItIsForHer(over = true)
                jobOver = turnTools && !leaving && tools.isBetweenJobs
                if (!garbled && !muted) letGo()
                Log.i(TAG, "Turn finished")
                if (leaving && turnWords.isNotEmpty()) saidGoodbye = true
                val eyes = ScreenHelper.running
                val said = turnWords.toString()
                // The SOS button is hers to find, and is pointed out as soon as she says what has happened.
                val asks = HelperRules.asksHerToPress(said) && !Regex("""\bSOS\b|\b999\b""").containsMatchIn(said)
                if (tools.isUnfinished && toolJobs.isEmpty() && !leaving && !garbled) {
                    Log.i(TAG, "Said it was still at it, and left it there")
                    tell("rest", afterSpeaking = false) { tools.goOn()?.let(HelperPrompt::wentOn) }
                } else if ((!turnTools || tools.way == true || HelperRules.saysItIsRinged(said)) && !unreadable && !garbled && !ringThisTurn && tools.way != false &&
                    eyes != null && !eyes.isPointing && !eyes.isTyping && asks
                ) {
                    Log.i(TAG, "Asked her to press something without a ring")
                    tell("ring", HelperPrompt.NO_RING, afterSpeaking = false)
                } else if (tools.way == true && !unreadable && !garbled && !toldNotDone && eyes?.pointedLabel?.let { !HelperChecks.isSend(it) } == true && HelperRules.asksHerToSend(said)) {
                    // It has run on ahead of her, as when she is still to open the messages app.
                    Log.i(TAG, "Asked her to press Send, with the ring round \"${eyes.pointedLabel}\"")
                    toldNotDone = true
                    tell("ahead", HelperPrompt.aheadOfHer(eyes.pointedLabel.orEmpty()), afterSpeaking = false)
                } else if (!turnTools && !unreadable && !garbled && said.isNotBlank() && !said.trimEnd().endsWith("?") && eyes != null && !eyes.isPointing &&
                    eyes.frontPackage() != packageName && HelperRules.asksToSee(herWords.toString())
                ) {
                    Log.i(TAG, "Said it had shown her something without doing anything")
                    tell("show", HelperPrompt.NOT_SHOWN, afterSpeaking = false)
                } else if (!toldNotDone && !leaving && !garbled && !unreadable && tools.moreThatWay != null && HelperRules.saysNotThere(said)) {
                    Log.i(TAG, "Said something isn't there without looking further ${tools.moreThatWay}")
                    toldNotDone = true
                    tell("further", HelperPrompt.lookFurther(tools.moreThatWay.orEmpty()), afterSpeaking = false)
                } else if (!toldNotDone && !leaving && !garbled && !unreadable && (HelperRules.saysItWill(said) || !turnTools && HelperRules.promises(said))) {
                    Log.i(TAG, "Said it would do something and stopped")
                    trouble(Trouble.NOT_DONE)
                    toldNotDone = true
                    tell("promise", HelperPrompt.NOT_DONE, afterSpeaking = false)
                } else if (!toldNotDone && !leaving && !garbled && toolJobs.isEmpty() && said.isNotBlank() && '?' !in said && herWords.isNotBlank() && tools.isReadyToSend && !HelperRules.turnsAway(herWords.toString())) {
                    Log.i(TAG, "Left her message waiting without asking about it")
                    toldNotDone = true
                    tell("waiting", HelperPrompt.WAITING, afterSpeaking = false)
                }
                if (asks && tools.way == true && eyes != null) noteAsked(eyes, ringThisTurn)
                if (garbled) tell("garbled", cutShort, afterSpeaking = false)
                if (turnWords.isNotEmpty()) cutOff = false
                if (turnWords.isNotEmpty()) tools.moreThatWay = null
                // An empty turn is only one that was cut off, with the answer still to come.
                if (turnWords.isNotEmpty() || turnTools || garbled) tools.answered()
                garbled = false
                muted = false
                ringThisTurn = false
                claimChecked = false
                clearChecked = false
                if (turnWords.isNotBlank()) {
                    lastTurn = turnWords.toString()
                    remember("You", lastTurn)
                }
                turnOver = true
                holdAgain()
                turnWords.clear()
                turnTools = false
                if (jobOver) startAfresh(key)
            }
            is LiveEvent.ToolCalls -> {
                inNewTurn()
                askedInTurn++
                heardHer()
                garbled = false
                muted = false
                claimChecked = false
                clearChecked = false
                owesReplySince = 0L
                runTools(event.calls)
            }
            is LiveEvent.ToolCancelled -> {
                // Asked for again, it is done from the start, as nothing came of this one. The new one waits for this to stop.
                doing.values.removeAll(event.ids.toSet())
                val stopped = event.ids.mapNotNull { toolJobs.remove(it) }.onEach { it.cancel() }
                // As when she says "Yes", stops for breath, and says "press Send" as well.
                if (stopped.isNotEmpty()) scope.launch {
                    stopped.forEach { it.join() }
                    consent.giveBack(ScreenHelper.running?.pressedAt ?: 0L)
                }
            }
            is LiveEvent.Resumable -> handle = event.handle
            is LiveEvent.GoAway -> {
                Log.i(TAG, "Connection ending in ${event.timeLeft}: moving to a new one")
                reconnect(key, dropped = false)
            }
            is LiveEvent.Usage -> {
                Log.d(TAG, "Tokens so far: ${event.totalTokens}")
                inMind = event.totalTokens / (askedInTurn + 1)
                if (turnOver && jobOver) startAfresh(key)
            }
            is Closed -> if (!event.byUs && !finishing) {
                if (leaving) return finish("the connection closing")
                if (!everReady) {
                    val next = others.firstOrNull()
                    if (event.code in MODEL_REFUSED) app.store.noteHelperRefused(attempt.name, System.currentTimeMillis())
                    // Not for no internet, where none would work. A wrong key is refused by every model in turn.
                    if (next != null && event.code in MODEL_REFUSED) {
                        Log.i(TAG, "${attempt.name} refused (${event.code} ${event.reason.take(80)}), trying ${next.name}")
                        attempt = next
                        others = others.drop(1)
                        connect(key)
                    } else {
                        fail("connection ${event.code} ${event.reason}", "Sorry, the helper can't connect right now. Please try again later.")
                    }
                } else {
                    // Refused before it got going again: the earlier session can't be carried on, so it starts afresh.
                    if (!ready) handle = null
                    reconnect(key, noInternet = event.code == NO_INTERNET)
                }
            }
        }
    }

    /** When it was last known to have a connection, while it is trying to get one back. */
    private var lostAt = 0L

    /** The internet at home often goes for half a minute and comes back, so with [noInternet] it is given that long. */
    private fun reconnect(key: String, dropped: Boolean = true, noInternet: Boolean = false) {
        if (finishing) return
        resumeAfterDrop = dropped
        if (dropped) trouble(Trouble.DROPPED)
        val now = SystemClock.elapsedRealtime()
        if (reconnects == 0) lostAt = now
        if (++reconnects > MAX_RECONNECTS && !(noInternet && now - lostAt < LOST_MS)) {
            return fail("lost the connection", "Sorry, the helper has lost its connection. Please try again later.")
        }
        Helper.set(HelperState.RECONNECTING)
        val old = session
        session = null
        ready = false
        old?.close()
        scope.launch {
            delay(500L * minOf(reconnects, 5))
            if (!finishing) connect(key)
        }
    }

    /**
     * Runs what Gemini asked for, one at a time in the order asked, as each changes what the next one sees. They are
     * answered all together at the end: given one answer early, it says the rest is done before it is.
     */
    private fun runTools(calls: List<LiveEvent.ToolCall>) {
        calls.find { it.name == "stop_helper" }?.let { stop ->
            // Nothing can cancel this one. It is only answered if it still has to say goodbye.
            Log.i(TAG, "Tool stop_helper")
            leave("she said goodbye")
            if (turnWords.isNotEmpty()) saidGoodbye = true
            else session?.send(LiveProtocol.toolResponses(listOf(stop to JSONObject().put("result", "Say a very short goodbye now."))))
            return
        }
        // The answer has the one thing to ask or tell her next. It often asks something of its own while it waits for that,
        // so that she is asked twice, or two things at once. If she hasn't heard any of it yet, she isn't going to.
        val hush = calls.all { it.name == "write_message" } && synchronized(held) { !letOut.also { heard -> if (!heard) held.clear() } }
        val hushedAt = SystemClock.elapsedRealtime()
        if (hush) {
            muted = true
            itsWords.clear().append(' ')
            turnWords.clear()
        } else letGo()
        turnTools = true
        aside?.cancel()
        toolsSinceHer = true
        var said = turnWords.toString().trim()
        val alreadySaid = said.isNotEmpty()
        var alreadyAsked = false
        // Nothing new is started once she has asked to stop.
        if (leaving) return
        lastWorkAt = SystemClock.elapsedRealtime()
        // It sometimes asks for the same thing again before the first has finished, which could send something twice.
        val repeats = calls.filter { it.name in ONCE_AT_A_TIME && doing.putIfAbsent(it.same, it.id) != null }
        val asker = session
        val job = scope.launch {
            val answers = oneAtATime.withLock {
                tools.startTelling()
                calls.map { call ->
                    Log.i(TAG, "Tool ${call.name} ${call.args}")
                    val result = if (call in repeats) JSONObject().put("result", "Not done again: you had already asked for this. Go by the answer you got to that.")
                    else if (call.name in WAITS_FOR_HER && tools.way != true && HelperRules.asksWhichWay(turnWords.toString())) {
                        JSONObject().put("error", "NOT done: you have only just asked whether to do it for her or guide her. Say nothing more, and wait for her answer.")
                    } else tools.run(call.name, call.args)
                    if (call.name in SHOWS && !result.has("error") || ScreenHelper.running?.isPointing == true) ringThisTurn = true
                    if (call.name == "highlight" && !result.has("error")) {
                        ringThisTurn = true
                        // Its words are written down a little after it says them, so what it has told her may still be coming in.
                        if (alreadySaid) said = wholeSentence()
                        // Not if all it has said is that it would love to help.
                        if (HelperRules.asksHerToPress(said)) result.put("result", "The ring is showing. You have already told her what to press, so say nothing more and wait.")
                        else if (alreadySaid && said.last() !in ".!?") result.put("result", "The ring is showing. You were part way through telling her, and she heard: \"…${said.takeLast(80)}\". Say only the rest of that sentence, never any of it again, then wait.")
                    } else if (alreadySaid && result.optBoolean("asks") && wholeSentence().also { said = it }.endsWith("?")) {
                        // She has just been asked, and would hear the same question twice.
                        result.put("result", "${result.optString("result").substringBefore('.')}. You have already asked her, so say nothing more and wait for her answer. Then call write_message with it, word for word, even if it is a question or sounds as if she is talking to you. Never answer it.")
                        alreadyAsked = true
                    } else if (alreadySaid) {
                        result.put("already_said", "She has just heard you say: \"${HelperRules.clip(said, 200)}\". Don't say any of that again: only what is new, or nothing.")
                    }
                    Log.i(TAG, "Tool ${call.name} -> ${result.toString().take(400)}")
                    call to result
                }
            }
            lastWorkAt = SystemClock.elapsedRealtime()
            unreadable = ScreenHelper.running?.isHidden == true
            owesReplySince = lastWorkAt
            var silent = false
            if (alreadyAsked) {
                heardOut()
                muted = true
            }
            // She has been told what to press, and telling it to say no more doesn't always stop it saying so again.
            if (HelperRules.asksHerToPress(said) && said.last() in ".!" && answers.all { (call, result) -> call.name == "highlight" && !result.has("error") }) {
                heardOut()
                muted = true
                silent = LiveProtocol.takesUpdates(attempt.model)
            }
            if (!isActive) return@launch
            matchTools()
            // A new connection didn't ask for this, and would be closed for answering before it was ready.
            if (hush) {
                // Until it has finished with what it was saying, that can't be told from what it says next.
                val giveUp = SystemClock.elapsedRealtime() + SENTENCE_MS
                while (SystemClock.elapsedRealtime().let { it < giveUp && it - maxOf(lastSoundAt, hushedAt) < HUSH_MS }) delay(30)
                muted = false
            }
            if (session === asker) {
                session?.send(LiveProtocol.toolResponses(answers, silent))
                tools.hasTold()
            } else tell("done", "[App: What you had asked for before the connection dropped has been done: ${HelperRules.clip(answers.joinToString { (call, result) -> "${call.name}: ${result.optString("result").ifEmpty { result.optString("error") }}" }, 600)}]")
        }
        calls.forEach { toolJobs[it.id] = job }
        job.invokeOnCompletion {
            if (hush) muted = false
            calls.forEach { toolJobs.remove(it.id) }
            (calls - repeats.toSet()).forEach { doing.remove(it.same, it.id) }
        }
    }

    /** The sound of what it says comes a second or two after the words, and she should hear it to the end. */
    private suspend fun heardOut() {
        val giveUp = SystemClock.elapsedRealtime() + SENTENCE_MS
        while (SystemClock.elapsedRealtime().let { it < giveUp && it - lastSoundAt < PAUSE_MS }) delay(50)
    }

    /** Shows whether it is speaking, thinking or listening, soon enough after it changes for her to know when to talk. */
    private suspend fun showDoing() {
        while (scope.isActive && !finishing) {
            delay(SHOW_MS)
            if (!ready) continue
            val thinking = toolJobs.isNotEmpty() || aboutToReply() && SystemClock.elapsedRealtime() - lastHerAt > SHE_MAY_GO_ON_MS
            Helper.set(if (audio.speaking) HelperState.SPEAKING else if (thinking) HelperState.WORKING else HelperState.LISTENING)
        }
    }

    /** Once a second: whether she has gone quiet, and whether a call has started. */
    private suspend fun tick() {
        val audioManager = getSystemService(AudioManager::class.java)
        while (scope.isActive && !finishing) {
            delay(1000)
            val now = SystemClock.elapsedRealtime()
            val speaking = audio.speaking
            if (speaking || toolJobs.isNotEmpty()) lastWorkAt = now
            if (audioManager != null && audioManager.mode in CALL_MODES) return finish("a call")
            if (leaving) continue
            if (unreadable && toolJobs.isEmpty() && ScreenHelper.running?.isHidden == false) {
                unreadable = false
                Log.i(TAG, "What Android hid has gone")
                noteTouch()
                tell("question") { HelperPrompt.with(HelperPrompt.QUESTION_GONE, tools.screenNow(0L)) }
            }
            lookAgain(now, speaking)
            if (goodbyeAt > 0 && now - goodbyeAt > GOODBYE_MS && !speaking) return finish("nobody was talking")

            // Half a sentence can leave Gemini waiting for the rest of it, and her waiting for Gemini.
            if (ready && !speaking && !nudged && toolJobs.isEmpty() && !turnTools && herWords.isNotBlank() && itsWords.isBlank() && now - lastHerAt in NUDGE_MS..REMINDER_MS && telling?.isActive != true) {
                nudged = true
                Log.i(TAG, "No answer to her yet: nudged")
                session?.send(LiveProtocol.note(HelperPrompt.unanswered(herWords.toString().trim(), HelperRules.lastQuestion(lastAsked)), reply = true))
            }

            // Quiet counts from when she last spoke or touched something, not from Gemini's own reminders.
            val quiet = now - maxOf(lastHerAt, if (reminders == 0) lastWorkAt else 0L)
            val due = (quiet / REMINDER_MS).toInt()
            if (ready && !speaking && toolJobs.isEmpty() && due > reminders && goodbyeAt == 0L) {
                reminders = due
                Log.i(TAG, "Quiet for $due minute(s)")
                muted = false
                session?.send(LiveProtocol.note(HelperPrompt.reminder(due, QUIET_MINUTES), reply = true))
                if (due >= QUIET_MINUTES) goodbyeAt = now
            }
        }
    }

    private fun noteAsked(eyes: ScreenHelper, ringed: Boolean) {
        askedAt = SystemClock.elapsedRealtime()
        scope.launch(Dispatchers.Main) { wordsWhenAsked = if (ringed) eyes.pointedWords else eyes.wordsNow() }
    }

    /** If the screen has changed since it asked her to press something and nothing was made of it, it is told, or she would wait for ever. */
    private suspend fun lookAgain(now: Long, speaking: Boolean) {
        val eyes = ScreenHelper.running ?: return
        if (askedAt == 0L || now - askedAt < LOOK_AGAIN_MS || !ready || speaking || toolJobs.isNotEmpty() || unreadable || !eyes.isIdle) return
        val words = withContext(Dispatchers.Main) { eyes.wordsNow() }
        if (askedAt == 0L) return
        if (HelperChecks.movedOn(wordsWhenAsked, words)) {
            Log.i(TAG, "The screen has changed since it asked, and nothing was made of it")
            tell("pressed") { tools.wentOn("", 0L)?.let { HelperPrompt.next("The screen has changed.", it) } ?: HelperPrompt.with(HelperPrompt.MOVED_ON, tools.screenNow(0L)) }
        } else askedAt = now - LOOK_AGAIN_MS / 2
    }

    fun noteTouch() {
        lastHerAt = SystemClock.elapsedRealtime()
        if (reminders > 0 && goodbyeAt == 0L) reminders = 0
    }

    val isWorking get() = toolJobs.isNotEmpty()

    fun highlightPressed(label: String, pressed: Boolean, app: String, instead: String?, at: Long) {
        // When something the helper did itself changed the screen, the result already says so.
        if (!pressed && toolJobs.isNotEmpty()) return
        noteTouch()
        Log.i(TAG, if (pressed) "She pressed \"$label\"" else "The screen changed under \"$label\", now $app, pressed instead: $instead")
        tell("pressed") {
            (if (instead.isNullOrBlank()) tools.wentOn(label, at)?.let { HelperPrompt.next(if (pressed) "She pressed \"${HelperRules.clip(label, 60)}\"." else "The screen has changed.", it) } else null)
                ?: HelperPrompt.with(HelperPrompt.pressed(label, pressed, app, instead), tools.screenNow(at))
        }
    }

    /** Waiting to see whether she types in the box she has pressed. */
    private var typeNow: Job? = null

    fun boxNews(name: String, news: BoxNews, passedOver: List<String>, empty: List<String>) {
        noteTouch()
        Log.i(TAG, "Box \"$name\": $news, passed over $passedOver")
        typeNow?.cancel()
        // Left in silence, she may not be sure that she has pressed the right thing.
        if (tools.isGuidingErrand && news == BoxNews.Pressed) typeNow = scope.launch {
            val since = lastHerAt
            delay(TYPE_NOW_MS)
            if (lastHerAt == since && toolJobs.isEmpty() && !audio.speaking && tools.isStillEmpty(name)) tell(name, afterSpeaking = true) { HelperPrompt.typeNow(name) }
            // The app can't see her type a text, only that Send is there and she has stopped.
            while (tools.isTypingText) {
                delay(1000)
                if (toolJobs.isNotEmpty() || audio.speaking || !tools.hasStoppedTyping()) continue
                Log.i(TAG, "She has stopped typing her text")
                return@launch tell("pressed", afterSpeaking = true) { tools.wentOn("", 0L)?.let { HelperPrompt.next("She has stopped typing.", it) } }
            }
        }
        if (tools.isGuidingErrand) return tell(name, afterSpeaking = true) {
            when (val next = tools.boxDone(name, news)) {
                "" -> null
                null -> HelperPrompt.with(HelperPrompt.box(name, news, passedOver, empty), tools.screenNow(0L))
                else -> HelperPrompt.next("", next)
            }
        }
        // She has been asked for it or told what to type already, and would only hear it all again.
        if (news == BoxNews.Pressed && passedOver.isEmpty() && HelperRules.hasAskedFor(turnWords.toString().ifBlank { lastTurn })) return
        tell(name, afterSpeaking = true) {
            HelperPrompt.box(name, news, passedOver, empty).let { if (news is BoxNews.Done || news == BoxNews.GoneEmpty) HelperPrompt.with(it, tools.screenNow(0L)) else it }
        }
    }

    /** What should go in the box called [name], "" if it is to be emptied, or null if that isn't known. */
    fun expectedIn(name: String): String? = tools.errand?.let { job -> job.partFor(name)?.let { job.words(it) ?: "".takeIf { _ -> it in job.changed } } }

    private var arrivedAt = 0L

    /** Told between turns, so that it is neither talked over nor set talking by it. */
    fun arrived(app: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - arrivedAt < ARRIVED_MS) return
        arrivedAt = now
        Log.i(TAG, "$app has something new")
        tools.arrived = "in $app, at ${android.text.format.DateFormat.format("H:mm", System.currentTimeMillis())}"
        scope.launch {
            while (!ready || toolJobs.isNotEmpty() || audio.speaking || aboutToReply()) delay(100)
            if (!leaving && !finishing) session?.send(LiveProtocol.note(HelperPrompt.arrived(app), reply = false))
        }
    }

    /** Once she has asked for something, so that pressing Home before that doesn't set it talking. */
    fun navPressed(button: String) {
        noteTouch()
        if (herWords.isEmpty()) return
        Log.i(TAG, "She pressed $button")
        val at = SystemClock.elapsedRealtime()
        tell("pressed") {
            tools.wentOn("", at)?.let { HelperPrompt.next("She pressed the big $button button.", it) } ?: HelperPrompt.with(HelperPrompt.navPressed(button), tools.screenNow(at))
        }
    }

    /** What Gemini hasn't been told yet, by what it is about, so newer news replaces older. Worked out as it is told, so it is never out of date. */
    private val untold = linkedMapOf<String, suspend () -> String?>()
    @Volatile private var telling: Job? = null

    /** What it has said, once the sentence it is in the middle of has all been written down, or no more of it comes. */
    private suspend fun wholeSentence(): String {
        var words = turnWords.toString().trim()
        val giveUp = SystemClock.elapsedRealtime() + SENTENCE_MS
        var grewAt = SystemClock.elapsedRealtime()
        while (words.isNotEmpty() && words.last() !in ".!?" && SystemClock.elapsedRealtime().let { it < giveUp && it - grewAt < PAUSE_MS }) {
            delay(50)
            val now = turnWords.toString().trim()
            if (now != words) grewAt = SystemClock.elapsedRealtime()
            words = now
        }
        return words
    }

    private fun tell(about: String, note: String, afterSpeaking: Boolean = false) = tell(about, afterSpeaking) { note }

    /** Tells Gemini something has happened, once it has finished what it is doing, so the news isn't lost. */
    private fun tell(about: String, afterSpeaking: Boolean = false, note: suspend () -> String?) {
        if (leaving) return
        askedAt = 0L
        synchronized(untold) {
            untold.remove(about)
            untold[about] = note
        }
        telling?.cancel()
        telling = scope.launch {
            while (!ready || toolJobs.isNotEmpty() || (afterSpeaking && audio.speaking) || aboutToReply()) delay(200)
            val waiting = synchronized(untold) { untold.toMap() }
            tools.startTelling()
            val silently = waiting.isNotEmpty() && SILENT.containsAll(waiting.keys)
            // Cut off here by newer news, all of it is worked out again.
            val notes = waiting.values.mapNotNull { it() }.joinToString("\n")
            synchronized(untold) { waiting.forEach { (key, value) -> if (untold[key] === value) untold.remove(key) } }
            if (ScreenHelper.running?.isPointing == true) ringThisTurn = true
            // What it has been told of may be what it says is done.
            if (waiting.isNotEmpty()) toolsSinceHer = true
            matchTools()
            // She has heard it already, so whatever it says as it adds the ring or moves the page needn't be heard.
            if (waiting.isNotEmpty()) muted = silently
            if (notes.isNotEmpty()) session?.let {
                it.send(LiveProtocol.note(notes, reply = true))
                tools.hasTold()
            }
        }
    }

    /** Telling it something now would stop it answering her, or cut off what it was about to say about a tool's answer. */
    private fun aboutToReply() = owesReplySince.let { it > 0 && SystemClock.elapsedRealtime() - it < REPLY_WAIT_MS }

    /** The start of what it is saying, kept back until there are words enough to see whether she should hear it. */
    private val held = mutableListOf<ByteArray>()
    private var heldSince = 0L
    /** She is hearing this turn, so there is nothing to keep back. */
    private var letOut = false

    /**
     * With nothing done since she spoke, it may be about to claim that something has been, or to answer the message she wants
     * written. Its sound comes faster than it is played, so waiting for the first few words is hardly noticed.
     */
    private fun playOnceSure(pcm: ByteArray) = synchronized(held) {
        val now = SystemClock.elapsedRealtime()
        if (held.isEmpty()) heldSince = now
        held += pcm
        val doubtful = !toolsSinceHer && !turnTools && herWords.isNotEmpty() && !leaving && turnWords.length < SURE_LETTERS
        if (letOut || !doubtful || now - heldSince > if (HelperRules.asksWhatToWrite(lastAsked)) HOLD_MESSAGE_MS else HOLD_MS) letGo()
    }

    private fun letGo() = synchronized(held) {
        held.forEach(audio::play)
        held.clear()
        letOut = true
    }

    private fun holdAgain() = synchronized(held) {
        held.clear()
        letOut = false
    }

    /** Stops it part way through a reply she shouldn't hear the rest of, and tells it [why] once it has finished. */
    private fun cutReplyShort(why: String) {
        garbled = true
        cutShort = why
        synchronized(held) {
            // All of it is still here, so she has heard none.
            if (held.isNotEmpty() && !letOut) Log.i(TAG, "None of that was heard") else audio.flush()
            held.clear()
        }
        // None of it counts as something she was asked.
        itsWords.clear().append(' ')
        turnWords.clear()
    }

    /** Puts the ring round what it is asking her to press as it says it, if it hasn't asked for one itself. */
    private fun ringWhatItSays() {
        val eyes = ScreenHelper.running ?: return
        val said = turnWords.toString()
        if (ringThisTurn || unreadable || tools.way == false || toolJobs.isNotEmpty() || !HelperRules.asksHerToPress(said)) return
        // The name of it has to be all there: "Close" may be the start of "Close tab".
        if (!said.trimEnd().last().let { it in ".,!;" } && said.takeLast(LATER_WORDS).count { it == ' ' } < 2) return
        scope.launch(Dispatchers.Main) {
            if (ringThisTurn) return@launch
            val label = runCatching { eyes.pointAt(said) }.getOrNull() ?: return@launch
            ringThisTurn = true
            Log.i(TAG, "Ring put round \"$label\", going by what it said")
        }
    }

    fun typed(text: String) {
        muted = false
        toldNotDone = false
        claimsCut = 0
        clearChecked = false
        toolsSinceHer = false
        nudged = false
        holdAgain()
        answersCut = false
        offersCut = 0
        ringThisTurn = false
        askedAt = 0L
        owesReplySince = SystemClock.elapsedRealtime()
        consent.startsAnswering(itsWords.toString())
        lastAsked = itsWords.toString()
        consent.hears(text)
        herWords.clear().append(text)
        itsWords.clear()
        lastHerAt = SystemClock.elapsedRealtime()
        Log.i(TAG, "Her (typed): $text")
        session?.send(LiveProtocol.text(text))
    }

    /** When it says it has typed something, sees whether it is there, soon enough to stop her being asked to send nothing. */
    private fun checkItIsTyped() {
        val eyes = ScreenHelper.running ?: return
        val said = turnWords.toString()
        if (claimChecked || claimsCut >= MAX_CLAIMS_CUT || unreadable || toolJobs.isNotEmpty() || !HelperChecks.claimIsWhole(said)) return
        claimChecked = true
        scope.launch(Dispatchers.Main) {
            val boxes = eyes.read().boxes
            if (!HelperChecks.claimsWhatIsNotThere(said, boxes, tools.entries) || toolJobs.isNotEmpty() || leaving) return@launch
            Log.i(TAG, "Said it had typed something that isn't there: cut short")
            trouble(Trouble.NOT_TYPED, tools.errand?.kind?.called)
            claimsCut++
            if (turnWords.isEmpty()) tell("typed", HelperPrompt.NOT_TYPED, afterSpeaking = false) else cutReplyShort(HelperPrompt.NOT_TYPED)
        }
    }

    /** When it says a message has gone that the app knows hasn't, she mustn't be left believing it. */
    private fun checkItIsSent() {
        if (claimsCut >= MAX_CLAIMS_CUT || garbled || leaving || toolJobs.isNotEmpty() || !tools.isUnsent || !HelperRules.saysSent(turnWords.toString())) return
        Log.i(TAG, "Said it had sent something that hasn't gone: cut short")
        trouble(Trouble.NOT_SENT, tools.errand?.kind?.called)
        claimsCut++
        cutReplyShort(HelperPrompt.NOT_SENT)
    }

    /** The same for saying that the words have been deleted or changed, when they are still there. */
    private fun checkItIsChanged() {
        if (clearChecked || claimsCut >= MAX_CLAIMS_CUT || garbled || leaving || toolJobs.isNotEmpty() || tools.errand == null) return
        val said = turnWords.toString()
        val cleared = HelperRules.saysCleared(said)
        // Asked whether it has been, it may only be saying so.
        val changed = !cleared && !toolsSinceHer && tools.isUnsent && HelperRules.saysChanged(said) && !herWords.contains('?')
        if (!cleared && !changed) return
        clearChecked = true
        scope.launch {
            if (cleared && tools.stillWritten().isNullOrBlank() || toolJobs.isNotEmpty() || leaving) return@launch
            Log.i(TAG, "Said it had ${if (cleared) "deleted" else "changed"} words that are still there: cut short")
            trouble(Trouble.NOT_CLEARED, tools.errand?.kind?.called)
            claimsCut++
            val note = if (cleared) HelperPrompt.NOT_CLEARED else HelperPrompt.NOT_CHANGED
            if (turnWords.isEmpty()) tell("cleared", note, afterSpeaking = false) else cutReplyShort(note)
        }
    }

    /** Nothing has been done since she spoke, so it can't have been: saying so is worse than not doing it. */
    private fun checkItDidIt() {
        if (clearChecked || claimsCut >= MAX_CLAIMS_CUT || garbled || leaving || toolsSinceHer || turnTools || toolJobs.isNotEmpty()) return
        if (HelperRules.asksToBeShown(herWords.toString()) && HelperRules.saysOnScreen(turnWords.toString()) && tools.canShow) {
            Log.i(TAG, "Said it was on the screen, without showing her: cut short")
            trouble(Trouble.NOT_DONE)
            claimsCut++
            return cutReplyShort(HelperPrompt.NOTHING_SHOWN)
        }
        if (!HelperRules.saysItDidIt(turnWords.toString()) || HelperRules.asksIfDone(herWords.toString()) || HelperRules.asksAgain(herWords.toString())) return
        // It is there, waiting to be sent, so saying so again is only the truth.
        if (tools.isUnsent && HelperRules.saysWritten(turnWords.toString())) return
        Log.i(TAG, "Said it had done something, without doing anything: cut short")
        trouble(Trouble.NOT_DONE)
        claimsCut++
        cutReplyShort(HelperPrompt.NOTHING_DONE)
    }

    /** What she says when asked what to write is for someone else, so she mustn't be answered as if she had said it to the helper. */
    private fun checkItIsForHer(over: Boolean = false) {
        if (answersCut || garbled || leaving || !HelperRules.asksWhatToWrite(lastAsked)) return
        // Doing nothing with what she said is as wrong as chatting back, whatever it says instead.
        val leftOut = !turnTools && toolJobs.isEmpty() && tools.way != true && HelperRules.passesOver(turnWords.toString(), herWords.toString(), over)
        if (!leftOut && !HelperRules.answersHer(turnWords.toString(), herWords.toString())) return
        Log.i(TAG, "Answered what she wants to write: cut short")
        trouble(Trouble.ANSWERED, tools.errand?.kind?.called)
        answersCut = true
        cutReplyShort(HelperPrompt.answered(herWords.toString().trim()))
    }
    @Volatile private var answersCut = false

    override fun sendPicture(jpeg: ByteArray) {
        session?.send(LiveProtocol.image(jpeg))
    }

    override val lastSaid get() = herWords.toString()
    override val saidLately get() = synchronized(talk) { talk.filter { it.startsWith("She: ") }.joinToString(" ") { it.removePrefix("She: ") } } + " " + herWords

    @Volatile override var lastAsked = ""
        private set

    /** What she said can arrive written down a moment after Gemini has acted on it. */
    override suspend fun agreedTo(what: String, around: List<String>): Boolean {
        repeat(WORDS_TRIES) {
            if (consent.covers(what, SystemClock.elapsedRealtime(), around)) return true
            delay(200)
        }
        Log.i(TAG, "No clear yes to \"$what\"")
        return false
    }

    override suspend fun decide(ask: Ask, jpeg: ByteArray?, careful: Boolean): JSONObject? = thinker?.decide(ask, jpeg, careful)

    private var aside: Job? = null

    override fun meanwhile(what: suspend () -> Unit) {
        aside?.cancel()
        aside = scope.launch { what() }
    }

    override fun trouble(what: Trouble, during: String?) = app.store.noteTrouble(what, during, System.currentTimeMillis())

    /** Acts on what she has just said once it is all in. Stops as soon as she asks, whatever Gemini makes of it: a stray sound could have it chatting on instead. */
    private fun heardHer() {
        val said = herWords.toString()
        val writing = HelperRules.asksWhatToWrite(lastAsked)
        if (!leaving && HelperRules.asksToStop(said) && !(writing && HelperRules.isFarewell(said))) leave("she asked it to stop")
        if (said == choiceHeard) return
        choiceHeard = said
        tools.sheSpoke(said)
        remember("She", said)
        // The button is there to be seen before she has been told of it. In a message, it may only be news.
        if (!writing && tools.errand == null && HelperRules.isEmergency(said)) {
            Log.i(TAG, "She may be hurt or in danger")
            scope.launch { tools.showSos() }
        }
        // What she says counts even if Gemini doesn't pass it on.
        HelperRules.wantsGuiding(said)?.takeUnless { writing && !HelperRules.asksWhichWay(lastAsked) }?.let {
            tools.way = it
            Log.i(TAG, if (it) "She wants to be guided" else "She wants it done for her")
        }
    }

    private var choiceHeard = ""

    /** Lets it finish one goodbye, then ends. Nothing she or the room says from here on is sent. */
    private fun leave(why: String) {
        if (leaving || finishing) return
        leaving = true
        Log.i(TAG, "Leaving: $why")
        telling?.cancel()
        toolJobs.values.forEach { it.cancel() }
        scope.launch {
            val latest = SystemClock.elapsedRealtime() + LEAVE_MS
            while (SystemClock.elapsedRealtime() < latest && !(saidGoodbye && !audio.speaking)) delay(100)
            finish(why)
        }
    }

    override fun stopNow(why: String) = finish(why)

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) =
            finish(if (intent.action == Intent.ACTION_DREAMING_STARTED) "the screensaver" else "the screen turning off")
    }

    /** Android can be several seconds late in saying the screen is off, and it mustn't go on listening until then. */
    private suspend fun watchScreen() {
        val power = getSystemService(PowerManager::class.java) ?: return
        while (scope.isActive && !finishing) {
            if (!power.isInteractive) return finish("the screen turning off")
            delay(SCREEN_CHECK_MS)
        }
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
        dropSpare()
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
        trouble(Trouble.NO_START)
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
        const val LATELY = 1200
        const val LATER_WORDS = 12
        /** How much it may be holding before a new conversation is worth it. One starts with about 14,000. */
        const val FRESH_AT = 25_000
        /** The longest a new conversation is kept waiting to take over. */
        const val SPARE_MS = 90_000L
        const val TALK_KEPT = 8
        const val MAX_OFFERS_CUT = 4
        const val MAX_CLAIMS_CUT = 2
        /** The longest it waits for a sentence to finish being written down, and for the next word of it. */
        const val SENTENCE_MS = 5000L
        const val PAUSE_MS = 1500L
        /** How long after asking her to press something it checks that it hasn't missed her doing it. */
        const val LOOK_AGAIN_MS = 10_000L
        val SHOWS = setOf("find_on_page", "show_whole")
        val SILENT = setOf("ring", "show")
        /** The longest it is waited for to start answering before being told something else. */
        const val REPLY_WAIT_MS = 5000L
        const val NUDGE_MS = 8000L
        const val TAG = "Helper"
        val ONCE_AT_A_TIME = setOf("press", "type_text", "go_back", "contact_person", "press_enter", "press_place", "write_message", "set_alarm", "set_timer", "add_to_calendar", "play", "do_job", "look_up")
        /** Nothing is opened, pressed or pointed at until she has said whether she wants it done or to be guided. */
        val WAITS_FOR_HER = setOf("press", "press_place", "press_enter", "type_text", "highlight", "open_app", "write_text", "write_message", "do_job", "set_alarm")
        const val WORDS_TRIES = 8
        const val SCREEN_CHECK_MS = 300L
        const val SURE_LETTERS = 40
        const val HOLD_MS = 700L
        const val SHOW_MS = 200L
        /** Slow enough for someone looking for the first letter. */
        const val TYPE_NOW_MS = 10_000L
        const val SHE_MAY_GO_ON_MS = 600L
        /** Quiet for this long means it has finished what it was saying as it asked for something. */
        const val HUSH_MS = 300L
        const val HOLD_MESSAGE_MS = 2500L
        const val CHANNEL = "helper"
        const val NOTIFICATION_ID = 7
        const val ACTION_STOP = "com.oldlauncher.app.STOP_HELPER"
        const val MAX_RECONNECTS = 3
        const val LOST_MS = 45_000L
        const val ARRIVED_MS = 20_000L
        const val NO_INTERNET = -1
        const val REMINDER_MS = 60_000L
        const val QUIET_MINUTES = 3
        const val GOODBYE_MS = 20_000L
        /** The longest a goodbye can take. */
        const val LEAVE_MS = 8_000L

        /** Out of allowance, or a model this key can't use or that doesn't take these settings. */
        val MODEL_REFUSED = setOf(1007, 1008, 1011)

        val CALL_MODES = setOf(AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION) +
            (if (Build.VERSION.SDK_INT >= 30) setOf(AudioManager.MODE_CALL_SCREENING) else emptySet())
    }
}
