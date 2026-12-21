package com.oldlauncher.app.helper

/** Rules that keep the helper safe, kept apart from Android so they can be tested. */
object HelperRules {
    private val risky = Regex(
        """\b(send|delete|remove|bin|trash|discard|pay|buy|purchase|order|checkout|install|uninstall|allow|accept|agree|""" +
            """confirm|call|dial|answer|decline|sign out|log out|logout|reset|erase|format|block|report|unsubscribe|sos|""" +
            """subscribe|forward|reply all|share|post|publish|transfer|donate|book)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** Pressing these does something that can't be taken back, so she has to have said yes first. */
    fun needsHerYes(label: String): Boolean = risky.containsMatchIn(label)

    /** The button that turns cookies down, when [label] is the one that takes them all and both are [onScreen]. */
    fun turnsDown(label: String, onScreen: Collection<String>): String? =
        if (!ACCEPT_ALL.containsMatchIn(label)) null else onScreen.find { REJECT_ALL.containsMatchIn(it) }

    private val ACCEPT_ALL = Regex("""^(accept|allow|agree to) (all|cookies)\b""", RegexOption.IGNORE_CASE)
    private val REJECT_ALL = Regex("""^(reject|decline|refuse) (all|cookies)\b|^(only )?(necessary|essential) (cookies )?only\b""", RegexOption.IGNORE_CASE)

    private val stop = Regex(
        """stop|(stop|end|finish|close) (it|that|this|now|listening|talking|helping|(the )?(helper|chat|call|conversation|session))|""" +
            """(good ?)?bye( bye)?|that( i)?s all|(switch|turn) (yourself |the helper |it )?off|you can (stop|go)|""" +
            """i dont need (you|any more help|any help)( any ?more)?""",
    )
    private val polite = Regex("""\b(ok|okay|right|no|yes|well|um|oh|thanks|thank you|cheers|please|now|then|gemini|helper|for now|for today|for your help|very much|can you|could you|just)\b""")

    /**
     * Whether all she said was that she wants it to stop, so it stops even if Gemini doesn't. Only when that is the
     * whole of it: "how do I stop these emails" is not, nor is "I'm done", which may only mean with one step.
     */
    fun asksToStop(said: String): Boolean {
        val words = said.lowercase().replace(Regex("['\u2019]"), "").replace(Regex("[^a-z]+"), " ").trim()
        if (words.isEmpty() || words.length > 80) return false
        if (stop.matches(words)) return true
        return stop.matches(words.replace(polite, " ").replace(Regex(" +"), " ").trim())
    }

    /** Whether she has asked to be guided (true) or to have it done for her (false), or null if she hasn't said. */
    fun wantsGuiding(said: String): Boolean? {
        val words = said.lowercase().replace(Regex("['\\u2019]"), "")
        return when {
            TAKE_OVER.containsMatchIn(words) -> false
            GUIDE_ME.containsMatchIn(words) -> true
            else -> null
        }
    }

    private val TAKE_OVER = Regex("""\b(do|finish|write|send) (it|that|this|one|the rest) for me\b|\byou (can |just |please )*do it\b|\btake over\b|\bdont (guide|show) me\b""")
    private val GUIDE_ME = Regex("""\b(show me (how|what|where)|guide me|teach me|(talk|take|walk) me through|do it myself|help me do it)\b""")

    /** Whether it has asked her to press something on the screen, which it should have put a ring round. */
    fun asksHerToPress(said: String): Boolean = Regex("[^.!?]+[.!?]?").findAll(said).any { match ->
        val sentence = match.value.lowercase().replace('\u2019', '\'')
        PRESS.containsMatchIn(sentence) && !sentence.endsWith("?") && !NOT_HERS.containsMatchIn(sentence)
    }

    private val PRESS = Regex("""\b(press|tap)\b""")
    /** What it is doing itself, and what can't have a ring round it. */
    private val NOT_HERS = Regex("""\b(i|i'll|i'm|me|i've|you'll)\b|\b(back|home|power|stop|helper) button\b|\bkey(board)?\b""")

    private val money = Regex(
        """bank|paypal|wallet|monzo|revolut|starling|nationwide|halifax|barclays|lloyds|natwest|santander|hsbc|""" +
            """\btsb\b|first ?direct|metro ?bank|building society|coinbase|crypto|binance|western ?union|""" +
            """remitly|wise\.com|com\.transferwise|teamviewer|anydesk|quicksupport|rustdesk|remote ?desktop""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Apps the helper may show her around but never press or type in: banks and other ways to move money, and
     * apps that let a stranger control the tablet, which scammers ask people to install.
     */
    fun handsOff(packageName: String, appName: String): Boolean =
        money.containsMatchIn(packageName) || money.containsMatchIn(appName) ||
            packageName.endsWith(".packageinstaller")

    /** Where something is on the screen, in words she can follow. */
    fun where(left: Int, top: Int, right: Int, bottom: Int, width: Int, height: Int): String {
        if (width <= 0 || height <= 0) return ""
        val x = (left + right) / 2f / width
        val y = (top + bottom) / 2f / height
        val across = when {
            x < 0.34f -> "left"
            x > 0.66f -> "right"
            else -> "middle"
        }
        val down = when {
            y < 0.2f -> "top"
            y > 0.8f -> "bottom"
            else -> "middle"
        }
        return when {
            down == "middle" && across == "middle" -> "middle"
            down == "middle" -> "$across side"
            across == "middle" -> down
            else -> "$down $across"
        }
    }

    /** The app whose name is most like [asked], if any is close enough. */
    fun <T> bestMatch(asked: String, options: List<T>, name: (T) -> String): T? {
        val want = simple(asked)
        if (want.isEmpty()) return null
        options.find { simple(name(it)) == want }?.let { return it }
        options.filter { simple(name(it)).startsWith(want) }.minByOrNull { name(it).length }?.let { return it }
        options.filter { simple(name(it)).contains(want) }.minByOrNull { name(it).length }?.let { return it }
        // "the email" for Gmail, "whats app" for WhatsApp and so on.
        val words = want.split(' ').filter { it.length > 2 && it !in FILLER }
        options.find { option -> words.isNotEmpty() && words.all { simple(name(option)).replace(" ", "").contains(it) } }
            ?.let { return it }
        return (listOf(want.replace(" ", "")) + words).firstNotNullOfOrNull { word ->
            ALIASES[word]?.let { alias -> options.filter { simple(name(it)).contains(alias) }.minByOrNull { name(it).length } }
        }
    }

    private fun simple(text: String) = text.lowercase().replace(Regex("[^a-z0-9 ]"), "").replace(Regex(" +"), " ").trim()

    private val FILLER = setOf("the", "app", "my", "open")
    private val ALIASES = mapOf(
        "email" to "gmail", "emails" to "gmail", "mail" to "gmail", "internet" to "chrome", "web" to "chrome",
        "browser" to "chrome", "pictures" to "photos", "videos" to "youtube", "video" to "youtube",
    )

    /** Keeps what is read out from the screen short enough to send. */
    /**
     * Which element Gemini means, given the number and the words it gave for it. It sometimes gets the number wrong,
     * so the words win: the number is kept only if its words match, otherwise the element with those words is used.
     * Null when nothing on screen has those words.
     */
    fun whichElement(id: Int, name: String, labels: Map<Int, String>): Int? {
        val wanted = plain(name)
        if (wanted.isEmpty()) return id.takeIf { it in labels }
        // Whole words only, and never a different number: "15" is not the "1" on a clock.
        val numbers = numbersIn(wanted)
        fun matches(label: String): Boolean {
            val here = plain(label)
            if (here.isEmpty()) return false
            if ((numbers.isNotEmpty() || here.all { it.isDigit() }) && numbersIn(here) != numbers) return false
            return " $here".contains(" $wanted") || " $wanted ".contains(" $here ") || (here.all { it.isDigit() } && numbersIn(here) == numbers)
        }
        labels[id]?.let { if (matches(it)) return id }
        labels.entries.firstOrNull { plain(it.value) == wanted }?.let { return it.key }
        return labels.entries.filter { matches(it.value) }.minByOrNull { plain(it.value).length }?.key
    }

    private fun numbersIn(text: String) = Regex("\\d+").findAll(text).map { it.value.trimStart('0').ifEmpty { "0" } }.toList()

    /** Buttons that finish something off, after which what was saved needs checking against what she asked for. */
    fun finishes(label: String): Boolean = FINISH.matches(plain(label))

    private val FINISH = Regex("""(ok|okay|save|done|set|add|create|apply|finish|update)( (alarm|event|timer|reminder|contact|changes))?""")

    private fun plain(text: String) = text.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    fun clip(text: String, max: Int): String {
        val flat = text.replace(Regex("\\s+"), " ").trim()
        return if (flat.length <= max) flat else flat.take(max - 1).trimEnd() + "…"
    }
}
