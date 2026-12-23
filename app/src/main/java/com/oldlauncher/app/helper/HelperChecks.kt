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
        if (showingHint || (hint.isNotBlank() && plain(text) == plain(hint)) || (hint.isBlank() && isPrompt(text))) "" else text

    /** Words an app shows in an empty box without saying they are only a hint, as WhatsApp does with "Message". */
    fun isPrompt(text: String): Boolean = PROMPT.matches(text.trim())

    private val PROMPT = Regex("""((type|write|enter) )?(a |your |here )?(message|text message|reply|caption|comment|search)( here)?(…|\.\.\.)?|compose( an?| your)? (email|message)""", RegexOption.IGNORE_CASE)

    /** Whether a browser's page is missing from what can be read, going by how far down everything is: only its own bars are left. */
    fun pageMissing(middles: List<Int>, height: Int) = middles.none { it in height / 5..height * 4 / 5 }

    /** Who an email is already going to. Once chosen, a person leaves the To box and is shown beside it instead. */
    fun recipients(words: Collection<String>): String? =
        words.firstNotNullOfOrNull { RECIPIENTS.matchEntire(it.trim())?.groupValues?.get(1)?.trim(' ', ',')?.takeIf(String::isNotBlank) }

    private val RECIPIENTS = Regex("""(?:to )?recipients?: ?(.+)""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /** Whether [name] is the box for who a message is to. */
    fun isForAddress(name: String): Boolean = ADDRESS.containsMatchIn(name)

    private val ADDRESS = Regex("""^to\b|\brecipients?\b""", RegexOption.IGNORE_CASE)

    /** How far to move the page to bring in the part of something that is out of sight, or 0. Down the page is more than 0. */
    fun toBringIn(top: Int, bottom: Int, height: Int, viewTop: Int, viewBottom: Int): Int {
        val hidden = height - (bottom - top)
        return when {
            hidden <= 0 || height > viewBottom - viewTop -> 0
            bottom >= viewBottom - 2 -> hidden
            top <= viewTop + 2 -> -hidden
            else -> 0
        }
    }

    /** Something on the screen and the space it takes up. */
    data class Cell(val words: String, val left: Int, val top: Int, val right: Int, val bottom: Int, val button: Boolean = false)

    /**
     * The rows of any table among [cells], which are in the order the page lists them. Listed one word at a time, it is
     * too easy to take the time from one row and the place from another. Empty unless there are at least two rows with
     * numbers in them, as most things side by side aren't a table.
     */
    fun rows(cells: List<Cell>): List<String> {
        val left = cells.withIndex().filter { it.value.words.isNotBlank() && it.value.words.length <= MAX_CELL }.toMutableList()
        val rows = mutableListOf<List<Cell>>()
        while (left.isNotEmpty()) {
            val first = left.removeAt(0)
            val row = mutableListOf(first)
            // Something behind a pop-up can be level with it, but isn't listed anywhere near it.
            for (next in left.toList()) {
                if (next.index - row.last().index > NEAR) break
                if (sideBySide(first.value, next.value) && row.none { overlaps(it.value, next.value) }) row += next
            }
            if (row.size >= MIN_CELLS) {
                left.removeAll(row.toSet())
                rows += row.map { it.value }.sortedBy { it.left }
            }
        }
        // A row of nothing but buttons is a toolbar.
        val table = rows.filterNot { row -> row.all { it.button } }.sortedBy { it.first().top }
        val numbered = table.map { row -> row.any { cell -> cell.words.any(Char::isDigit) } }
        if (numbered.count { it } < 2) return emptyList()
        // Those without a number are only worth having as headings.
        return table.filterIndexed { i, _ -> numbered[i] || numbered.getOrElse(i + 1) { false } }.map { row -> row.joinToString(" | ") { it.words.replace('\n', ' ').trim() } }
    }

    /** Not always quite level: a label at the end of a row can sit a little higher than the rest of it. */
    private fun sideBySide(a: Cell, b: Cell) =
        (minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)) * 10 >= minOf(a.bottom - a.top, b.bottom - b.top) * 3

    private fun overlaps(a: Cell, b: Cell) = a.left < b.right - SLIGHTLY && b.left < a.right - SLIGHTLY

    private const val MAX_CELL = 60
    private const val MIN_CELLS = 3
    private const val NEAR = 8
    private const val SLIGHTLY = 4

    /**
     * Which of [texts], in the order a page has them, is or starts what [words] mean: all of them together if they are
     * anywhere, and if not, the first few things side by side that have every one of them, such as a row of a table.
     * The most likely come first.
     */
    fun findWords(words: String, texts: List<String>): List<Int> {
        val wanted = bare(words)
        if (wanted.isEmpty()) return emptyList()
        val all = texts.map { " ${bare(it)} " }
        // The shortest is the thing itself, rather than something that only mentions it.
        all.withIndex().filter { " $wanted " in it.value }.sortedBy { it.value.length }.map { it.index }.toList().takeIf { it.isNotEmpty() }?.let { return it }
        val each = wanted.split(' ').filter { it.length > 1 && it !in LITTLE_WORDS }.toSet()
        if (each.size < 2) return emptyList()
        return all.indices.mapNotNull { start ->
            val first = each.filter { " $it " in all[start] }
            if (first.isEmpty()) return@mapNotNull null
            var missing = each - first.toSet()
            var end = start
            while (missing.isNotEmpty() && ++end < all.size && end - start < NEAR) missing = missing.filterNot { " $it " in all[end] }.toSet()
            if (missing.isEmpty()) start to end - start else null
        }.sortedBy { it.second }.map { it.first }
    }

    private fun bare(text: String) = text.lowercase().replace(Regex("[^\\p{L}\\p{N}:.]+"), " ").replace(Regex("[:.](?= |$)"), "").replace(Regex(" +"), " ").trim()
    private val LITTLE_WORDS = setOf("the", "to", "from", "of", "at", "on", "in", "for", "and", "is")

    /** Whether a box holds what was meant to go in it, allowing for tidying up by the app, as phone numbers often get. */
    fun holds(wanted: String, shown: String): Boolean {
        val want = plain(wanted)
        val has = plain(shown)
        if (want.isEmpty()) return has.isEmpty()
        if (has.contains(want)) return true
        val digits = want.filter(Char::isDigit)
        return digits.length >= 5 && want.none(Char::isLetter) && has.filter(Char::isDigit) == digits
    }

    /** Whether [now] is all of [before] and more besides. */
    fun addedTo(now: String, before: String): Boolean = plain(now).let { it != plain(before) && it.contains(plain(before)) }

    fun isSend(label: String): Boolean = SEND.containsMatchIn(label)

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

    /** Whether a page that has moved is still the same one, a bit further along, going by what it said [before] and says [now]. */
    fun onlyScrolled(before: Collection<String>, now: Collection<String>): Boolean {
        val had = before.filter { it.isNotBlank() }.toSet()
        val same = had.count { it in now }
        return same >= 2 && same * 4 >= had.size
    }

    /** Whether [first] comes before [second] on the page, so going to it is going back rather than skipping ahead. */
    fun isBefore(first: String, second: String, boxes: List<Box>): Boolean {
        val names = boxes.map { it.name }
        return first in names && second in names && names.indexOf(first) < names.indexOf(second)
    }

    /** Something it has typed, and the box it went in. No name when that can't be seen, as in the messages app. */
    data class Entry(val text: String, val box: String)

    /**
     * Whether it has [said] that it has typed something which isn't there. It sometimes says so without having done it,
     * and an app can lose what was typed. [entries] is what it really has typed for her.
     */
    fun claimsWhatIsNotThere(said: String, boxes: List<Box>, entries: List<Entry>): Boolean {
        val claim = CLAIM.find(said.replace('\u2019', '\'')) ?: return false
        val rest = claim.groupValues[2]
        if (Regex("\\bsent\\b").containsMatchIn(rest.lowercase())) return false
        val words = (QUOTED.find(rest)?.groupValues?.get(1) ?: rest.substringAfter(':', "")).trim()
        // "I've put it on the screen" says nothing about typing.
        if (words.isEmpty() && claim.groupValues[1].lowercase() !in listOf("typed", "written")) return false
        val filled = boxes.filter { it.typed.isNotBlank() }
        if (words.isEmpty() && filled.isNotEmpty() || filled.any { alike(it.typed, words) }) return false
        val entry = entries.lastOrNull { words.isEmpty() || alike(it.text, words) } ?: return true
        // An address leaves its box once it has gone in, and a box out of sight may well still have it.
        return !isForAddress(entry.box) && boxes.any { it.name.isNotBlank() && it.name == entry.box && it.typed.isBlank() }
    }

    /** Whether what it says is what is written, allowing for how speech is written down, as in "Hihow are you". */
    /**
     * What is different about the screen [now] from how it was [before], or null if so much is that it is better sent
     * whole. Things keep their numbers for as long as they are there, so the ones left out can still be used.
     */
    fun changes(before: String, now: String): String? {
        if (before.isBlank() || now.isBlank()) return null
        val (was, is_) = before.trimEnd().lines() to now.trimEnd().lines()
        val fresh = is_ - was.toSet()
        if (fresh.sumOf { it.length + 1 } > now.length * MOST_CHANGED) return null
        fun numbers(lines: List<String>) = lines.mapNotNull { NUMBER.find(it)?.value }
        val gone = numbers(was) - numbers(is_).toSet()
        if (fresh.isEmpty() && gone.isEmpty()) return "Exactly the same as the last screen you were given."
        return buildString {
            append("The same as the last screen you were given, with the same numbers, except:\n")
            if (gone.isNotEmpty()) append("Gone: ").append(gone.joinToString(" ")).append('\n')
            if (fresh.isNotEmpty()) append("New or changed:\n").append(fresh.joinToString("\n")).append('\n')
        }
    }

    private val NUMBER = Regex("""^\[\d+]""")
    private const val MOST_CHANGED = 0.5

    /** The same but for capitals, spaces and full stops. */
    fun isSame(shown: String, said: String): Boolean = squash(shown).let { it.isNotEmpty() && it == squash(said) }

    /** Whether [typed] is the start of what she [said], with some still to go. */
    fun isStartOf(typed: String, said: String): Boolean = squash(typed).let { it.isNotEmpty() && it != squash(said) && squash(said).startsWith(it) }

    private fun squash(text: String) = text.lowercase().filter(Char::isLetterOrDigit)

    fun alike(shown: String, said: String): Boolean {
        val a = squash(shown)
        val b = squash(said)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b || minOf(a.length, b.length) >= 5 && (a in b || b in a)) return true
        val pairs = a.zipWithNext().toMutableList()
        val other = b.zipWithNext()
        val total = pairs.size + other.size
        return total > 0 && other.count { pairs.remove(it) } * 2 >= total * 0.6
    }

    private val CLAIM = Regex("""\bI(?:'ve| have) (?:now |just |already |also )*(typed|written|put|entered|added)\b(.*)""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val QUOTED = Regex("[\"\u201c]([^\"\u201d]+)[\"\u201d]")

    /** Whether enough of it has been said to know what it says it has typed. */
    fun claimIsWhole(said: String): Boolean {
        val rest = CLAIM.find(said.replace('\u2019', '\''))?.groupValues?.get(2) ?: return false
        return QUOTED.containsMatchIn(rest) || rest.none { it == '"' || it == '\u201c' } && Regex("[.!?]").containsMatchIn(rest)
    }

    /** Whether there is somewhere on the screen to write a message, and not only to search or give an address. */
    fun canWrite(boxes: List<Box>): Boolean = boxes.any { WRITING.containsMatchIn(it.name) && !NOT_NEEDED.containsMatchIn(it.name) }

    private val WRITING = Regex("""\b(message|subject|compose|reply|comment|caption|note)\b""", RegexOption.IGNORE_CASE)

    /** Every box with nothing in it that she would be expected to fill in. */
    fun stillEmpty(boxes: List<Box>): List<String> =
        boxes.filter { it.typed.isBlank() && it.name.isNotBlank() && !NOT_NEEDED.containsMatchIn(it.name) }.map { it.name }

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

    /** She has typed this and paused. [accepted] when the app has taken it, as Gmail does with an address, and shows it beside the box instead. */
    data class Typed(val text: String, val accepted: Boolean = false) : BoxNews

    /** She has taken out all that was in it, as she wanted to. */
    data object Emptied : BoxNews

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
class BoxWatch(val name: String, private val before: String, focusBefore: String?) {
    /** The box that was ready to type in at the start. Not always known then, so the first one seen will do. */
    var focusBefore = focusBefore
        private set
    private var accepted = false
    private var text = before
    /** What she said she would type, if she has. Once it is all there she has finished. Nothing at all ("") when it is to be emptied. */
    var expected: String? = null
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
        if (focusBefore == null && focus != name) focusBefore = focus
        val button = if (typed.isBlank() && text.isNotBlank()) becameButton(text) else null
        accepted = !button.isNullOrBlank() && HelperChecks.isForAddress(name)
        val current = if (typed.isBlank() && text.isNotBlank()) button.orEmpty() else typed
        if (current != text) {
            text = current
            changedAt = now
            pressed = true
            toldLeft = null
            if (text.isNotBlank()) typedByHer = text
        }
        if (text != told) {
            if (text.isBlank()) {
                if (expected == "") {
                    if (now - changedAt < SHORT_PAUSE_MS) return null
                    told = text
                    return BoxNews.Emptied
                }
                told = text
            }
            // Going on to another box means she has finished with this one.
            else if (now - changedAt >= (if (expected?.let { HelperChecks.isSame(text, it) } == true) SHORT_PAUSE_MS else if (LOOKS_DONE.containsMatchIn(text.trim())) SHORTER_PAUSE_MS else PAUSE_MS) || (focus != null && focus != name && now - changedAt >= SHORT_PAUSE_MS)) {
                told = text
                return BoxNews.Typed(text, accepted)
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
        const val PAUSE_MS = 7000L
        /** After a full stop or a whole email address she has more likely finished. */
        const val SHORTER_PAUSE_MS = 3000L
        private val LOOKS_DONE = Regex("""[.!?]$|^\S+@\S+\.(com|uk|net|org|im|ie)$""")
        const val SHORT_PAUSE_MS = 1000L
    }
}
