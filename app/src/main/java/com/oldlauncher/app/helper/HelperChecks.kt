package com.oldlauncher.app.helper

/** A text box on screen: what it is called, and what is really in it ("" when nothing has been typed yet). */
data class Box(val name: String, val typed: String)

/**
 * Checks that something asked for has really happened, so Gemini never has to take it on trust. Kept apart from
 * Android so they can be tested.
 */
object HelperChecks {
    /** What is really in a text box. Android gives an empty box's hint, such as "Subject", as if it were typed in. */
    fun typedIn(text: String, hint: String, showingHint: Boolean): String =
        if (showingHint || (hint.isNotBlank() && plain(text) == plain(hint))) "" else text

    /** Whether a box holds what was meant to go in it, allowing for tidying up by the app, as phone numbers often get. */
    fun holds(wanted: String, shown: String): Boolean {
        val want = plain(wanted)
        val has = plain(shown)
        if (want.isEmpty()) return has.isEmpty()
        if (has.contains(want)) return true
        val digits = want.filter(Char::isDigit)
        return digits.length >= 5 && want.none(Char::isLetter) && has.filter(Char::isDigit) == digits
    }

    /**
     * The boxes that would go off empty if [label] were pressed. Not the address ones, which often look empty once
     * an address has gone in, and which emails won't send without anyway.
     */
    fun leftEmpty(label: String, boxes: List<Box>): List<String> =
        if (!SEND.containsMatchIn(label)) emptyList()
        else boxes.filter { it.typed.isBlank() && it.name.isNotBlank() && !NOT_NEEDED.containsMatchIn(it.name) }.map { it.name }

    /**
     * Whether the screen is showing something else now: most of what it said has gone, or several new things have
     * come, as pages of search results share most of their buttons.
     */
    fun movedOn(before: Collection<String>, now: Collection<String>): Boolean {
        val had = before.filter { it.isNotBlank() }.toSet()
        if (had.isEmpty()) return false
        return had.count { it in now } < had.size * 0.6 || now.count { it.isNotBlank() && it !in had } >= NEW_THINGS
    }

    /** Whether [first] comes before [second] on the page, so going to it is going back rather than skipping ahead. */
    fun isBefore(first: String, second: String, boxes: List<Box>): Boolean {
        val names = boxes.map { it.name }
        return first in names && second in names && names.indexOf(first) < names.indexOf(second)
    }

    /** The boxes before [name] on the page that she may have gone past without filling in. */
    fun passedOver(name: String, boxes: List<Box>): List<String> = boxes.takeWhile { it.name != name }
        .filter { it.typed.isBlank() && it.name.isNotBlank() && !NOT_NEEDED.containsMatchIn(it.name) }.map { it.name }
        .takeIf { boxes.any { box -> box.name == name } }.orEmpty()

    private fun plain(text: String) = text
        .replace('’', '\'').replace('‘', '\'').replace('“', '"').replace('”', '"')
        .replace(Regex("\\s+"), " ").trim().lowercase()

    private const val NEW_THINGS = 4
    private val SEND = Regex("""\b(send|submit|post)\b""", RegexOption.IGNORE_CASE)
    private val NOT_NEEDED = Regex("""^(to|cc|bcc|from)\b|search|recipient|optional""", RegexOption.IGNORE_CASE)
}

/** What has happened with a text box she was shown. */
sealed interface BoxNews {
    /** She has pressed it, but nothing is in it yet, or only what was there before. */
    data object Pressed : BoxNews

    /** She has typed this and paused. */
    data class Typed(val text: String) : BoxNews

    /** She has gone on to [other] and left it empty. */
    data class LeftEmpty(val other: String) : BoxNews

    /** She typed [text], and the screen has moved on, as it does after a search. */
    data class Done(val text: String) : BoxNews

    /** It went from the screen with nothing typed in it. */
    data object GoneEmpty : BoxNews
}

/**
 * Follows one text box from being pointed out to having something in it. Pressing a box is only the start: the step
 * is done once she has typed in it. [before] is what was in it, and [focusBefore] the box that was ready to type in,
 * when it was pointed out.
 */
class BoxWatch(val name: String, private val before: String, private val focusBefore: String?) {
    private var text = before
    private var changedAt = 0L
    private var told = before
    private var pressed = false

    /** Whether she has got to it, by pressing it or starting to type. */
    val started get() = pressed
    private var toldLeft: String? = null

    /** The last thing she typed, even if the box has emptied since. */
    var typedByHer: String? = null
        private set

    /** What has gone into it, or null if nothing has. An address can leave the box and become a button beside it. */
    val filled: String? get() = text.takeIf { it.isNotBlank() }

    /** She touched the box itself, which may have been ready to type in all along. */
    fun touched() { touched = true }
    private var touched = false

    /** Whether Gemini has been told all that has been typed so far. */
    val allTold get() = text == told

    /**
     * [now] is the time in milliseconds, [typed] what is in the box or null if it has gone from the screen, and
     * [focus] the name of the box ready to type in. [becameButton] finds what was typed if it is now a button.
     */
    fun update(now: Long, typed: String?, focus: String?, becameButton: (String) -> String?): BoxNews? {
        if (typed == null) {
            told = text
            return typedByHer?.let(BoxNews::Done) ?: if (text.isBlank()) BoxNews.GoneEmpty else null
        }
        val current = if (typed.isBlank() && text.isNotBlank()) becameButton(text).orEmpty() else typed
        if (current != text) {
            text = current
            changedAt = now
            pressed = true
            toldLeft = null
            if (text.isNotBlank()) typedByHer = text
        }
        if (text != told) {
            if (text.isBlank()) told = text
            // Going on to another box means she has finished with this one.
            else if (now - changedAt >= PAUSE_MS || (focus != null && focus != name && now - changedAt >= SHORT_PAUSE_MS)) {
                told = text
                return BoxNews.Typed(text)
            }
            return null
        }
        if (!pressed && (touched || (focus == name && focusBefore != name))) {
            pressed = true
            return BoxNews.Pressed
        }
        if (text.isBlank() && focus != null && focus != name && focus != toldLeft && (pressed || focus != focusBefore)) {
            toldLeft = focus
            return BoxNews.LeftEmpty(focus)
        }
        return null
    }

    companion object {
        /** She may type slowly, with gaps while she looks for a letter. */
        const val PAUSE_MS = 4000L
        const val SHORT_PAUSE_MS = 1000L
    }
}
