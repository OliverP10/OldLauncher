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

    /** Ends the session once it has finished speaking. */
    fun stopAfterSpeaking()

    /** Ends it now, as a call is about to start. */
    fun stopNow(why: String)
}

/** The things Gemini can ask the tablet to do. */
class HelperTools(private val context: Context, private val host: HelperHost) {
    private val screen get() = ScreenHelper.running

    fun declarations(canSee: Boolean): JSONArray = JSONArray().apply {
        val agreed = Param("she_agreed", "BOOLEAN", "True only once she has clearly said yes to exactly this.", required = false)
        val named = Param("name", "STRING", "Its words, exactly as look_at_screen listed them, such as \"Gmail\". This checks you have the right number.")
        if (canSee) {
            put(LiveProtocol.function("look_at_screen", "Lists what is on the screen now, numbered, with where each thing is.",
                listOf(Param("picture", "BOOLEAN", "Also send a picture of the screen. Use when the list isn't enough.", required = false))))
            put(LiveProtocol.function("highlight", "Draws a bright pulsing ring round one thing on screen to show her where to press, with a short caption. You are told when she presses it.",
                listOf(Param("element", "INTEGER", "Its number from look_at_screen."), named, Param("caption", "STRING", "A few words, such as \"Press here\"."))))
            put(LiveProtocol.function("clear_highlight", "Removes the ring."))
            put(LiveProtocol.function("press", "Presses something on screen for her. Returns what the screen shows afterwards.",
                listOf(Param("element", "INTEGER", "Its number from look_at_screen."), named, agreed)))
            put(LiveProtocol.function("type_text", "Types into a text box, replacing what is in it. Returns the screen afterwards.",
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
        put(LiveProtocol.function("find_contact", "Looks someone up in the tablet's contacts, for their phone number and email address.",
            listOf(Param("name", "STRING", "Their name, or part of it."))))
        put(LiveProtocol.function("write_email", "Opens a new email in Gmail with these filled in, ready for her to check and send.",
            listOf(Param("to", "STRING", "Their email address."), Param("subject", "STRING", "The subject.", required = false),
                Param("body", "STRING", "The message.", required = false))))
        put(LiveProtocol.function("contact_person", "Gets in touch with someone on her home screen. A call ends the helper, as the call takes over the tablet.",
            listOf(Param("name", "STRING", "Their name as on her home screen."),
                Param("how", "STRING", "How. Leave out to use the way her home screen uses for them.", required = false,
                    choices = listOf("phone", "whatsapp_voice", "whatsapp_video", "whatsapp_message")),
                Param("message", "STRING", "For a WhatsApp message, the words to type in. She or you then press send.", required = false),
                agreed)))
        put(LiveProtocol.function("stop_helper", "Switches the helper off once you have said goodbye."))
    }

    /** Runs one call. The result is always an object, with "error" when it couldn't be done. */
    suspend fun run(name: String, args: JSONObject): JSONObject = try {
        when (name) {
            "look_at_screen" -> look(args.optBoolean("picture"))
            "highlight" -> {
                val id = which(args) ?: return wrongNumber(args)
                needScreen { it.highlight(id, args.optString("caption")) }
                    ?: ok("The ring is round \"${elementLabel(id)}\". Tell her where it is, then wait: you'll be told when she presses it.")
            }
            "clear_highlight" -> { screen?.clearHighlight(); ok("Done.") }
            "press" -> {
                val id = which(args) ?: return wrongNumber(args)
                val label = elementLabel(id)
                if (label != null && HelperRules.needsHerYes(label) && !args.optBoolean("she_agreed")) {
                    fail("Pressing \"$label\" can't be undone. Ask her first, and only press once she says yes.")
                } else needScreen { it.press(id) } ?: after("Pressed \"$label\".")
            }
            "type_text" -> {
                val id = which(args) ?: return wrongNumber(args)
                needScreen { it.type(id, args.getString("text")) } ?: after("Typed.")
            }
            "scroll" -> needScreen { it.scroll(args.optString("direction") != "up", args.optInt("element").takeIf { e -> e > 0 }) }
                ?: after("Scrolled.")
            "go_back" -> { screen?.back(); after("Went back.") }
            "go_home" -> { goHome(); if (screen != null) after("Home screen showing.") else ok("Home screen showing.") }
            "open_app" -> openApp(args.getString("name"))
            "open_web_page" -> {
                val url = cleanUrl(args.getString("address")) ?: return fail("That isn't a web address.")
                val from = homeInFront()
                withContext(Dispatchers.Main) { openWebPage(context, url) }
                after("Opened $url.", leaving = from)
            }
            "find_contact" -> findContact(args.getString("name"))
            "write_email" -> writeEmail(args.getString("to"), args.optString("subject"), args.optString("body"))
            "contact_person" -> contact(args)
            "stop_helper" -> { host.stopAfterSpeaking(); ok("Switching off.") }
            else -> fail("There is no $name.")
        }
    } catch (e: Exception) {
        Log.w(TAG, "$name failed", e)
        fail("That didn't work: ${e.message ?: e.javaClass.simpleName}")
    }

    private suspend fun look(picture: Boolean): JSONObject {
        val eyes = screen ?: return fail(NO_SCREEN)
        val snapshot = settled(eyes)
        val result = JSONObject().put("app", snapshot.app).put("screen", snapshot.text.ifBlank { NOTHING_YET })
        if (picture || snapshot.needsPicture) {
            val jpeg = eyes.picture()
            if (jpeg != null) {
                host.sendPicture(jpeg)
                result.put("picture", "A picture of the screen has been sent as well.")
            }
        }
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
        return ok(done).put("app", snapshot.app).put("screen_now", snapshot.text.ifBlank { NOTHING_YET })
    }

    /** The screen, once there is something on it: an app that is still opening shows nothing for a moment. */
    /** [leaving] is the app being left, as an app that is opening for the first time in a while can take some seconds. */
    private suspend fun settled(eyes: ScreenHelper, leaving: String? = null): Snapshot {
        var snapshot = withContext(Dispatchers.Main) { eyes.look() }
        repeat(SETTLE_TRIES) {
            if (snapshot.elements.isNotEmpty() && snapshot.packageName != leaving) return snapshot
            delay(SETTLE_MS / 2)
            snapshot = withContext(Dispatchers.Main) { eyes.look() }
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
        return after("Opened ${app.label}.", leaving = context.packageName)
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
        return after("The new email is open with everything filled in. It hasn't been sent.", leaving = from)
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
            return if (opened) after("${person.name}'s WhatsApp chat is open with the message typed in. It hasn't been sent.", leaving = from)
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
        const val NOTHING_YET = "(Nothing to read yet: the app is probably still opening. Tell her it's loading, wait a few seconds, then look again.)"
        const val MAX_CONTACTS = 5
        const val GMAIL = "com.google.android.gm"
        const val NO_SCREEN = "The screen helper is turned off, so you can't see or touch the screen. Ask her what she can see."
    }
}
