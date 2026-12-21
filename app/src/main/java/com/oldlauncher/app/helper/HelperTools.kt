package com.oldlauncher.app.helper

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.ContactsContract
import android.provider.Settings
import android.provider.Telephony
import android.util.Log
import com.oldlauncher.app.BRIGHTNESS_LEVELS
import com.oldlauncher.app.Brightness
import com.oldlauncher.app.Method
import com.oldlauncher.app.Reach
import com.oldlauncher.app.Volume
import com.oldlauncher.app.app
import com.oldlauncher.app.cleanUrl
import com.oldlauncher.app.has
import com.oldlauncher.app.openWebPage
import com.oldlauncher.app.helper.LiveProtocol.Param
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress

/** What the tools need from the running helper. */
interface HelperHost {
    /** Sends a picture of the screen for Gemini to look at. */
    fun sendPicture(jpeg: ByteArray)

    /** Ends it now, as a call is about to start. */
    fun stopNow(why: String)

    /** Whether she has really said yes to [what], going by what was asked and what she said. */
    suspend fun agreedTo(what: String): Boolean

    /** What she last said, for working out what to do next. */
    val lastSaid: String

    /** What the helper itself had been saying when she last started to speak. */
    val lastAsked: String

    /** Asks a slower model that reasons better. Null if it couldn't answer. */
    suspend fun think(question: String, jpeg: ByteArray?): String?
}

/** The things Gemini can ask the tablet to do. */
class HelperTools(private val context: Context, private val host: HelperHost) {
    private val screen get() = ScreenHelper.running

    /** Whether she chose to be guided, so she does all the pressing and typing. Null until she has said. */
    @Volatile var way: Boolean? = null
    private val guiding get() = way == true

    /** She has asked for this one step to be done for her, though she is being guided. */
    @Volatile private var stepAsked = false
    /** She has said she has done what she was shown, which counts for more than what the screen seems to say. */
    @Volatile private var saidDone = false
    @Volatile private var saidRight = false

    /** What it has really typed for her, for checking what it says it has. */
    @Volatile var entries = emptyList<HelperChecks.Entry>()
        private set

    /** The job being done, if it is more than a step or two. */
    @Volatile var goal: Goal? = null
        private set
    /** Whether the job has been checked at its end, so the next thing she says may be about something new. */
    @Volatile private var checked = false
    private val stuck = StuckWatch()

    /** The last few things done, for [HelperThinker]. */
    private val steps = ArrayDeque<String>()
    private var pictureSent = false

    fun declarations(canSee: Boolean): JSONArray = JSONArray().apply {
        val agreed = Param("she_agreed", "BOOLEAN", "True only once you have asked her about exactly this and she has said yes. This is checked against what she said.", required = false)
        val leaveEmpty = Param("leave_empty", "BOOLEAN", "True only if she has said she wants to leave the empty text box empty.", required = false)
        val named = Param("name", "STRING", "Its words, exactly as look_at_screen listed them, such as \"Gmail\". This checks you have the right number.")
        if (canSee) {
            put(LiveProtocol.function("look_at_screen", "Lists what is on the screen now, numbered, with where each thing is.",
                listOf(Param("picture", "BOOLEAN", "Also send a picture of the screen. Use when the list isn't enough.", required = false))))
            put(LiveProtocol.function("start_job", "Call this at the start of any job, once she has said whether she wants to be guided or have it done for her, and again if she changes her mind. When guiding, press and type_text are switched off.",
                listOf(Param("job", "STRING", "What she wants, in one plain sentence with every detail she has given, such as \"Email Sue to say lunch on Sunday is at one\"."),
                    Param("finished_when", "STRING", "What the screen will show once it is done, such as \"Gmail says the email was sent\"."),
                    Param("way", "STRING", "What she chose.", choices = listOf("guide_her", "do_it_for_her")))))
            put(LiveProtocol.function("finish_job", "Call this when you think the job is done, before telling her so. Returns the screen, to check it against what she wanted. Also call it if she gives up on the job.",
                listOf(Param("given_up", "BOOLEAN", "True if she no longer wants it.", required = false))))
            put(LiveProtocol.function("work_out_next_step", "Asks a slower helper that reasons better what to do next. Use it when something hasn't worked twice, when you can't find what you need, or before a job you aren't sure how to do. Takes a few seconds, so say \"Let me think\" first.",
                listOf(Param("problem", "STRING", "What you are trying to do and what is in the way."))))
            put(LiveProtocol.function("highlight", "Draws a bright pulsing ring round one thing on screen to show her where to press, with a short caption. You are told when she presses it, and for a text box, what she types.",
                listOf(Param("element", "INTEGER", "Its number from look_at_screen."), named, Param("caption", "STRING", "A few words, such as \"Press here\"."), leaveEmpty)))
            put(LiveProtocol.function("clear_highlight", "Removes the ring."))
            put(LiveProtocol.function("press", "Presses something on screen for her. Returns what the screen shows afterwards, and says so if nothing changed.",
                listOf(Param("element", "INTEGER", "Its number from look_at_screen."), named, agreed, leaveEmpty,
                    Param("hold", "BOOLEAN", "True to press and hold, which opens a menu in some apps.", required = false))))
            put(LiveProtocol.function("press_place", "Presses a place in the last picture of the screen, for games, maps and other screens the list can't read. Use press for anything in the list.",
                listOf(Param("what", "STRING", "What is there, in the words on it if it has any."), Param("across", "INTEGER", "How far across, from 0 at the left to 1000 at the right."),
                    Param("down", "INTEGER", "How far down, from 0 at the top to 1000 at the bottom."), agreed)))
            put(LiveProtocol.function("type_text", "Types into a text box, replacing what is in it, then checks that it went in. Returns the screen afterwards.",
                listOf(Param("element", "INTEGER", "The text box's number from look_at_screen."), named.copy(required = false),
                    Param("text", "STRING", "What to type."))))
            put(LiveProtocol.function("press_enter", "Presses the keyboard's Enter, Search or Go key, such as after typing a search. Returns the screen afterwards.", listOf(agreed)))
            put(LiveProtocol.function("read_in_full", "Returns everything one thing on the screen says, when the list cut it short with …, such as a long message.",
                listOf(Param("element", "INTEGER", "Its number from look_at_screen."), named)))
            put(LiveProtocol.function("scroll", "Scrolls the screen, or one list on it, to see more. Returns the screen afterwards.",
                listOf(Param("direction", "STRING", "Which way to move through the page.", choices = listOf("down", "up", "left", "right")),
                    Param("element", "INTEGER", "A list's number, to scroll just that.", required = false))))
            put(LiveProtocol.function("show_whole", "Moves the page just enough for all of one thing, such as a picture or message partly off the edge, to be in sight, with a ring round it for a few seconds. Use it when she asks to see something that is in the list, such as a picture, or the row of a table you are telling her about.",
                listOf(Param("element", "INTEGER", "Its number from look_at_screen."), named)))
            put(LiveProtocol.function("find_on_page", "Finds words anywhere on the page or list that is open, even far out of sight, and moves it there with a ring round them for a few seconds. Much quicker than scrolling. Use it to find something, and whenever she says \"show me\".",
                listOf(Param("words", "STRING", "Words just as the page would put them, and few of them, such as \"19:15\" or \"Opening times\"."))))
            put(LiveProtocol.function("go_back", "Presses Android's Back button. Returns the screen afterwards."))
        }
        put(LiveProtocol.function("adjust", "Changes the volume, the brightness or the size of the writing, everywhere on the tablet. Use it when she can't hear, can't see, or says it is too loud, bright or small.",
            listOf(Param("what", "STRING", "What to change.", choices = listOf("volume", "brightness", "text_size")),
                Param("way", "STRING", "Which way.", choices = listOf("up", "down")))))
        put(LiveProtocol.function("go_home", "Goes back to her home screen."))
        put(LiveProtocol.function("open_app", "Opens an app on the tablet by name.", listOf(Param("name", "STRING", "The app's name, such as Gmail."))))
        put(LiveProtocol.function("open_web_page", "Opens a web page in the browser.", listOf(Param("address", "STRING", "The web address, such as bbc.co.uk/news."))))
        put(LiveProtocol.function("search_web", "Searches Google in the browser, for anything about today or that you don't know: the weather, the news, opening times. Returns the results page, for you to read from.",
            listOf(Param("words", "STRING", "What to search for, such as \"weather in Leeds today\"."))))
        put(LiveProtocol.function("find_contact", "Looks someone up in the tablet's contacts, for their phone number and email address.",
            listOf(Param("name", "STRING", "Their name, or part of it."))))
        // With the screen to work on, emails and messages are written where she can see, a stage at a time.
        if (!canSee) put(LiveProtocol.function("write_email", "Opens a new email in Gmail with these filled in, ready for her to check and send.",
            listOf(Param("to", "STRING", "Their email address."), Param("subject", "STRING", "The subject.", required = false),
                Param("body", "STRING", "The message.", required = false))))
        put(LiveProtocol.function("write_text", "Opens the tablet's messages app with a text message addressed and written, ready to check and send. Always use this for a text message, rather than typing it in the app.",
            listOf(Param("to", "STRING", "Their phone number, or their name if they are on her home screen."), Param("message", "STRING", "What it says."))))
        put(LiveProtocol.function("contact_person", "Calls someone on her home screen, or opens their WhatsApp chat. A call ends the helper, as the call takes over the tablet.",
            listOfNotNull(Param("name", "STRING", "Their name as on her home screen."),
                Param("how", "STRING", "How. Leave out to use the way her home screen uses for them.", required = false,
                    choices = listOf("phone", "whatsapp_voice", "whatsapp_video", "whatsapp_message")),
                if (canSee) null else Param("message", "STRING", "For a WhatsApp message, the words to type in. She then presses send.", required = false),
                agreed)))
        put(LiveProtocol.function("stop_helper", "Switches the helper off once you have said goodbye."))
    }

    /** Runs one call. The result is always an object, with "error" when it couldn't be done. */
    suspend fun run(name: String, args: JSONObject): JSONObject = try {
        // The ring would be left pointing at the wrong thing.
        if (name in MOVES_ON) screen?.clearHighlight()
        if (guiding && !stepAsked && name in HERS_WHEN_GUIDED) fail(
            "NOT done: she chose to be guided, so she does it herself. Highlight it and tell her what to do. " +
                "Only if she has asked you to take over, call start_job with do_it_for_her first.",
        ) else (hersToOpen(name, args) ?: hersToWrite(name, args))?.let(::fail) ?: when (name) {
            "start_job" -> {
                goal = Goal(HelperRules.clip(args.optString("job"), 300), HelperRules.clip(args.optString("finished_when"), 200))
                way = args.getString("way") == "guide_her"
                checked = false
                saidDone = false
                stuck.clear()
                ok(if (guiding) "Guiding her: highlight each thing for her to press, one at a time, starting from where she is if that is already the right place, or else from her home screen. She has chosen, so don't ask how she wants it done. Never offer to press or type it for her, nor say you'll open something. The last step is hers as well: once you have read it back, put the ring on Send and ask her to press Send when she's happy with it."
                else "Doing it for her: press and type each stage where she can see.")
            }
            "finish_job" -> finishJob(args.optBoolean("given_up"))
            "work_out_next_step" -> workOut(args.getString("problem"))
            "adjust" -> adjust(args.getString("what"), args.getString("way") != "down")
            "read_in_full" -> {
                val id = which(args) ?: return wrongNumber(args)
                val eyes = screen ?: return fail(NO_SCREEN)
                val (text, problem) = withContext(Dispatchers.Main) { eyes.fullText(id) }
                if (text != null) ok("All of it:").put("text", text) else fail(problem.orEmpty())
            }
            "press_enter" -> {
                val sends = withContext(Dispatchers.Main) { screen?.read()?.words }.orEmpty().find { SENDS.matches(it.trim()) }
                if (sends != null && !agreed(sends, args)) notAgreed(sends) else {
                    val before = reading()
                    needScreen { withContext(Dispatchers.Main) { it.enter() } }
                        ?: changed("press enter", "Pressed Enter", before, "but nothing on the screen has changed. Look for a search or go button instead.")
                }
            }
            "press_place" -> pressPlace(args)
            "look_at_screen" -> look(args.optBoolean("picture"))
            "highlight" -> {
                val id = which(args) ?: return wrongNumber(args)
                skipping(id, args)?.let { return it }
                needScreen { withContext(Dispatchers.Main) { it.highlight(id, args.optString("caption")) } } ?: ok(
                    "The ring is round \"${elementLabel(id)}\". Tell her where it is, then wait: " +
                        if (screen?.isBox(id) == true) "you'll be told when she presses it, and what she types in it." else "you'll be told when she presses it.",
                )
            }
            "show_whole" -> {
                val id = which(args) ?: return wrongNumber(args)
                needScreen { it.showAll(id) } ?: after("All of it is on the screen now.")
            }
            "find_on_page" -> {
                val words = args.getString("words")
                needScreen { it.findOnPage(words) }?.also { lookedHere = host.lastSaid } ?: after("Found, and on the screen now.")
            }
            "clear_highlight" -> { screen?.clearHighlight(); ok("Done.") }
            "press" -> {
                val id = which(args) ?: return wrongNumber(args)
                val label = elementLabel(id)
                skipping(id, args)?.let { return it }
                val turnDown = label?.let { l -> HelperRules.turnsDown(l, withContext(Dispatchers.Main) { screen?.read()?.words }.orEmpty()) }
                if (turnDown != null) {
                    fail("NOT pressed: \"$turnDown\" works just as well. If you have already pressed that, the message can take a few seconds to go, so look at the screen again.")
                } else if (label != null && screen?.isBox(id) != true && !picksNumber(label) && HelperRules.needsHerYes(label, screen?.wordsAround(id).orEmpty()) && !agreed(label, args)) {
                    notAgreed(label)
                } else {
                    val before = reading()
                    needScreen { it.press(id, args.optBoolean("hold")) } ?: changed("press \"$label\"", "Pressed \"$label\"", before,
                        "but nothing on the screen has changed, so it may NOT have worked. Check before telling her it has.").apply {
                        // The next message is a new one.
                        if (label != null && !has("error") && HelperChecks.isSend(label)) entries = emptyList()
                        if (label != null && HelperRules.finishes(label)) {
                            put("check", "Before you say it is done, read what the screen shows now and compare it with what she asked for, such as the time, day and name. If it isn't the same, tell her and put it right.")
                        }
                    }
                }
            }
            "type_text" -> {
                val id = which(args) ?: return wrongNumber(args)
                val text = args.getString("text")
                val old = screen?.typedIn(id).orEmpty()
                val replaced = if (old.isBlank() || text.contains(old)) "" else " It took the place of \"${HelperRules.clip(old, 60)}\", so if that was in the right box, put it back and find the box this belongs in."
                val box = screen?.boxName(id).orEmpty()
                needScreen { it.type(id, text) } ?: after("Typed, and checked: \"${HelperRules.clip(text, 200)}\" is really there.$replaced").apply {
                    entries = (entries + HelperChecks.Entry(text, box)).takeLast(MAX_ENTRIES)
                    // Only the message itself is worth hearing again, and only once.
                    val ready = withContext(Dispatchers.Main) { screen?.read()?.words }.orEmpty().any { SENDS.matches(it.trim()) }
                    if (!guiding && ready && text.length > SHORT_TEXT) put("next", "If that is the whole message, say only: I've typed \"…\", reading it once. Shall I press Send? Then wait.")
                }
            }
            "scroll" -> {
                val before = reading()
                val list = args.optInt("element").takeIf { e -> e > 0 }
                val direction = args.optString("direction")
                needScreen { if (direction == "left" || direction == "right") it.scrollSideways(direction == "right", list) else it.scroll(direction != "up", list) }
                    ?: changed("scroll $direction", "Scrolled", before, if (HelperRules.didNotLoad(before.orEmpty())) "but there is nothing to scroll: this page did NOT load. Tell her so, and open it again or search for it." else HelperRules.noFurther(direction)).also { lookedHere = host.lastSaid }
            }
            "go_back" -> { val before = reading(); screen?.back(); changed("go back", "Pressed Back", before, "but nothing on the screen has changed.") }
            "go_home" -> { goHome(); if (screen != null) after("Home screen showing.") else ok("Home screen showing.") }
            "open_app" -> openApp(args.getString("name"))
            "open_web_page" -> cleanUrl(args.getString("address"))?.let { openPage(it) } ?: fail("That isn't a web address.")
            "search_web" -> lookHereFirst(args.optString("words"))?.let(::fail) ?: openPage("https://www.google.com/search?hl=en-GB&q=" + Uri.encode(args.getString("words").trim()))
            "find_contact" -> findContact(args.getString("name"))
            "write_email" -> writeEmail(args.getString("to"), args.optString("subject"), args.optString("body"))
            "write_text" -> writeText(args.getString("to"), args.getString("message"))
            "contact_person" -> contact(args)
            else -> fail("There is no $name.")
        }.apply {
            if (guiding && stepAsked && name in HERS_WHEN_GUIDED && !has("error")) {
                put("still_guiding", "That one step is done, as she asked. She is still being guided, so highlight the next thing for her to press.")
            }
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "$name failed", e)
        fail("That didn't work: ${e.message ?: e.javaClass.simpleName}")
    }

    /** Whether she has said yes to [what]. Gemini has to say so, and what she said has to bear it out. */
    private suspend fun agreed(what: String, args: JSONObject): Boolean = args.optBoolean("she_agreed") && host.agreedTo(what)

    private fun picksNumber(label: String) =
        HelperRules.onlyPicksNumber(label) && screen?.frontPackage().let { it != null && it == Telephony.Sms.getDefaultSmsPackage(context) }

    private fun notAgreed(label: String): JSONObject {
        val what = if (label.isBlank()) "this button, which has no words on it" else "\"$label\""
        return fail(
            "NOT done: she hasn't clearly said yes to pressing $what, which may not be possible to undo. If she hasn't asked for this herself, leave it, and don't ask her about it. Otherwise tell her what it will do, ask " +
                (if (label.isBlank()) "whether to press it" else "\"Shall I press ${HelperRules.clip(label, 40)}?\"") +
                ", and wait for her answer. Then try again with she_agreed true. If that still doesn't work, highlight it for her to press herself.",
        )
    }

    private suspend fun finishJob(givenUp: Boolean): JSONObject {
        val job = goal ?: return look(false).put("check", "Say nothing if you have already told her how it went.")
        if (givenUp) {
            forgetJob()
            return ok("Job dropped. Ask if there's anything else.")
        }
        checked = true
        return look(false).put("she_wanted", job.wanted).put("finished_when", job.finishedWhen).put(
            "check", "Only tell her it's done if the screen, or an earlier answer, shows that it is, with every detail right. Then say so once, in one short sentence, and add \"Anything else I can help with?\". If you have already said so, say nothing. If it isn't done, say what is left and carry on.",
        )
    }

    /** She has [said] something new. Once a job has been checked, how she wanted it done says nothing about the next one. */
    fun sheSpoke(said: String) {
        if (checked) forgetJob()
        stepAsked = HelperRules.asksForStep(said)
        saidDone = HelperRules.saysDone(said)
        saidRight = HelperRules.saysRight(said)
    }

    /** It has finished answering her, so a step she asked for is no longer waiting to be done. */
    fun answered() {
        stepAsked = false
        saidDone = false
        saidRight = false
    }

    private fun forgetJob() {
        goal = null
        way = null
        checked = false
        stuck.clear()
        steps.clear()
    }

    private suspend fun workOut(problem: String): JSONObject {
        val eyes = screen
        val snapshot = eyes?.let { settled(it) }
        val jpeg = if (snapshot != null && !snapshot.handsOff) eyes.picture() else null
        val advice = host.think(
            buildString {
                goal?.let { appendLine("Job: ${it.wanted}\nFinished when: ${it.finishedWhen}") }
                appendLine("She last said: ${HelperRules.clip(host.lastSaid, 300)}")
                appendLine("The helper says: ${HelperRules.clip(problem, 400)}")
                appendLine(if (guiding) "She presses everything herself, and the helper points at it." else "The helper presses things for her.")
                if (steps.isNotEmpty()) appendLine("Done so far:\n" + steps.joinToString("\n") { "- $it" })
                appendLine("Apps on the tablet: " + context.app.apps.all.value.joinToString(", ") { it.label })
                appendLine("On the screen (${snapshot?.app ?: "can't be seen"}):\n${snapshot?.text.orEmpty()}")
            },
            jpeg,
        ) ?: return fail("No advice came back. Try another way yourself, or ask her one question.")
        return ok("Advice, to use if it makes sense: ${HelperRules.clip(advice, 600)}")
    }

    /** Louder, brighter or bigger, by enough to notice. */
    private suspend fun adjust(what: String, up: Boolean): JSONObject = withContext(Dispatchers.Main) {
        val config = context.app.store.config.value
        val end = fail("It is already as far as it goes that way.")
        if (what == "volume") {
            val volume = Volume(context)
            if (!volume.canChange) return@withContext fail("The volume can't be changed here. It may be on a speaker with its own control.")
            val level = (if (up) volume.louderLevel(config.lowestVolume) else volume.quieterLevel(config.lowestVolume)) ?: return@withContext end
            if (up) volume.turnUpTo(level) else volume.turnDownTo(level)
            return@withContext ok("The volume is now ${volume.current * 100 / volume.max.coerceAtLeast(1)}%. Ask if that's better.")
        }
        val brightness = Brightness(context)
        if (!brightness.allowed) return@withContext fail("Not allowed yet. Her family can turn on \"Modify system settings\" for OldLauncher. Say so kindly.")
        if (what == "brightness") {
            val level = (brightness.level + if (up) 2 else -2).coerceIn(config.lowestBrightness, BRIGHTNESS_LEVELS)
            if (level == brightness.level) return@withContext end
            brightness.set(level)
            return@withContext ok("The brightness is now ${level * 100 / BRIGHTNESS_LEVELS}%. Ask if that's better.")
        }
        val now = context.resources.configuration.fontScale
        val next = (if (up) TEXT_SIZES.firstOrNull { it > now + 0.01f } else TEXT_SIZES.lastOrNull { it < now - 0.01f }) ?: return@withContext end
        if (!Settings.System.putFloat(context.contentResolver, Settings.System.FONT_SCALE, next)) return@withContext fail("The size of the writing couldn't be changed.")
        ok("The writing is now ${Math.round(next * 100)}% of its usual size, in most apps. Ask if that's better.")
    }

    private suspend fun pressPlace(args: JSONObject): JSONObject {
        val eyes = screen ?: return fail(NO_SCREEN)
        if (!pictureSent) return fail("Look at the screen with picture true first, and go by that.")
        val across = args.optInt("across", -1)
        val down = args.optInt("down", -1)
        val snapshot = withContext(Dispatchers.Main) { eyes.look() }
        val there = eyes.labelAt(across, down)
        // Some apps leave things out of what they tell the screen helper, such as the message box in Google's messages app.
        if (!snapshot.needsPicture && there != null) return fail("That is \"${HelperRules.clip(there, 60)}\" in the list, so use press with its number.")
        val what = there ?: args.optString("what")
        if (HelperRules.needsHerYes(what) && !agreed(what, args)) return notAgreed(what)
        pictureSent = false
        val result = needScreen { it.pressAt(across, down) }
            ?: changed("press place $across $down", "Pressed there", snapshot.text, "but the list looks the same. Go by the new picture.")
        // Going by the screen it led to, which may be about money.
        if (eyes.handsOff() == null) eyes.picture()?.let {
            host.sendPicture(it)
            pictureSent = true
            result.put("picture", "A new picture of the screen has been sent.")
        }
        return result
    }

    /** When guiding, how she can open it herself from her home screen instead of having it opened for her. */
    private suspend fun hersToOpen(tool: String, args: JSONObject): String? {
        if (!guiding || stepAsked) return null
        val wanted = when (tool) {
            "open_app" -> args.optString("name")
            "search_web", "open_web_page" -> "Chrome"
            else -> return null
        }
        val eyes = screen ?: return null
        val app = HelperRules.bestMatch(wanted, context.app.apps.all.value) { it.label } ?: return null
        if (homeInFront() == null) {
            // Already there, or part way through something in another app, where a page can be opened from.
            if (tool != "open_app" || eyes.frontPackage() == app.packageName) return null
            return "NOT done: she chose to be guided, so show her how to open it from her home screen. Ask her to press the Home button, or call go_home if she can't, then highlight ${app.label}."
        }
        val there = withContext(Dispatchers.Main) { eyes.read().elements.values.map { it.kind to it.label } }
        fun button(label: String) = there.any { (kind, words) -> kind == "button" && words == label }
        return when {
            button(app.label) -> "NOT done: she chose to be guided, and \"${app.label}\" is on the screen for her to press. Look at the screen, highlight it, and let her open it herself."
            button(ALL_APPS) -> "NOT done: she chose to be guided. There is no \"${app.label}\" button on her home screen, but it is under \"$ALL_APPS\". Look at the screen, highlight \"$ALL_APPS\" for her to press, then highlight \"${app.label}\" there."
            // The page of all the apps has its name along the top.
            there.any { (kind, words) -> kind == "text" && words == ALL_APPS } ->
                "NOT done: she chose to be guided, and \"${app.label}\" is further along this page. Scroll to it, then highlight it for her to press."
            context.app.store.config.value.showAllApps ->
                "NOT done: she chose to be guided. \"${app.label}\" isn't in sight, but her home screen has \"$ALL_APPS\" at the end. Scroll down the home screen, and highlight \"${app.label}\" if it is there, or else \"$ALL_APPS\", for her to press."
            else -> null
        }
    }

    private suspend fun look(picture: Boolean): JSONObject {
        val eyes = screen ?: return fail(NO_SCREEN)
        val snapshot = settled(eyes)
        val result = JSONObject().put("app", snapshot.app).put("screen", if (snapshot.opening) NOTHING_YET else snapshot.text.ifBlank { if (snapshot.hidden) HIDDEN else NOTHING_YET })
        // Never a picture of anything to do with money.
        if ((picture || snapshot.needsPicture) && !snapshot.handsOff) {
            val jpeg = eyes.picture()
            if (jpeg != null) {
                host.sendPicture(jpeg)
                pictureSent = true
                result.put("picture", "A picture of the screen has been sent as well.")
            }
        }
        if (saidDone) result.put("she_says", "She says she has done it. Believe her, as the screen doesn't always show everything: go on to the next step without asking her to do it again.")
        else if (saidRight) result.put("she_says", "She says it is right as it is. Believe her, don't question it, and go on to the next step.")
        else eyes.boxStillEmpty()?.let { result.put("not_finished", "The \"$it\" box you showed her still looks EMPTY.") }
        goal?.let { result.put("job", it.wanted) }
        way?.let { result.put("she_chose", if (it) "To be guided. Don't ask her again: highlight each thing for her to press." else "To have it done for her. Don't ask her again: do each stage where she can see.") }
        eyes.handsOff()?.let { result.put("note", it) }
        return result
    }

    /** The home screen's package when it is in front, so what opens next from it can be waited for. */
    private fun homeInFront(): String? =
        screen?.rootInActiveWindow?.packageName?.toString()?.takeIf { it == context.packageName }

    private fun elementLabel(id: Int): String? = screen?.let { s -> runCatching { s.labelOf(id) }.getOrNull() }

    /** The element meant, going by its words when the number doesn't match them. */
    private fun which(args: JSONObject): Int? {
        val id = args.optInt("element", -1)
        val labels = screen?.labels() ?: return id
        if (labels.isEmpty()) return id
        val found = HelperRules.whichElement(id, args.optString("name"), labels)
        if (found != null && found != id) Log.i(TAG, "Number $id is \"${labels[id]}\": using $found for \"${args.optString("name")}\"")
        return found
    }

    private fun wrongNumber(args: JSONObject): JSONObject {
        val id = args.optInt("element", -1)
        val label = elementLabel(id)
        val tries = stuck.tried("wrong $id ${args.optString("name")}", "")
        return fail(
            (if (label?.isBlank() == true) "Number $id has no words on it. If that is the one you mean, leave name empty."
            else if (label != null) "Number $id is \"$label\", and nothing on screen is called \"${args.optString("name")}\"."
            else "There is no number $id.") + " Look at the screen again." +
                if (tries > 1) " You have made this same mistake $tries times: try something else, or call work_out_next_step." else "",
        )
    }

    /** What the screen says now, to compare with afterwards. */
    /**
     * Part way through writing a message, a question of hers is most likely what she wants it to say. Unless she asked
     * for it to be looked up, it isn't.
     */
    private suspend fun hersToWrite(tool: String, args: JSONObject): String? {
        if (tool !in LOOKS_UP) return null
        val said = host.lastSaid
        if (said.isBlank() || HelperRules.asksToLookUp(said)) return null
        // Asked for by name, such as "open YouTube".
        if (tool == "open_app" && said.contains(args.optString("name"), ignoreCase = true)) return null
        val asked = host.lastAsked
        // She has been asked which she meant, and didn't say the message.
        if (HelperRules.asksToLookUp(asked) && !Regex("\\b(message|email|text|type|write|put)\\b").containsMatchIn(said.lowercase()) && HelperRules.agrees(said)) return null
        val boxes = screen?.let { eyes -> withContext(Dispatchers.Main) { eyes.read().boxes } } ?: return null
        val asks = HelperRules.asksWhatToWrite(asked)
        if (!asks && (tool == "open_app" || !HelperChecks.canWrite(boxes)) || asks && boxes.isEmpty() && goal == null) return null
        val words = HelperRules.clip(said.trim(), 300)
        Log.i(TAG, "Not looked up, as it may be what she wants to write")
        return if (asks) "NOT done: you had asked what to write, and this is her answer, even if it is a question: \"$words\". Don't look it up or answer it. " +
            (if (guiding) "Ask her to type those words in the box." else "Type her words in the box, just as she said them.")
        else "NOT done: she is part way through writing a message, so \"$words\" may be what she wants it to say. Ask only: \"Shall I put that in the message, or look it up for you?\" Then wait."
    }

    private suspend fun reading(): String? = screen?.let { withContext(Dispatchers.Main) { it.read().text } }

    /** Refuses to go on past a text box that is still empty, or to send without one, unless she wants it left. */
    private suspend fun skipping(id: Int, args: JSONObject): JSONObject? {
        val eyes = screen ?: return null
        if (args.optBoolean("leave_empty") || (guiding && saidDone)) return null
        val boxes = withContext(Dispatchers.Main) { eyes.read().boxes }
        val empty = HelperChecks.leftEmpty(elementLabel(id).orEmpty(), boxes)
        val lost = entries.lastOrNull()?.takeIf { it.box in empty }
        if (lost != null) {
            return fail("NOT done: \"${lost.box}\" is EMPTY. What you typed there has gone: \"${HelperRules.clip(lost.text, 300)}\". Type it again now without asking her for it, and check it stays. Then tell her it's there, and ask \"Shall I press ${HelperRules.clip(elementLabel(id).orEmpty(), 40)}?\"")
        }
        if (empty.isNotEmpty()) {
            return fail("NOT done: ${empty.joinToString(" and ") { "\"$it\"" }} still EMPTY. Tell her, and ask what she would like to put there. If she wants it left empty, try again with leave_empty true.")
        }
        val waiting = eyes.boxStillEmpty() ?: return null
        if (!eyes.isBox(id) || !HelperChecks.isBefore(waiting, eyes.boxName(id).orEmpty(), boxes)) return null
        return fail("NOT yet: the \"$waiting\" box is still EMPTY. Help her type in it first. If she has said she wants it left empty, try again with leave_empty true.")
    }

    private suspend fun needScreen(action: suspend (ScreenHelper) -> String?): JSONObject? {
        val eyes = screen ?: return fail(NO_SCREEN)
        val problem = action(eyes) ?: return null
        return fail(problem)
    }

    /** The screen once whatever was done has begun to show, or hasn't in the time it would take. */
    private suspend fun after(done: String, leaving: String? = null): JSONObject {
        val since = SystemClock.elapsedRealtime() - JUST_NOW_MS
        noteStep(done)
        delay(FIRST_CHANGE_MS)
        val eyes = screen ?: return ok(done)
        while (eyes.changedAt < since && SystemClock.elapsedRealtime() - since < SETTLE_MS) delay(POLL_MS)
        val snapshot = settled(eyes, leaving)
        return ok(done).put("app", snapshot.app).put("screen_now", if (snapshot.opening) NOTHING_YET else snapshot.text.ifBlank { if (snapshot.hidden) HIDDEN else NOTHING_YET })
    }

    private fun noteStep(done: String) {
        steps.addLast(HelperRules.clip(done, 120))
        while (steps.size > MAX_STEPS) steps.removeFirst()
    }

    /** Like [after], but says [unchanged] if the screen is just as it was [before], and if [action] keeps being tried. */
    private suspend fun changed(action: String, done: String, before: String?, unchanged: String): JSONObject {
        val tries = before?.let { stuck.tried(action, it) } ?: 1
        var result = after("$done.")
        if (before != null && result.optString("screen_now") == before) {
            delay(SETTLE_MS)
            withContext(Dispatchers.Main) { screen?.lookAfresh() }
            val later = settled(screen ?: return result)
            result = ok("$done.").put("app", later.app).put("screen_now", later.text)
            if (later.text == before) {
                noteStep("That changed nothing")
                result.put("result", "$done, $unchanged")
            }
        }
        if (tries >= STUCK_TRIES) result.put(
            "stuck", "You have now done this $tries times from the same screen. Don't do it again: call work_out_next_step, or ask her.",
        )
        return result
    }

    /**
     * The screen, once it has something on it and has stopped changing, as an app or page that is still opening
     * shows nothing, or only part of itself, for a moment.
     */
    /** [leaving] is the app being left, as an app that is opening for the first time in a while can take some seconds. */
    private suspend fun settled(eyes: ScreenHelper, leaving: String? = null): Snapshot {
        val start = SystemClock.elapsedRealtime()
        var hiddenSince = 0L
        while (true) {
            val now = SystemClock.elapsedRealtime()
            // Some pages never stop changing, so it doesn't wait long for that.
            if (now - eyes.changedAt < QUIET_MS && now - start < BUSY_MS) {
                delay(POLL_MS)
                continue
            }
            val snapshot = withContext(Dispatchers.Main) { eyes.look() }
            if (snapshot.elements.isNotEmpty() && !snapshot.opening && snapshot.packageName != leaving) return snapshot
            if (!snapshot.hidden) hiddenSince = 0L else if (hiddenSince == 0L) hiddenSince = now
            if (now - start > OPENING_MS || (hiddenSince > 0 && now - hiddenSince > HIDDEN_MS)) return snapshot
            delay(SETTLE_MS / 4)
        }
    }

    private suspend fun goHome() = withContext(Dispatchers.Main) {
        context.startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private suspend fun openApp(name: String): JSONObject {
        val apps = context.app.apps.all.value
        if (name.trim().lowercase() in setOf("home", "home screen", "oldlauncher")) {
            goHome()
            return after("Home screen showing.")
        }
        val app = HelperRules.bestMatch(name, apps) { it.label }
            ?: return fail("There's no app called $name. The apps are: ${apps.joinToString(", ") { it.label }}.")
        // Whatever is in front stays there for a moment, and mustn't be taken for the app that is opening.
        val from = screen?.frontPackage()?.takeIf { it != app.packageName }
        withContext(Dispatchers.Main) { context.app.apps.launch(app) }
        val result = after("Opened ${app.label}.", leaving = from)
        if (guiding && !stepAsked) result.put("tell_her", "Say \"There's no button for that, so I'll open it for you this time\".")
        return inFront(result, app.label, app.packageName)
    }

    /** Whether [packageName] is really in front, or null for anything but the home screen. */
    private fun inFront(result: JSONObject, what: String, packageName: String?): JSONObject {
        val eyes = screen ?: return result
        val now = eyes.frontPackage()
        val there = if (packageName != null) now == packageName else now != null && now != context.packageName
        if (result.optString("screen_now") == HIDDEN) result.put("result", "$what may have opened, with a question from Android on top.")
        else if (result.optString("screen_now") == NOTHING_YET) result.put("result", "$what is still opening.")
        else if (!there) result.put("result", "Asked for $what, but it is NOT in front: ${result.optString("app")} is. Look at the screen before telling her anything.")
        return result
    }

    /**
     * With a page already open, that is where the answer most likely is, and more to be relied on than whatever a
     * search turns up. If [words] are about the same thing as that page, it has to have scrolled down it first.
     */
    private suspend fun lookHereFirst(words: String): String? {
        if (lookedHere == host.lastSaid) return null
        val page = withContext(Dispatchers.Main) { screen?.run { if (HelperRules.didNotLoad(read().text)) null else pageOpen() } } ?: return null
        if (!HelperRules.isAboutPage(words, page)) return null
        return "NOT searched: she already has $page open, and that is the place to look. Use find_on_page for what she asked about, or scroll down it again and again, until you see the answer, and go by what it says. Stay on that page rather than pressing another tab. Search only if you have been right through it."
    }

    /** What she had last said when it last scrolled. */
    private var lookedHere: String? = null

    private suspend fun openPage(address: String): JSONObject {
        val from = homeInFront()
        val url = withContext(Dispatchers.IO) { HelperRules.withWww(address) { host -> runCatching { InetAddress.getByName(host) }.isSuccess } }
        withContext(Dispatchers.Main) { openWebPage(context, url) }
        // A page takes a moment to come, and the browser shows the last one until then.
        delay(PAGE_MS)
        return inFront(after("Opened $url. If the page below isn't what you expected, it may still be loading: look again.", leaving = from), url, null)
    }

    private suspend fun findContact(name: String): JSONObject = withContext(Dispatchers.IO) {
        if (!context.has(Manifest.permission.READ_CONTACTS)) {
            return@withContext fail("The helper isn't allowed to read contacts. Her family can allow it in the carer settings.")
        }
        val found = JSONArray()
        val people = mutableMapOf<Long, JSONObject>()
        context.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data.CONTACT_ID, ContactsContract.Data.DISPLAY_NAME, ContactsContract.Data.MIMETYPE, ContactsContract.Data.DATA1),
            "${ContactsContract.Data.DISPLAY_NAME} LIKE ? AND ${ContactsContract.Data.MIMETYPE} IN (?, ?)",
            arrayOf("%${name.trim()}%", ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE, ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE),
            null,
        )?.use { c ->
            while (c.moveToNext() && people.size <= MAX_CONTACTS) {
                val person = people.getOrPut(c.getLong(0)) {
                    JSONObject().put("name", c.getString(1)).put("phones", JSONArray()).put("emails", JSONArray())
                }
                val kind = if (c.getString(2) == ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE) "emails" else "phones"
                c.getString(3)?.let { person.getJSONArray(kind).put(it) }
            }
        }
        people.values.take(MAX_CONTACTS).forEach(found::put)
        if (found.length() == 0) fail("Nobody called $name in the contacts.") else ok("Found.").put("people", found)
    }

    private suspend fun writeEmail(to: String, subject: String, body: String): JSONObject {
        if (!to.contains('@')) return fail("That isn't an email address. Use find_contact, or ask her.")
        val from = homeInFront()
        val uri = Uri.parse("mailto:${Uri.encode(to.trim(), "@")}")
        val intent = Intent(Intent.ACTION_SENDTO, uri)
            .putExtra(Intent.EXTRA_EMAIL, arrayOf(to.trim()))
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, body)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = withContext(Dispatchers.Main) {
            listOf(GMAIL, null).any { pkg -> runCatching { context.startActivity(Intent(intent).setPackage(pkg)) }.isSuccess }
        }
        if (!opened) return fail("No email app could open.")
        delay(SETTLE_MS)
        return after("The new email should be open with it filled in. Ask her what she can see. It hasn't been sent.", leaving = from)
    }

    /** Google's messages app doesn't let its message box be seen or typed in, but it takes a text ready written. */
    private suspend fun writeText(to: String, message: String): JSONObject {
        val person = if (to.any { it.isLetter() }) HelperRules.bestMatch(to, context.app.store.config.value.people) { it.name } else null
        val number = (person?.number ?: to).filter { it.isDigit() || it == '+' }
        if (number.length < 3) return fail("There is no number for $to on her home screen. Use find_contact, or ask her for the number.")
        val from = homeInFront()
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("sms:${Uri.encode(number, "+")}"))
            .putExtra("sms_body", message).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (withContext(Dispatchers.Main) { runCatching { context.startActivity(intent) }.isFailure }) return fail("No messages app could open.")
        val done = "The text to ${person?.name ?: number} is written and has NOT been sent: \"${HelperRules.clip(message, 300)}\"."
        if (after(done, leaving = from).optString("screen_now") == NOTHING_YET) {
            return ok("The messages app is still opening, with the text to ${person?.name ?: number} in it. Tell her it's loading, then look at the screen. Don't say it is typed until you can see it there, and don't start it again.")
        }
        entries = (entries + HelperChecks.Entry(message, "")).takeLast(MAX_ENTRIES)
        return (if (screen != null) look(true) else ok("")).put("result", "$done Read it back to her" + if (guiding) ", put the ring on Send, and ask her to press Send when she's happy with it." else " once, and ask \"Shall I press Send?\"")
    }

    private suspend fun contact(args: JSONObject): JSONObject {
        val from = homeInFront()
        val people = context.app.store.config.value.people
        val person = HelperRules.bestMatch(args.getString("name"), people) { it.name }
            ?: return fail("Nobody called ${args.getString("name")} is on her home screen. Those there are: ${people.joinToString(", ") { it.name }}.")
        val method = when (args.optString("how")) {
            "phone" -> Method.PHONE
            "whatsapp_voice" -> Method.WHATSAPP_CALL
            "whatsapp_video" -> Method.WHATSAPP_VIDEO
            "whatsapp_message" -> Method.WHATSAPP_MESSAGE
            else -> person.method
        }
        if (method != Method.WHATSAPP_MESSAGE && !agreed("Call ${person.name}", args)) {
            return fail("NOT called: she hasn't clearly said yes yet. If she hasn't said herself that she wants to call, leave it, and don't ask her about it. Otherwise ask \"Shall I call ${person.name}?\" and wait for her answer. Then try again with she_agreed true.")
        }
        Reach.problem(context, person.number, method)?.let { return fail(it) }
        if (method == Method.WHATSAPP_MESSAGE) {
            val opened = Reach.start(context, person, method, args.optString("message"))
            return if (opened) after("${person.name}'s WhatsApp chat is open. Nothing has been sent.", leaving = from)
            else fail("WhatsApp couldn't open.")
        }
        // The call needs the microphone and speaker, so the helper goes first. The call starts after it has gone,
        // outside the helper's own work, which stopping it cancels.
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            delay(CALL_AFTER_MS)
            Reach.start(appContext, person, method)
        }
        host.stopNow("calling ${person.name}")
        return ok("Calling ${person.name}.")
    }

    private fun ok(result: String) = JSONObject().put("result", result)
    private fun fail(error: String) = JSONObject().put("error", error)

    private companion object {
        const val TAG = "HelperTools"
        const val SETTLE_MS = 1200L
        const val ALL_APPS = "All apps"
        /** Anything shorter is more likely a name, a subject or a search than a message. */
        const val SHORT_TEXT = 12
        const val CALL_AFTER_MS = 600L
        const val POLL_MS = 80L
        /** The screen counts as finished once nothing on it has changed for this long. */
        const val QUIET_MS = 450L
        const val BUSY_MS = 2400L
        const val FIRST_CHANGE_MS = 250L
        /** What a press does can show before the call to press it has returned. */
        const val JUST_NOW_MS = 300L
        /** An app opening for the first time in a while can take this long on a slow tablet. */
        const val OPENING_MS = 8000L
        const val HIDDEN_MS = 3000L
        const val MAX_STEPS = 12
        const val STUCK_TRIES = 3
        val TEXT_SIZES = listOf(0.85f, 1f, 1.15f, 1.3f, 1.5f, 1.8f, 2f)
        val LOOKS_UP = setOf("search_web", "open_web_page", "open_app")
        val HERS_WHEN_GUIDED = setOf("press", "type_text", "press_enter", "press_place", "write_text")
        /** With one of these showing, Enter may send what has been typed. */
        val SENDS = Regex("""(send|submit|post|reply)( (message|now|sms|email))?""", RegexOption.IGNORE_CASE)
        const val PAGE_MS = 1500L
        val MOVES_ON = setOf("scroll", "find_on_page", "go_back", "go_home", "open_app", "open_web_page", "search_web", "write_email", "write_text", "contact_person")
        const val NOTHING_YET = "(Nothing to read yet: the app is probably still opening. Tell her it's loading, wait a few seconds, then look again.)"
        const val HIDDEN = "(Something is in front that Android won't let you read, press or highlight, most likely its question about allowing something. Go by the picture from look_at_screen, and don't say where a button is until you have seen it there. SHE has to press it, as you can't: tell her in words what it asks, and which button to press and where. If you haven't been sent a picture of it, ask her to read out what it says before you tell her which button. Then WAIT without looking again: you'll be told when it has gone. If the picture shows an app still opening, say it's loading and wait.)"
        const val MAX_CONTACTS = 5
        const val MAX_ENTRIES = 6
        const val GMAIL = "com.google.android.gm"
        const val NO_SCREEN = "The screen helper is turned off, so you can't see or touch the screen. Ask her what she can see."
    }
}
