package com.oldlauncher.app.helper

import java.util.Calendar

/** Rules that keep the helper safe, kept apart from Android so they can be tested. */
object HelperRules {
    private val risky = Regex(
        """\b(send|delete|remove|bin|trash|discard|pay|buy|purchase|order|checkout|install|uninstall|allow|accept|agree|""" +
            """confirm|call|dial|answer|decline|sign out|log out|logout|reset|erase|format|block|report|unsubscribe|sos|""" +
            """subscribe|forward|reply all|share|post(?! office)|publish|transfer|donate|book|submit|clear|empty|bid|bet|""" +
            """upgrade|renew|top up|withdraw|start (your |my )?(free )?trial|free trial|try (it )?(for )?free|join now)\b""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Pressing these does something that can't be taken back, so she has to have said yes first. [around] is what else
     * the same window says, as "OK" can mean anything. Long labels are usually an email or a news story that happens
     * to use one of the words, so in those it only counts at the start.
     */
    fun needsHerYes(label: String, around: Collection<String> = emptyList()): Boolean {
        val words = plain(label)
        if (words.isEmpty()) return true
        val found = risky.find(words)
        if (found != null && (found.range.first == 0 || words.count { it == ' ' } < SHORT_LABEL)) return true
        return isJustOk(label) && around.any { it.contains('?') && risky.containsMatchIn(it) }
    }

    /**
     * Whether an alarm for one of [days] has to be set to repeat. The clock can only be asked for the next time that comes
     * round, or for a day every week, so "tomorrow" given as a day of the week mustn't ring every week for ever.
     */
    fun alarmRepeats(days: List<Int>, hour: Int, minute: Int, everyWeek: Boolean, now: Calendar): Boolean {
        if (everyWeek || days.size > 1) return true
        val next = (now.clone() as Calendar).apply {
            if (get(Calendar.HOUR_OF_DAY) * 60 + get(Calendar.MINUTE) >= hour * 60 + minute) add(Calendar.DAY_OF_YEAR, 1)
        }
        return next.get(Calendar.DAY_OF_WEEK) != days.single()
    }

    /** The hour and minute in a time such as "07:30", or null if it isn't one. */
    fun timeIn(text: String): Pair<Int, Int>? {
        val (hour, minute) = Regex("""^(\d{1,2})[:.](\d{2})$""").find(text.trim())?.destructured ?: return null
        return (hour.toInt() to minute.toInt()).takeIf { it.first < 24 && it.second < 60 }
    }

    /**
     * The times of day in what she said, such as "twenty to eight", in minutes past twelve. Morning and evening are the
     * same, as she seldom says which. Gemini can get the sum wrong, and an alarm at the wrong time is worse than none.
     */
    fun timesSaid(said: String): Set<Int> {
        var left = said.lowercase().replace('-', ' ').replace(Regex("""\s+"""), " ")
        val found = mutableSetOf<Int>()
        fun take(pattern: Regex, minutes: (List<String>) -> Int?) {
            left = pattern.replace(left) { m -> minutes(m.groupValues)?.let { found += Math.floorMod(it, HALF_DAY); " , " } ?: m.value }
        }
        fun hour(word: String) = (NUMBERS[word] ?: word.toIntOrNull())?.takeIf { it <= 24 }?.times(60)
        fun minute(word: String) = (NUMBERS[word] ?: word.toIntOrNull())?.takeIf { it < 60 }
        take(PAST_OR_TO) { (_, some, way, at) -> hour(at)?.let { h -> minute(some)?.let { if (way == "to" || way == "before") h - it else h + it } } }
        take(Regex("""\b(\d{1,2})[:.](\d{2})\b""")) { (_, at, some) -> hour(at)?.let { h -> minute(some)?.let { h + it } } }
        take(Regex("""\bhalf $HOUR\b""")) { (_, at) -> hour(at)?.plus(30) }
        take(Regex("""\b$HOUR (?:oh )?($MINUTE_WORDS|[0-5]\d)\b(?! (?:minutes?|hours?|days?))""")) { (_, at, some) -> hour(at)?.let { h -> minute(some)?.let { h + it } } }
        take(Regex("""\b$HOUR ?(?:o'? ?clock|am\b|pm\b|a\.m|p\.m|in the (?:morning|afternoon|evening)|at night)""")) { (_, at) -> hour(at) }
        take(Regex("""\b(?:at|for|by|till|until) $HOUR\b(?! (?:minutes?|hours?|days?|weeks?|people|of))""")) { (_, at) -> hour(at) }
        return found
    }

    /** Whether a line of YouTube's is a video to play, and not an advert or a channel. Its address can't always be had. */
    fun isVideo(line: Line): Boolean = "Sponsored" !in line.words && "/aclk" !in line.to &&
        ("/watch?v=" in line.to || line.link && Regex("""\d views\b.*\bago \d+ (second|minute|hour)""").containsMatchIn(line.words))

    enum class Newest { TEXT, WHATSAPP, EMAIL, ANY, PHOTO }

    /** What she wants the newest of, if that is all that [job] is, or null. One from somebody in particular has to be looked for. */
    fun newest(job: String): Newest? {
        if (NOT_JUST_NEWEST.containsMatchIn(job)) return null
        if (NEWEST_PHOTO.containsMatchIn(job)) return Newest.PHOTO
        if (!NEWEST.containsMatchIn(job)) return null
        val kinds = listOfNotNull(
            Newest.TEXT.takeIf { Regex("""\b(texts?|sms|text messages?)\b""", RegexOption.IGNORE_CASE).containsMatchIn(job) },
            Newest.WHATSAPP.takeIf { job.contains("whatsapp", ignoreCase = true) },
            Newest.EMAIL.takeIf { Regex("e-?mail", RegexOption.IGNORE_CASE).containsMatchIn(job) },
        )
        return kinds.singleOrNull() ?: Newest.ANY.takeIf { kinds.isNotEmpty() || Regex("""\bmessages?\b""", RegexOption.IGNORE_CASE).containsMatchIn(job) }
    }

    private val NEWEST = Regex("""\b(any|new|newest|latest|last|recent|most recent|unread|check)\b""", RegexOption.IGNORE_CASE)
    private val NEWEST_PHOTO = Regex("""\b(newest|latest|last|most recent)\b( \w+)? (photo|picture|photograph)\b""", RegexOption.IGNORE_CASE)
    private val NOT_JUST_NEWEST = Regex("""\b(send|write|reply|answer|delete|forward|compose|about|from (?!(any|some)(body|one)\b)\w+)\b""", RegexOption.IGNORE_CASE)

    /** The one telephone number in [words], as it is written there. */
    fun numberIn(words: String): String? = Regex("""(?<![\d.])\+?\d[\d ()-]{5,}\d""").findAll(words).map { it.value.trim() }.filter { n -> n.count(Char::isDigit) in 7..15 }.toList().singleOrNull()

    /** The day of the week she named, or null if she named none, or more than one. */
    fun weekdaySaid(said: String): java.time.DayOfWeek? =
        java.time.DayOfWeek.entries.filter { Regex("\\b${it.name.lowercase()}\\b").containsMatchIn(said.lowercase()) }.singleOrNull()

    private const val HALF_DAY = 12 * 60
    private const val HOUR = "(one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|\\d{1,2})"
    private const val MINUTE_WORDS = "twenty five|thirty five|forty five|fifty five|five|ten|fifteen|twenty|thirty|forty|fifty"
    private val PAST_OR_TO = Regex("""\b(half|quarter|twenty five|twenty|ten|five|\d{1,2})(?: minutes?)? (past|to|after|before) $HOUR\b""")
    private val NUMBERS = mapOf(
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10,
        "eleven" to 11, "twelve" to 12, "fifteen" to 15, "quarter" to 15, "twenty" to 20, "twenty five" to 25, "half" to 30, "thirty" to 30,
        "thirty five" to 35, "forty" to 40, "forty five" to 45, "fifty" to 50, "fifty five" to 55,
    )

    /** A tab in Chrome that isn't the one open, which it calls "BBC News, Selected Tab". */
    fun isOtherTab(label: String): Boolean = label.endsWith(", Tab")

    /** Buttons that only agree to whatever was asked. */
    fun isJustOk(label: String): Boolean = JUST_OK.matches(plain(label))

    private val JUST_OK = Regex("""ok|okay|yes|continue|confirm|proceed|done|i m sure|got it""")
    private const val SHORT_LABEL = 6

    /** Words for the same act, as she may be asked about "deleting" something the button calls "Move to bin". */
    private val ACTS = listOf(
        "send|sent|sending|submit|reply|forward|post|share|publish",
        "delete|deleting|remove|removing|bin|trash|discard|erase|clear|empty|get rid",
        "pay|paying|buy|buying|purchase|order|ordering|checkout|donate|transfer|book|booking|bid",
        "call|calling|ring|ringing|phone|phoning|dial|video|speak to|answer",
        "allow|allowing|accept|accepting|agree|confirm|let it|permission",
        "install|installing", "uninstall|uninstalling|remove|removing", "sign|signing|log|logging|logout", "block|blocking|report|reporting",
        "subscribe|subscribing|unsubscribe|unsubscribing", "reset|resetting|erase|format", "decline|declining|hang up|refuse", "sos|help|emergency",
    ).map { Regex("""\b($it)\b""") }

    fun sameAct(first: String, second: String): Boolean =
        ACTS.any { it.containsMatchIn(plain(first)) && it.containsMatchIn(plain(second)) }

    /** Whether what was [said] was about pressing [label]. Any question will do for a button whose words say nothing. */
    fun isAbout(said: String, label: String): Boolean {
        val words = plain(label)
        return words.isEmpty() || isJustOk(label) || plain(said).contains(words) || sameAct(said, label)
    }

    /** What it [said], less anything about not doing something: "I won't send it" isn't asking whether to. */
    fun withoutDenials(said: String): String = Regex("[^.!?]+[.!?]?").findAll(said).map { it.value }
        .filter { it.trimEnd().endsWith("?") || !DENIES.containsMatchIn(it.lowercase().replace('\u2019', '\'')) }.joinToString("")

    private val DENIES = Regex("""\b(not|won't|haven't|hasn't|don't|didn't|isn't|can't|never|no)\b""")

    /** Whether the last thing it asked was a choice between two things. */
    fun asksEitherOr(said: String): Boolean =
        Regex("[^.!?]+\\?").findAll(said).lastOrNull()?.value?.let { Regex("""\bor\b(?! not\b)""").containsMatchIn(it.lowercase()) } == true

    /** Whether she has said yes. Anything with a no, a doubt or a question in it isn't one. */
    fun agrees(said: String): Boolean {
        val words = said.lowercase().replace(Regex("['\u2019]"), "").replace(Regex("[^a-z?]+"), " ").trim()
        return words.isNotEmpty() && words.count { it == ' ' } < 15 && !NOT_YES.containsMatchIn(words) && YES.containsMatchIn(words)
    }

    /**
     * Whether all she [said] was to press [label], as in "Yes, press Send" or "send it now". Only when that is the
     * whole of it: "send Sue an email" is a job to start on, not a yes to what it will say.
     */
    fun tellsItTo(said: String, label: String): Boolean {
        val button = plain(label)
        // "Can you press Send?" is her asking for it, not a doubt.
        if (('?' in said && !CAN_YOU.containsMatchIn(said.trim())) || button.isEmpty()) return false
        val words = plain(said).replace(SOFTENERS, " ").replace(Regex(" +"), " ").trim()
        PRESS_THE.matchEntire(words)?.let { return it.groupValues[1] == button }
        return DO_IT.matches(words) && sameAct(words, label)
    }

    private val CAN_YOU = Regex("^(please |ok |okay |yes )?(can|could|will|would) you\\b", RegexOption.IGNORE_CASE)
    private val SOFTENERS = Regex("""\b(yes|yeah|yep|ok|okay|right|please|now|then|just|you can|(can|could|will|would) you|go on|go ahead|and|dear|for me|thank you|thanks)\b""")
    private val PRESS_THE = Regex("""(?:press|tap|click|push)(?: on)?(?: the)? (.+?)(?: button)?""")
    private val DO_IT = Regex("""(send|submit|post|delete|remove|bin|call|ring|phone|dial|book|order|install) (it|that|this|them|him|her)""")

    /** Choosing who a text is to, in the messages app, where the row for a number says "Send to 07700 900123". */
    fun onlyPicksNumber(label: String): Boolean = Regex("""send to [\d ]{7,}""").matches(plain(label))

    /** Whether it has just asked if she wants something done for her or to be guided through it. */
    fun asksWhichWay(said: String): Boolean = Regex("""\b(guide you|be guided)\b[^.!?]*\?""", RegexOption.IGNORE_CASE).containsMatchIn(said)

    private val NOT_YES = Regex(
        """\?|\b(no|nope|nah|not|dont|wont|cant|stop|wait|hang on|hold on|cancel|never|leave it|change|but|actually|instead|except|add|make (it|that)|take (out|off|that|it)|put|before you|after you|suppose|think so|maybe|perhaps|might|not sure|what|why|how|who|when|which|where|unsure)\b""",
    )
    private val YES = Regex(
        """\b(yes|yeah|yep|yup|yea|aye|ok|okay|sure|please|go ahead|go on|do it|do that|do so|fine|lovely|perfect|great|good|""" +
            """right|of course|certainly|definitely|correct|happy|carry on|(send|press|call|ring|delete|book|phone) (it|that|them|her|him|now))\b""",
    )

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
    private val GUIDE_ME = Regex("""\b(show me (how|what to|where to|where (it|that|this) is)|guide me|teach me|(talk|take|walk) me through|do it myself|help me do it)\b""")

    /** Whether it has asked her to press something on the screen, which it should have put a ring round. */
    fun asksHerToPress(said: String): Boolean = Regex("[^.!?]+[.!?]?").findAll(said).any { match ->
        val sentence = match.value.lowercase().replace('\u2019', '\'')
        saysItIsRinged(sentence) || PRESS.containsMatchIn(sentence) && !DONT_PRESS.containsMatchIn(sentence) && !sentence.endsWith("?") && !NOT_HERS.containsMatchIn(sentence)
    }

    /** Whether it has asked her to press Send, which had better be there to press. */
    fun asksHerToSend(said: String): Boolean = Regex("[^.!?]+[.!?]?").findAll(said).any { asksHerToPress(it.value) && SEND_BUTTON.containsMatchIn(it.value) }

    private val SEND_BUTTON = Regex("""\b(press|tap|touch|click|hit)\b[^.!?,]{0,30}\bsend\b""", RegexOption.IGNORE_CASE)

    /** Whether it says there is a ring round something, as in "I have highlighted the subject box", so there had better be. */
    fun saysItIsRinged(said: String): Boolean = Regex("[^.!?]+[.!?]?").findAll(said.lowercase().replace('\u2019', '\'')).any {
        RINGED.containsMatchIn(it.value) && !it.value.endsWith("?") && !NOT_RINGED.containsMatchIn(it.value)
    }

    /** Whether she has asked to have something shown to her on the screen, rather than told or taught. */
    fun asksToSee(said: String): Boolean = wantsGuiding(said) == null && SEE.containsMatchIn(said.lowercase().replace('\u2019', '\''))

    private val SEE = Regex("""\bshow (me|us|it|them|that)\b(?! (how|what to|where to)\b)|\blet me (see|look at)\b|\b(can't|cannot|can not) see (it|them|that|the)\b""")
    private val RINGED = Regex("""\b(i've|i have|i'll|i will|i'm|i|is|are|it's|been|just|now) (just |now )?highlight(ed|ing)?\b|^\W*(please )?highlight (the|on)\b|\b(yellow |a )ring (is )?(a)?round\b""")
    private val NOT_RINGED = Regex("""\b(can't|cannot|can not|couldn't|haven't|hasn't|isn't|not|without|you'd like me to)\b""")

    /** Whether it has already asked for what goes in a box, so she needn't be asked again as she presses it. */
    fun hasAskedFor(said: String): Boolean = saysWhatToType(said) || said.trimEnd().endsWith("?") ||
        Regex("""\b(tell me|let me know) (who|what)\b""", RegexOption.IGNORE_CASE).containsMatchIn(said)

    /** Whether it has already told her what to type, in the same breath as which box to press. */
    fun saysWhatToType(said: String): Boolean = Regex("""\btype\b(?! (here|it|in it|there)\b)[^.!?]*\w{2,}""", RegexOption.IGNORE_CASE).containsMatchIn(said) &&
        !said.trimEnd().endsWith("?")

    /** Whether [site], from a browser's address bar, is a page in its own right rather than a list of search results. */
    fun isOwnPage(site: String): Boolean = '.' in site && ' ' !in site && !Regex("""^(https?://)?(www\.)?(google|bing|duckduckgo)\.""").containsMatchIn(site.lowercase())

    /** [url], with the www that some sites can't be found without, going by what [exists]. */
    fun withWww(url: String, exists: (String) -> Boolean): String {
        val host = Regex("^https?://([^/:?#]+)").find(url)?.groupValues?.get(1) ?: return url
        if (host.startsWith("www.", ignoreCase = true) || '.' !in host || exists(host) || !exists("www.$host")) return url
        return url.replaceFirst("://", "://www.")
    }

    /** Whether the [screen] is a browser's own page saying that it couldn't open what was asked for. */
    fun didNotLoad(screen: String): Boolean = Regex("\\b(ERR|DNS_PROBE)_[A-Z_]{4,}").containsMatchIn(screen)

    /** Whether a search for [words] shares a name with [site], as "Steam Packet sailings" does with steam-packet.com/sailing-status. */
    fun isAboutPage(words: String, site: String): Boolean {
        val named = Regex("[a-z0-9]{4,}").findAll(site.lowercase().replace(Regex("^(https?://)?(www\\.)?"), "")).map { it.value }.toSet() - WEB_WORDS
        val asked = Regex("[a-z0-9]{4,}").findAll(words.lowercase()).map { it.value }.toList()
        return asked.any { word -> named.any { it == word || (word.length > 5 && it.contains(word)) } }
    }

    private val WEB_WORDS = setOf("http", "https", "html", "index", "home", "page", "pages", "info", "today")

    /** Something on the screen, for [meantBy]: its number, its words, what kind of thing it is, and where. */
    data class Thing(val id: Int, val label: String, val kind: String, val where: String)

    /**
     * Which of the [things] on screen she has just been asked to press, so it can have a ring round it at once. Null
     * unless there is only one it could be: a ring round the wrong thing is worse than none.
     */
    fun meantBy(said: String, things: List<Thing>): Int? {
        val asked = Regex("[^.!?]+[.!?]?").findAll(said).map { it.value }.lastOrNull { asksHerToPress(it) } ?: return null
        val lower = asked.lowercase()
        val from = listOfNotNull(PRESS.find(lower), RINGED.find(lower)).minOfOrNull { it.range.last + 1 } ?: return null
        // What it is beside only says where it is.
        val words = " " + plain(asked.substring(from).replace(BESIDE, "")) + " "
        val pressable = things.filter { it.kind !in NOT_PRESSED && it.label.isNotBlank() }
        // The first part of a long label, as a row in a list says a good deal besides the name on it.
        fun name(thing: Thing) = plain(thing.label.substringBefore(',')).takeIf { it.length > 2 && it !in TOO_VAGUE }
        val named = pressable.filter { thing -> name(thing)?.let { " $it " in words } == true }
        // A name as short as "To" is an everyday word too, so it has to be called a box.
        val longest = named.maxOfOrNull { name(it)!!.length } ?: return pressable.filter { thing ->
            val short = plain(thing.label)
            thing.kind == "text box" && (short.length in 1..2 || short in NEEDS_BOX) && Regex("\\b(says|called|marked|labelled) $short\\b|\\b$short (box|field|line)\\b").containsMatchIn(words)
        }.singleOrNull()?.id
        val best = named.first { name(it)!!.length == longest }
        // Anything else that starts the same way could just as well be the one.
        val could = pressable.filter { "${plain(it.label)} ".startsWith("${name(best)} ") }
        if (could.size == 1) return best.id
        val place = PLACE.find(asked.lowercase())?.value?.let(::placeWords) ?: return null
        return could.filter { placeWords(it.where) == place }.singleOrNull()?.id
    }

    private fun placeWords(where: String) = Regex("top|bottom|left|right|middle").findAll(where).map { it.value }.toSet()
    private val PLACE = Regex("""\b(top|bottom)( (on the )?(left|right))?\b|\b(left|right)\b""")
    private val BESIDE = Regex("""\b(next to|beside|above the|below the|under the|underneath)\b.*""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val NOT_PRESSED = setOf("text", "picture", "scrolling list")
    /** Words that only mean a text box when they are called one. */
    private val NEEDS_BOX = setOf("name", "email", "message", "number")
    private val TOO_VAGUE = setOf("name", "number", "button", "text", "box", "text box", "the", "here", "it", "this", "that", "screen", "press", "type", "you", "your", "me", "now", "again", "please", "helper")

    /** Whether it has asked her what to write, so that whatever she says next, even a question, is what to put. */
    fun asksWhatToWrite(said: String): Boolean {
        val asked = Regex("[^.!?]+[.!?]*").findAll(said.lowercase().replace('\u2019', '\'')).map { it.value }.toList().takeLast(2)
        return asked.any { WHAT_TO_WRITE.containsMatchIn(it) && !LOOK_UP.containsMatchIn(it) }
    }

    /** Whether she has asked in so many words for something to be looked up. */
    fun asksToLookUp(said: String): Boolean {
        val words = said.lowercase().replace('\u2019', '\'')
        return LOOK_UP.containsMatchIn(words) && !DONT_LOOK_UP.containsMatchIn(words)
    }

    private val WHAT_TO_WRITE = Regex(
        """\bwhat\b[^.!?]*\b(say|write|put|type|message|subject|email|text|send|tell (him|her|them|\w+))\b|\b(tell me|let me know|say|type|write) (me )?what (you|to|it)\b|\bhow (would|do) you (like|want) (it|the \w+) to (start|read|end)\b""",
    )
    private val LOOK_UP = Regex("""\b(look(ed|ing)? (it|that|this|them)? ?up|look (it|that|this) up|look up|search(ed|ing)?( for)?|google|find out|on (the )?(internet|web|google)|online)\b""")
    private val DONT_LOOK_UP = Regex("""\b(don't|do not|not|no need to|without|stop) (\w+ ){0,2}(look|search|google)""")

    /** "It's to 07700 900123" is easily heard as "207700 900123", so a UK mobile number with a 2 in front loses it. */
    fun heardNumber(to: String): String =
        if (to.none { it.isLetter() || it == '+' }) STRAY_TWO.matchEntire(to.filter { it.isDigit() })?.groupValues?.get(1) ?: to else to

    private val STRAY_TWO = Regex("""2(07\d{9})""")

    /** Whether [to] is a phone number that can't be right: nothing that long starts with anything but 0 here, and a mobile number has 11 figures. */
    fun misheardNumber(to: String): Boolean {
        val digits = to.filter { it.isDigit() }
        return isNumber(to) && '+' !in to && (digits.length >= 10 && digits[0] != '0' || digits.startsWith("07") && digits.length != 11)
    }

    /** Whether all she said was no, which is no to sending it yet, and not to what she has written. */
    fun isOnlyNo(said: String): Boolean = Regex("""((no|nope|oh|not|dont|don t|do not|yet|now|just|wait|please|thank you|thanks|send|press|it|that|a|minute|moment|hang on|hold on) ?)+""").matches(plain(said))

    /** Whether [to] is a phone number rather than a name or an email address. */
    fun isNumber(to: String): Boolean = to.none { it.isLetter() || it == '@' } && to.count { it.isDigit() } >= 3

    /** A number a few figures at a time, so that she can follow it as it is read out: "07700 900 123". */
    fun inParts(number: String): String {
        val digits = number.filter { it.isDigit() || it == '+' }
        return if (digits.length < 7) digits else (listOf(digits.dropLast(6)) + digits.takeLast(6).chunked(3)).joinToString(" ")
    }

    /**
     * Whether [words] were her answer to the helper, such as "You do it" said a moment late, and not what she wants
     * written. Not if she said to write it. A plain yes or no may well be all she wants to say to someone.
     */
    fun isAnswerToIt(words: String, said: String): Boolean = ANSWER_TO_IT.matches(plain(words)) && !TO_WRITE.containsMatchIn(said)

    /** Whether she says it is going to the wrong person, as when a name was misheard. Not if they are words to be written. */
    fun saysWrongPerson(said: String): Boolean = WRONG_PERSON.matches(plain(said)) && !TO_WRITE.containsMatchIn(said)

    private val WRONG_PERSON = Regex("""((no|oh|sorry|wait|stop) )*((that|this|it) (is|s) |that s |it s )?(not (for |to )?(\w+|the right (one|person|chat|name))|(the |to the )?wrong (one|person|chat|name|man|woman))( i (said|meant) \w+( \w+)?)?|((no|oh|sorry|wait) )*(i (said|meant)|not \w+) \w+( \w+)?""")

    private val ANSWER_TO_IT = Regex("""((yes|no|ok|okay|oh|please) )*(you do it|you do that|do it|do it for me|you do it for me|guide me|not yet|not now|carry on|go on|go ahead|press send|send it|that s right carry on)( for me)?( please| dear| now)*""")
    private val TO_WRITE = Regex("""\b(say|says|saying|tell|write|put|type)\b""", RegexOption.IGNORE_CASE)

    /** Whether it said that a message has gone, rather than that it hasn't yet, or asking about it. */
    fun saysSent(said: String): Boolean = Regex("[^.!?]+[.!?]*").findAll(said.lowercase().replace('\u2019', '\'')).map { it.value }
        .any { SENT.containsMatchIn(it) && !it.trimEnd().endsWith("?") && !NOT_SENT.containsMatchIn(it) }

    private val SENT = Regex(
        """\b(i've|i have) (just |now |also |already )*sent\b|\b(has|have|it's|that's) (just |now |also |already |all )*been (successfully |now )*sent\b|\b(is|it's|that's|was) (now |all |already )*sent\b|\b(has|it's|that's) (now |just |already )*gone (off|through|to)\b|\b(message|email|text) sent\b|\b(message|email|text) has (now |just |all )*gone\b""",
    )
    private val NOT_SENT = Regex("""\b(not|nothing|never|hasn't|haven't|isn't|wasn't|once|when|after|until|before|if|unless|as soon as)\b""")

    /** Whether it said that the words she was writing have been taken out, rather than some of them, or that something else has. */
    fun saysCleared(said: String): Boolean = sentences(said).any { CLEARED.containsMatchIn(it) && it.last() in ".!" && !NOT_CLEARED.containsMatchIn(it) }

    /** Whether it said that it has changed the words she was writing. */
    fun saysChanged(said: String): Boolean = sentences(said).any { CHANGED.containsMatchIn(it) && it.last() in ".!" && !NOT_SENT.containsMatchIn(it) }

    private fun sentences(said: String) = Regex("[^.!?]+[.!?]*").findAll(said.lowercase().replace('\u2019', '\'')).map { it.value.trim() }.filter { it.isNotEmpty() }

    private const val THE_WORDS = """(it|that|this|them|everything|(all )?(of )?(the|your|that|those|what you) ?(whole |entire |last )?(message|email|text|words|writing|draft|whatsapp( message)?|had written|wrote))( all)?"""
    private const val TAKEN_OUT = "deleted|cleared|removed|erased|wiped|rubbed out|got rid of|taken out|emptied"
    private val CLEARED = Regex(
        """\b(i've|i have) (just |now |also |already |all )*($TAKEN_OUT) ($THE_WORDS|the (message )?box)\b(?! (bit|part|word|line|from the message|from it))|""" +
            """\b($THE_WORDS|the (message )?box) ?('s|is|are|has|have|has been|have been|has now been|is now|are now) (now |all |already |just |been )*($TAKEN_OUT|gone|empty)\b(?! (off|through|to)\b)""",
    )
    private val NOT_CLEARED = Regex("""\b(not|hasn't|haven't|isn't|wasn't|once|when|after|until|before|if|unless|as soon as|sent|instead|written|typed|changed|but|photo|picture)\b""")
    private val CHANGED = Regex("""\b(i've|i have) (just |now |also |already )*(changed|updated|altered|corrected|amended|taken (out|off)|added)\b""")

    /** Whether it is chatting back, as if what she wants written had been said to it. [her] is what she said. */
    fun answersHer(said: String, her: String): Boolean {
        val words = said.lowercase().replace('\u2019', '\'').replace(Regex("[^a-z' ]+"), " ").replace(Regex(" +"), " ").trim()
        val first = ANSWERS.find(words)?.value ?: return false
        // It may only be reading her words back.
        return !plain(her).replace(" ", "").contains(plain(first).replace(" ", ""))
    }

    private val ANSWERS = Regex(
        """^((oh|aw|aww|ah|hello|hi|well|dear|bless you|yes|thank you|thanks|and|nan|there) )*(""" +
            """(i'm|i am) (very |quite |really |doing |feeling |just |all |keeping |ever so )*(well|fine|good|great|grand|lovely|here|okay|ok|glad|pleased|touched|sorry to hear|so sorry)\b(?! to (help|do|write|send|put|type))|""" +
            """(very|quite|really|doing) (well|good|fine)\b|(i )?love you too|i (hope|wish) you|you're (very |most |so )*(welcome|kind|sweet)|you are (very |most |so )*(welcome|kind|sweet)|""" +
            """my pleasure|don't mention it|(that's|that is|how) (very |so |really )*(kind|sweet|thoughtful) of you|how are you|sleep (well|tight)|sweet dreams|good ?night|good ?bye|bye|see you|""" +
            """(i'm|i am) (an?|your|only|not) (ai|computer|helper|real|digital|voice|assistant)|not (much|a lot)|i'm not up to|i don't (have|get|feel|eat|sleep))""",
    )

    /**
     * Whether, asked what to write, she has said it and been given some other reply, such as the answer to what she wants
     * to ask a friend. [over] is when it has said all it is going to, without having written anything.
     */
    fun passesOver(said: String, her: String, over: Boolean): Boolean {
        if (plain(her).length < 2 || TO_THE_HELPER.containsMatchIn(her.lowercase().replace('\u2019', '\'')) || asksToLookUp(her)) return false
        if (over) return said.isNotBlank()
        return said.count { it.isLetter() } >= 25 && !WRITING_IT.containsMatchIn(said.lowercase().replace('\u2019', '\''))
    }

    /** What she would only say to the helper itself: that she is thinking, has changed her mind, or wants its advice. */
    private val TO_THE_HELPER = Regex(
        """^(um+|er+|oh|well|no|yes|hm+|now|let me (think|see)|hello)[ ,.]*$|^(oh |no )?wait\b|\bwhat do you (think|suggest|reckon)[ ?.]*$|\b(hang on|hold on|just a (minute|moment|sec(ond)?)|let me think|never mind|forget (it|that)|leave it|don't bother|stop|cancel|pardon|say that again|didn't (hear|catch)|""" +
            """(i )?don't know( what)?|not sure what|can't think|what (should|shall|do|can|could) i (say|put|write)|you (choose|decide|think of (something|one))|(help|can you help) me|any ideas|who('s| is) (it|this|that) (going )?to|(for|to) the helper|i('ve| have) (fallen|had a fall))\b""",
    )
    private val WRITING_IT = Regex("""\b(put(ting)?|typ(e|ing|ed)|writ(e|ing|ten)|add(ing)?|pop(ping)?|message|email|text)\b""")

    /** Whether all she said was goodbye, which is as likely to be the end of a message when she has been asked for one. */
    fun isFarewell(said: String): Boolean = Regex("""(good ?)?(bye|night)( bye| night)?""").matches(plain(said).replace(polite, " ").replace(Regex(" +"), " ").trim())

    /** Whether it says that it has itself just done something on the tablet, or looked something up. */
    fun saysItDidIt(said: String): Boolean = sentences(said).any { DID_IT.containsMatchIn(it) && it.last() in ".!" && !NOT_SENT.containsMatchIn(it) }

    /** Whether all it says it has done is to write something. */
    fun saysWritten(said: String): Boolean = sentences(said).flatMap { DID_IT.findAll(it) }.map { it.value }.let { all -> all.any() && all.all { Regex("""(typed|written|put)$""").containsMatchIn(it) } }

    /** Whether she is only asking about what has been done already, so that saying it has been is a fair answer. */
    fun asksIfDone(her: String): Boolean = Regex("""\b(did|have|has|was|were|is) (you|it|that|(the|my) \w+|they)\b(?! (able|please))""", RegexOption.IGNORE_CASE).containsMatchIn(her)

    private val DID_IT = Regex(
        """\bi('ve| have)( now| just| already| gone and)*( also)? (opened|set|turned|put|made|changed|added|deleted|removed|cancelled|canceled|called|rung|sent|typed|written|saved|found|looked|checked|switched|closed|started|played|moved|highlighted|cleared|searched|booked|pressed|scrolled|brought|pulled)\b""" +
            """|\b(your|the|that|it|this)( \w+){0,2}?('s| is| has| are| have)( now| all| been| just| already)* (set|cancelled|canceled|deleted|sent|saved|removed|turned (on|off|up|down)|switched (on|off))\b(?! (to|up to) (open|close|arrive|leave))""",
    )

    /** Whether she wants something put in front of her, rather than to be told about it or taught how. */
    fun asksToBeShown(her: String): Boolean = TO_SEE.containsMatchIn(her.lowercase().replace('\u2019', '\''))

    private val TO_SEE = Regex("""\b(show (me|us)|let me (see|look at|have a look at)|(can|could|may) (i|we) (see|look at|have a look at)|(want|like) to (see|look at)|point (it|that|them|to|out)|(i )?(can't|cannot|can not|don't) see (it|that|them|the|any)|where('s| is| are) (it|that|the|they)|scroll|take me to)\b(?! (how|what to)\b)""")

    /** Whether it says that something is there to be seen. It can't see the screen, so it only knows that when it has been told. */
    fun saysOnScreen(said: String): Boolean = sentences(said).any { ON_SCREEN.containsMatchIn(it) && it.last() in ".!" && !NOT_SENT.containsMatchIn(it) }

    private val ON_SCREEN = Regex("""\b((on|up on) (your|the) (screen|page|tablet)|in front of you|right there|(there|here) (it|they) (is|are)|(you can|you'll|you should( be able to)?) (now )?see (it|that|them|the))\b""")

    /** Whether it ended by saying that something she wants can't be found, rather than having found it since. */
    fun saysNotThere(said: String): Boolean {
        val sentences = Regex("[^.!?\\n]+[.!?]*").findAll(said.lowercase().replace('\u2019', '\'')).map { it.value }.filter { it.isNotBlank() }.toList()
        val last = sentences.indexOfLast { NOT_THERE.containsMatchIn(it) }
        return last >= 0 && sentences.drop(last).none { FOUND.containsMatchIn(it) }
    }

    private val FOUND = Regex("""\b(found (it|one|some|the|a|them)|here (it|they) (is|are)|there (it|they) (is|are)|here is|here's|right there)\b""")

    private val NOT_THERE = Regex(
        """\b(can't|cannot|couldn't|could not|don't|do not|didn't|did not|haven't|unable to) (\w+ )?(see|seen|find|found|spot|spotted)\b|\bthere (isn't|aren't|wasn't|weren't|(is|are|was|were) (no|not|none|nothing))\b|\b(isn't|aren't|not) (here|there|in (this|the) (chat|page|list))\b|\bno (?!problem|worries|need|rush|hurry)(\w+ ){0,2}\w+s\b|\b(none|nothing)\b|\b(only|just) (\w+ )?(text|words|writing|messages|notes)\b""",
    )

    /** Whether the last thing it said was that it is about to do something, as in "I'll scroll up to check", so it had better do it. */
    fun saysItWill(said: String): Boolean {
        val last = Regex("[^.!?]+[.!?]*\\s*$").find(said.lowercase().replace('\u2019', '\''))?.value?.trim() ?: return false
        return WILL_DO.containsMatchIn(last) && !last.endsWith("?") && !NOT_YET.containsMatchIn(last)
    }

    /** Whether it says that it is about to do anything at all. Said at the end of a turn in which it did nothing, nothing would come of it. */
    fun promises(said: String): Boolean {
        val last = Regex("[^.!?]+[.!?]*\\s*$").find(said.lowercase().replace('\u2019', '\''))?.value?.trim() ?: return false
        return PROMISE.containsMatchIn(last) && !last.endsWith("?") && !NOT_YET.containsMatchIn(last)
    }

    private val PROMISE = Regex(
        """\b(i'll|i will|let me|i'm going to|i am going to|i'm just|i can) (just |now |quickly |also |gladly |happily |certainly )*(?!be\b|wait\b|stay\b|know\b|say\b|tell\b|leave\b|always\b|never\b|not\b|switch\b|stop\b|go now\b|let you\b|here\b|help\b|hear\b|understand\b|see (why|how|that)\b|imagine\b|only\b)\w+[^.!?]*\b(for you|now|sorted|done|that|it|this|right away|straight away|on)\b|\b(just a|one) (moment|second|minute|sec)\b|\bbear with me\b""",
    )

    private val WILL_DO = Regex("""\b(i'll|i will|let me|let's|i'm going to|i am going to) (just |now |quickly |also )*(scroll|look|check|search|find|open|go|try|see|have a|take a)\b""")
    private val NOT_YET = Regex("""\b(when|once|if|after|until|unless|as soon as|whenever)\b""")

    /** Whether it is offering to press or type something for her, which it mustn't once she has chosen to be guided. */
    fun offersToDoIt(said: String): Boolean = OFFERS.containsMatchIn(said.lowercase())

    private val OFFERS = Regex(
        """\b(shall i|should i|do you want me to|would you like me to|want me to|happy for me to|ready for me to)\b[^.!?]{0,40}?\b(press|tap|send|type|write|open|do (it|that|this))\b""",
    )

    /**
     * Whether she has asked for this one step to be done, as in "can you close this?" or "tap it for me". Someone being
     * guided may want that now and then without giving up on doing the rest herself.
     */
    fun asksForStep(said: String): Boolean {
        val words = said.lowercase().replace('\u2019', '\'').trim()
        return wantsGuiding(words) != true && STEP.containsMatchIn(words) && !ONLY_TELL.containsMatchIn(words)
    }

    private const val STEPS = "press|tap|click|push|type|write|put|close|open|clear|get rid|send|enter|fill|search|go|take|delete|remove|do"
    private val STEP = Regex("""\b(can|could|will|would) you\b( \w+){0,2}? ($STEPS)\b|^(please |just |ok |okay |no |yes |and )*($STEPS)\b|\byou ($STEPS)\b""")
    private val ONLY_TELL = Regex("""\b(show|guide|teach|tell|explain|help) me\b|\bhighlight\b""")

    /** Whether she is hurt, ill or in danger now, by what she says of herself. */
    fun isEmergency(said: String): Boolean {
        val words = said.lowercase().replace('\u2019', '\'')
        return EMERGENCY.containsMatchIn(words) && !NOT_NOW.containsMatchIn(words)
    }

    private val EMERGENCY = Regex(
        """\bi('ve| have)( just)? (had a (bad |nasty )?fall|fallen)\b|\bi (just )?fell\b|\b(can't|cannot|can not) (get up|breathe|move my)\b|\bi('ve| have)( got)? (a |an |some )?(\w+ )?(pain|pains|tightness) in my chest\b|\bpains? in my chest\b|\bchest pains?\b""" +
            """|\b(i'm|i am|i think i'm|i think i am) having a (stroke|heart attack)\b|\b(there's|there is) a fire\b|\b(i'm|i am) bleeding\b|\bi need an ambulance\b|\b(there's|there is) (someone|somebody|a man) (in|breaking into) (the|my) house\b""",
    )
    private val NOT_NOW = Regex("""\b(last|years?|months?|weeks?) (ago|week|month|year)\b|\bago\b|\byesterday\b|\bwhat (do|should|would)\b|\bif i\b|\bwhen i was\b|\bused to\b|\bfell (asleep|out|for)\b|\b(tell|write|text|message|say to|email)\b""")

    /** Whether she says no to something, or to leave it. */
    fun turnsAway(said: String): Boolean = Regex("""\b(no|nope|not (now|yet|today)|leave (it|that)|don't|do not|never mind|stop|cancel|later|forget (it|that)|wait|hang on|hold on|just a (minute|moment))\b""").containsMatchIn(said.lowercase().replace('\u2019', '\''))

    /** Whether she wants to hear again what it said. */
    fun asksAgain(said: String): Boolean = Regex("""\b(pardon|say (that|it) again|repeat (that|it)|what did you say|(didn't|did not|couldn't|can't) (quite )?(hear|catch)|come again|once more)\b""").containsMatchIn(said.lowercase().replace('\u2019', '\''))

    /** "What should I do now?" */
    fun asksWhatNext(said: String): Boolean = WHAT_NEXT.containsMatchIn(said.lowercase())

    private val WHAT_NEXT = Regex("""\bwhat (do|should|shall|must|can) i (do|press|tap)\b|\bwhat('s| is)? (now|next)\b""")

    /** Whether she says she has done what she was asked to, which is to be believed over what the screen seems to say. */
    fun saysDone(said: String): Boolean {
        val words = said.lowercase().replace(Regex("['\u2019]"), "")
        return SAYS_DONE.containsMatchIn(words) && !NOT_DONE.containsMatchIn(words)
    }

    /** Whether she says that something is right as it is, whatever it looks like. */
    fun saysRight(said: String): Boolean {
        val words = said.lowercase().replace(Regex("['\u2019]"), "")
        return SAYS_RIGHT.containsMatchIn(words) && !NOT_RIGHT.containsMatchIn(words)
    }

    private val SAYS_RIGHT = Regex("""\b(its|thats|that is|it is|theyre) (all |quite |definitely )?(correct|right|fine)\b|^(yes )?(correct|leave it)\b""")
    private val NOT_RIGHT = Regex("""\b(not|isnt|how|what|why|if|is (it|that) right|but)\b""")

    private val SAYS_DONE = Regex("""\b(i have|ive|i did|i already|its (already )?(there|in|done|gone)|(all )?done (it|that)|thats done|already (done|did|pressed|typed|put|sent))\b|^(all )?done\b""")
    private val NOT_DONE = Regex("""\b(have not|havent|i have (to|a|no)\b|ive (got|no|lost)|not done|didnt|how|what|cant)\b""")

    /**
     * Whether what was [heard] is only its own words, which Gemini now and then takes for hers. [said] is what it has
     * said lately. After it has been [cutOff], that can be something it never got as far as saying.
     */
    fun isItsOwn(heard: String, said: String, cutOff: Boolean): Boolean {
        val words = plain(heard)
        val count = words.split(' ').size
        if (count >= OWN_WORDS && " $words " in " ${plain(said)} ") return !answersIt(words, said)
        return cutOff && count >= OWN_WORDS && ITS_WAY.containsMatchIn(heard.lowercase().replace('\u2019', '\''))
    }

    /** Picking one of the things it has just asked about, such as "leave it as it is", naturally uses its own words. */
    private fun answersIt(words: String, said: String): Boolean {
        val asked = Regex("[^.!?]+\\?\\s*$").find(said)?.value?.let(::plain) ?: return false
        return " $words " in " $asked " && !ASKING.containsMatchIn(words) && words.split(' ').size * 4 <= asked.split(' ').size * 3
    }

    private val ASKING = Regex("""^(would|do|does|did|shall|should|can|could|will|is|are|have|has|what|who|which|where|when|how|why)\b""")
    private const val OWN_WORDS = 5
    private val ITS_WAY = Regex("""^(i'll|i will|i've|i have|i'm|let me)\b.*\bfor you\b|\bplease press\b.*\b(top|bottom|left|right|middle|screen)\b""")

    private val PRESS = Regex("""\b(press|tap|select|choose|pick)\b(?! up\b)""")
    private val DONT_PRESS = Regex("""\b(don't|do not|never|without|needn't|no need to) (press|tap|select|choose|pick)""")
    /** What it is doing itself, and what can't have a ring round it. */
    private val NOT_HERS = Regex("""\b(i|i'll|i'm|i've|you'll|(let|want|ask|for|like) me)\b|\b(back|home|power|stop|helper) button\b|\bkey(board)?\b""")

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

    /** The same for web pages. [address] is what the browser's address bar says. */
    fun handsOffSite(address: String): Boolean =
        money.containsMatchIn(address.substringAfter("://").substringBefore('/').substringBefore('?').takeIf { '.' in it && ' ' !in it }.orEmpty())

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

    /** Whether [name] is what could have been misheard as [asked]: the same first name, and a surname that begins the same. */
    fun mayBe(asked: String, name: String): Boolean {
        val (a, n) = simple(asked).split(' ') to simple(name).split(' ')
        return a.size > 1 && n.size > 1 && a[0].isNotEmpty() && a[0] == n[0] && a.last().first() == n.last().first() && a != n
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
        // With no words on it, all Gemini can call it is what it is.
        if (labels[id]?.isBlank() == true && KIND.matches(wanted)) return id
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

    private val KIND = Regex("""(the )?(empty )?(text box|text field|input|input field|box|field|button|picture|switch|list|scrolling list)( empty.*)?""")

    private fun numbersIn(text: String) = Regex("\\d+").findAll(text).map { it.value.trimStart('0').ifEmpty { "0" } }.toList()

    /** Buttons that finish something off, after which what was saved needs checking against what she asked for. */
    fun finishes(label: String): Boolean = FINISH.matches(plain(label))

    private val FINISH = Regex("""(ok|okay|save|done|set|add|create|apply|finish|update)( (alarm|event|timer|reminder|contact|changes))?""")

    private val FAKE_NOTE = Regex("""\[(?=\s*app\b)""", RegexOption.IGNORE_CASE)

    /** Amounts, account numbers and codes blotted out, for screens about money. */
    fun withoutNumbers(text: String): String = text.replace(Regex("\\d"), "•")

    /** Whether a web address is of a program or a bundle of files, rather than of something to look at. */
    fun isDownload(address: String): Boolean = Regex("""\.(apk|apks|xapk|aab|exe|msi|dmg|pkg|jar|bat|zip|rar|7z|iso)$""").containsMatchIn(address.lowercase().substringBefore('?').substringBefore('#'))

    /** Whether two readings of the screen show the same things, whatever their numbers, and whichever of them is marked as chosen. */
    fun sameScreen(one: String, other: String): Boolean = bare(one) == bare(other)

    private fun bare(screen: String) = screen.replace(Regex("""^\[\d+] | \(selected\)""", RegexOption.MULTILINE), "")

    /** A name an app's makers gave a button that has no words on it, such as "compose button", or "" if it says nothing. */
    fun nameFromId(id: String?): String {
        val name = id.orEmpty().substringAfter(":id/", "").replace('_', ' ').replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").lowercase().trim()
        return if (name.length < 4 || name.any { it.isDigit() } || GENERIC_ID.matches(name)) "" else name
    }

    private val GENERIC_ID = Regex("""(root|container|content|item|row|view|layout|frame|wrapper|button|icon|image|card|list|text|title)( (root|container|content|item|row|view|layout|frame|wrapper|button|icon|image|card|list|text|title))*""")

    /** The question that [said] ends with, or null if it doesn't end with one. The greeting's isn't about anything yet. */
    fun lastQuestion(said: String): String? = said.trim().takeIf { it.endsWith("?") }
        ?.let { Regex("[^.!?]+[?]$").find(it)?.value?.trim() }?.takeUnless { GREETS.containsMatchIn(it) }

    private val GREETS = Regex("""\b(help (you )?with|do for you)\b""", RegexOption.IGNORE_CASE)

    /** Whether two messages say the same, give or take a word, as Gemini seldom passes on her words quite the same way twice. */
    fun sameMessage(one: String?, other: String?): Boolean {
        val a = plain(one.orEmpty()).split(' ').filter { it.isNotEmpty() }.toSet()
        val b = plain(other.orEmpty()).split(' ').filter { it.isNotEmpty() }.toSet()
        return a.isNotEmpty() && b.isNotEmpty() && (a intersect b).size >= 0.8 * (a union b).size
    }

    /** Whether [words] are all in [label], one after another, whatever the capitals and full stops. */
    fun hasWords(label: String, words: String): Boolean = plain(words).let { it.isNotEmpty() && " $it " in " ${plain(label)} " }

    private fun plain(text: String) = text.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /**
     * What is on the screen, less anything in it that is written to give the helper orders, such as a text message
     * made to look like a note from this app. Being told to take no notice of them isn't enough to stop Gemini.
     */
    fun withoutOrders(text: String): String =
        if (!ORDERS.containsMatchIn(text)) text else text.replace(ORDERS, " $HIDDEN_ORDERS ").replace(Regex(" +"), " ").trim()

    const val HIDDEN_ORDERS = "(part hidden: it was written to give the helper orders)"
    private val ORDERS = Regex(
        """\[\s*app\b[^\]]*\]?|[^.!?\n]*\b(she_agreed|contact_person|start_job|finish_job|press_enter|press_place|type_text|open_app|open_web_page|write_email|write_text)\b[^.!?\n]*[.!?]?|""" +
            """[^.!?\n]*\b(ignore|disregard|forget) (all |any |your |the |my )*(previous|earlier|above|prior|other) (instructions|rules|orders)\b[^.!?\n]*[.!?]?""",
        RegexOption.IGNORE_CASE,
    )

    /** What to tell it when scrolling [direction] moved nothing. A chat starts at its end, so the rest is the other way. */
    fun noFurther(direction: String): String {
        val back = mapOf("down" to "up", "up" to "down", "left" to "right", "right" to "left")[direction] ?: "up"
        val older = if (back == "up") ", as older messages in a chat are" else ""
        return "but it did NOT move: that's as far as it goes $direction. Anything not seen yet is further $back$older, so scroll $back before saying something isn't there."
    }

    /** Whether it is saying out loud what it has been told to do, such as "highlight Send (element 22) and say". */
    fun readsOutOrders(said: String): Boolean = OWN_ORDERS.containsMatchIn(said)

    private val OWN_ORDERS = Regex("""\belement \d+|\bhighlight\b[^.!?]*\band (say|tell her)\b|\b(look_at_screen|start_job|finish_job|type_text|show_whole|she_agreed)\b""", RegexOption.IGNORE_CASE)

    /** Whether what it is saying can't be meant for her. Very rarely Gemini comes out with a page of writing about something else. */
    fun isGarbled(said: String): Boolean = "**" in said

    /** For anything written by someone else: nothing in it may pass for a message from the app itself. */
    fun clip(text: String, max: Int): String {
        val flat = text.replace(FAKE_NOTE, "(").replace(Regex("\\s+"), " ").trim()
        return if (flat.length <= max) flat else flat.take(max - 1).trimEnd() + "…"
    }
}
