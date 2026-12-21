package com.oldlauncher.app.helper

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.util.Log
import com.oldlauncher.app.Method
import com.oldlauncher.app.Reach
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

/** What the tools need from the running helper. */
interface HelperHost {
    /** Sends a picture of the screen for Gemini to look at. */
    fun sendPicture(jpeg: ByteArray)

    /** Ends it now, as a call is about to start. */
    fun stopNow(why: String)
}

/** The things Gemini can ask the tablet to do. */
class HelperTools(private val context: Context, private val host: HelperHost) {
    private val screen get() = ScreenHelper.running

    /** Whether she chose to be guided, so she does all the pressing and typing. Null until she has said. */
    @Volatile var way: Boolean? = null
    private val guiding get() = way == true

    fun declarations(canSee: Boolean): JSONArray = JSONArray().apply {
        val agreed = Param("she_agreed", "BOOLEAN", "True only once she has clearly said yes to exactly this.", required = false)
        val leaveEmpty = Param("leave_empty", "BOOLEAN", "True only if she has said she wants to leave the empty text box empty.", required = false)
        val named = Param("name", "STRING", "Its words, exactly as look_at_screen listed them, such as \"Gmail\". This checks you have the right number.")
        if (canSee) {
            put(LiveProtocol.function("look_at_screen", "Lists what is on the screen now, numbered, with where each thing is.",
                listOf(Param("picture", "BOOLEAN", "Also send a picture of the screen. Use when the list isn't enough.", required = false))))
            put(LiveProtocol.function("choose_way", "Call this as soon as she has said whether she wants to be guided or have it done for her, or changes her mind. When guiding, press and type_text are switched off.",
                listOf(Param("way", "STRING", "What she chose.", choices = listOf("guide_her", "do_it_for_her")))))
            put(LiveProtocol.function("highlight", "Draws a bright pulsing ring round one thing on screen to show her where to press, with a short caption. You are told when she presses it, and for a text box, what she types.",
                listOf(Param("element", "INTEGER", "Its number from look_at_screen."), named, Param("caption", "STRING", "A few words, such as \"Press here\"."), leaveEmpty)))
            put(LiveProtocol.function("clear_highlight", "Removes the ring."))
            put(LiveProtocol.function("press", "Presses something on screen for her. Returns what the screen shows afterwards, and says so if nothing changed.",
                listOf(Param("element", "INTEGER", "Its number from look_at_screen."), named, agreed, leaveEmpty)))
            put(LiveProtocol.function("type_text", "Types into a text box, replacing what is in it, then checks that it went in. Returns the screen afterwards.",
                listOf(Param("element", "INTEGER", "The text box's number from look_at_screen."), named.copy(required = false),
                    Param("text", "STRING", "What to type."), agreed)))
            put(LiveProtocol.function("scroll", "Scrolls the screen, or one list on it, to see more. Returns the screen afterwards.",
                listOf(Param("direction", "STRING", "Which way to move through the page.", choices = listOf("down", "up")),
                    Param("element", "INTEGER", "A list's number, to scroll just that.", required = false))))
            put(LiveProtocol.function("go_back", "Presses Android's Back button. Returns the screen afterwards."))
        }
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
        if (guiding && (name == "press" || name == "type_text")) fail(
            "NOT done: she chose to be guided, so she does it herself. Highlight it and tell her what to do. " +
                "Only if she has asked you to take over, call choose_way with do_it_for_her first.",
        ) else hersToOpen(name, args)?.let { fail(
            "NOT done: she chose to be guided, and \"$it\" is on the screen for her to press. Look at the screen, highlight it, and let her open it herself.",
        ) } ?: when (name) {
            "choose_way" -> {
                way = args.getString("way") == "guide_her"
                ok(if (guiding) "Guiding her: highlight each thing for her to press, one at a time." else "Doing it for her: press and type each stage where she can see.")
            }
            "look_at_screen" -> look(args.optBoolean("picture"))
            "highlight" -> {
                val id = which(args) ?: return wrongNumber(args)
                skipping(id, args)?.let { return it }
                needScreen { withContext(Dispatchers.Main) { it.highlight(id, args.optString("caption")) } } ?: ok(
                    "The ring is round \"${elementLabel(id)}\". Tell her where it is, then wait: " +
                        if (screen?.isBox(id) == true) "you'll be told when she presses it, and what she types in it." else "you'll be told when she presses it.",
                )
            }
            "clear_highlight" -> { screen?.clearHighlight(); ok("Done.") }
            "press" -> {
                val id = which(args) ?: return wrongNumber(args)
                val label = elementLabel(id)
                skipping(id, args)?.let { return it }
                val turnDown = label?.let { l -> HelperRules.turnsDown(l, withContext(Dispatchers.Main) { screen?.read()?.words }.orEmpty()) }
                if (turnDown != null) {
                    fail("NOT pressed: \"$turnDown\" works just as well. If you have already pressed that, the message can take a few seconds to go, so look at the screen again.")
                } else if (label != null && HelperRules.needsHerYes(label) && !args.optBoolean("she_agreed")) {
                    fail("Pressing \"$label\" can't be undone. Ask her first, and only press once she says yes.")
                } else {
                    val before = reading()
                    needScreen { it.press(id) } ?: changed("Pressed \"$label\"", before,
                        "but nothing on the screen has changed, so it may NOT have worked. Check before telling her it has.").apply {
                        if (label != null && HelperRules.finishes(label)) {
                            put("check", "Before you say it is done, read what the screen shows now and compare it with what she asked for, such as the time, day and name. If it isn't the same, tell her and put it right.")
                        }
                    }
                }
            }
            "type_text" -> {
                val id = which(args) ?: return wrongNumber(args)
                val text = args.getString("text")
                needScreen { it.type(id, text) } ?: after("Typed, and checked: \"${HelperRules.clip(text, 200)}\" is really there.")
            }
            "scroll" -> {
                val before = reading()
                needScreen { it.scroll(args.optString("direction") != "up", args.optInt("element").takeIf { e -> e > 0 }) }
                    ?: changed("Scrolled", before, "but it did NOT move: that's as far as it goes that way.")
            }
            "go_back" -> { val before = reading(); screen?.back(); changed("Pressed Back", before, "but nothing on the screen has changed.") }
            "go_home" -> { goHome(); if (screen != null) after("Home screen showing.") else ok("Home screen showing.") }
            "open_app" -> openApp(args.getString("name"))
            "open_web_page" -> cleanUrl(args.getString("address"))?.let { openPage(it) } ?: fail("That isn't a web address.")
            "search_web" -> openPage("https://www.google.com/search?hl=en-GB&q=" + Uri.encode(args.getString("words").trim()))
            "find_contact" -> findContact(args.getString("name"))
            "write_email" -> writeEmail(args.getString("to"), args.optString("subject"), args.optString("body"))
            "contact_person" -> contact(args)
            else -> fail("There is no $name.")
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "$name failed", e)
        fail("That didn't work: ${e.message ?: e.javaClass.simpleName}")
    }

    /** When guiding, the button on her home screen that she can press herself instead of having it opened for her. */
    private suspend fun hersToOpen(tool: String, args: JSONObject): String? {
        if (!guiding || homeInFront() == null) return null
        val wanted = when (tool) {
            "open_app" -> args.optString("name")
            "search_web", "open_web_page" -> "Chrome"
            else -> return null
        }
        val buttons = withContext(Dispatchers.Main) { screen?.read()?.words }.orEmpty()
        val app = HelperRules.bestMatch(wanted, context.app.apps.all.value) { it.label }?.label ?: return null
        return buttons.find { it == app }
    }

    private suspend fun look(picture: Boolean): JSONObject {
        val eyes = screen ?: return fail(NO_SCREEN)
        val snapshot = settled(eyes)
        val result = JSONObject().put("app", snapshot.app).put("screen", snapshot.text.ifBlank { if (snapshot.hidden) HIDDEN else NOTHING_YET })
        if (picture || snapshot.needsPicture) {
            val jpeg = eyes.picture()
            if (jpeg != null) {
                host.sendPicture(jpeg)
                result.put("picture", "A picture of the screen has been sent as well.")
            }
        }
        eyes.boxStillEmpty()?.let { result.put("not_finished", "The \"$it\" box you showed her is still EMPTY. She hasn't typed anything in it yet, whatever she says.") }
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
        return fail(
            (if (label != null) "Number $id is \"$label\", and nothing on screen is called \"${args.optString("name")}\"."
            else "There is no number $id.") + " Look at the screen again.",
        )
    }

    /** What the screen says now, to compare with afterwards. */
    private suspend fun reading(): String? = screen?.let { withContext(Dispatchers.Main) { it.read().text } }

    /** Refuses to go on past a text box that is still empty, or to send without one, unless she wants it left. */
    private suspend fun skipping(id: Int, args: JSONObject): JSONObject? {
        val eyes = screen ?: return null
        if (args.optBoolean("leave_empty")) return null
        val boxes = withContext(Dispatchers.Main) { eyes.read().boxes }
        val empty = HelperChecks.leftEmpty(elementLabel(id).orEmpty(), boxes)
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

    /** The screen once whatever was done has had a moment to show. */
    private suspend fun after(done: String, leaving: String? = null): JSONObject {
        delay(SETTLE_MS)
        val eyes = screen ?: return ok(done)
        val snapshot = settled(eyes, leaving)
        return ok(done).put("app", snapshot.app).put("screen_now", snapshot.text.ifBlank { if (snapshot.hidden) HIDDEN else NOTHING_YET })
    }

    /** Like [after], but says [unchanged] if the screen is just as it was [before]. */
    private suspend fun changed(done: String, before: String?, unchanged: String): JSONObject {
        val result = after("$done.")
        if (before == null || result.optString("screen_now") != before) return result
        delay(SETTLE_MS)
        val later = after("$done.")
        return if (later.optString("screen_now") != before) later else later.put("result", "$done, $unchanged")
    }

    /**
     * The screen, once it has something on it and has stopped changing, as an app or page that is still opening
     * shows nothing, or only part of itself, for a moment.
     */
    /** [leaving] is the app being left, as an app that is opening for the first time in a while can take some seconds. */
    private suspend fun settled(eyes: ScreenHelper, leaving: String? = null): Snapshot {
        var snapshot = withContext(Dispatchers.Main) { eyes.look() }
        var steady = 0
        var unreadable = 0
        repeat(SETTLE_TRIES) {
            delay(SETTLE_MS / 2)
            val next = withContext(Dispatchers.Main) { eyes.look() }
            val showing = next.elements.isNotEmpty() && next.packageName != leaving
            // Some pages never stop changing, so it doesn't wait long for that.
            if (showing && (next.text == snapshot.text || ++steady >= STEADY_TRIES)) return next
            if (next.hidden && ++unreadable >= HIDDEN_TRIES) return next
            snapshot = next
        }
        return snapshot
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
        withContext(Dispatchers.Main) { context.app.apps.launch(app) }
        delay(SETTLE_MS)
        val result = after("Opened ${app.label}.", leaving = context.packageName)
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

    private suspend fun openPage(url: String): JSONObject {
        val from = homeInFront()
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
        if (method != Method.WHATSAPP_MESSAGE && !args.optBoolean("she_agreed")) {
            return fail("Ask her first whether to call ${person.name}, and only call once she says yes.")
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
        const val CALL_AFTER_MS = 600L
        /** About 8 seconds: an app opening for the first time in a while can take that long on a slow tablet. */
        const val SETTLE_TRIES = 14
        const val STEADY_TRIES = 4
        const val HIDDEN_TRIES = 6
        const val PAGE_MS = 1500L
        val MOVES_ON = setOf("scroll", "go_back", "go_home", "open_app", "open_web_page", "search_web", "write_email", "contact_person")
        const val NOTHING_YET = "(Nothing to read yet: the app is probably still opening. Tell her it's loading, wait a few seconds, then look again.)"
        const val HIDDEN = "(Something is in front that Android won't let you read, press or highlight, most likely its question about allowing something. Go by the picture from look_at_screen, and don't say where a button is until you have seen it there. SHE has to press it, as you can't: tell her in words what it asks, and which button to press and where. Usually that is \"Don't allow\", unless what she wants needs it. Then WAIT without looking again: you'll be told when it has gone. If the picture shows an app still opening, say it's loading and wait.)"
        const val MAX_CONTACTS = 5
        const val GMAIL = "com.google.android.gm"
        const val NO_SCREEN = "The screen helper is turned off, so you can't see or touch the screen. Ask her what she can see."
    }
}
