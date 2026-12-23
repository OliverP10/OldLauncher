package com.oldlauncher.app.helper

/** Something on the screen, as [Errand] needs to know it. [box] is set for a text box. */
data class Seen(val id: Int, val label: String, val kind: String, val where: String, val box: Box? = null)

/** What is in front. [home] is whether it is her home screen. */
data class Scene(val packageName: String, val home: Boolean, val things: List<Seen>)

/** The parts of a message she has to give the words for. */
enum class Part(val called: String) { TO("who it is to"), SUBJECT("the subject"), MESSAGE("the message") }

/** The next thing to be done, by the app or, when she is being guided, by her. */
sealed interface Step {
    /** The app it is written in has to be opened. */
    data object Open : Step

    /** Her chat with whoever it is to can be opened directly. */
    data object OpenChat : Step

    /** Something to press on the way there. */
    data class Press(val id: Int, val label: String, val where: String) : Step

    /** [words] go in this box. Null when she hasn't said what they are yet. [now] is what is in it, if it is to be changed. */
    data class Fill(val part: Part, val id: Int, val box: String, val where: String, val words: String?, val now: String = "") : Step

    /** Somewhere to look for the person, before there is a chat to write in. */
    data class Search(val id: Int, val box: String, val where: String, val words: String) : Step

    /** She has to be asked for this before there is anywhere to put it. */
    data class Ask(val part: Part) : Step

    data class Send(val id: Int, val label: String, val where: String, val written: Map<Part, String>) : Step
    data object Sent : Step

    /** The rest of what is being written is off the screen, most often because the keyboard has pushed it there. */
    data object Reveal : Step

    /** It is still addressed to [to], who she no longer wants it to go to, with this [written] in the rest of it. */
    data class Readdress(val to: String, val written: Map<Part, String>) : Step

    /** The way out of whatever is in front. */
    data object GoBack : Step

    /** Nothing here is familiar, so it is over to Gemini. */
    data object Lost : Step
}

/**
 * An email, a WhatsApp or a text being written. The app works through these itself, so that nothing depends on Gemini
 * remembering where it had got to: [next] goes only by what is really on the screen. Gemini does the talking and gives
 * her words. Kept apart from Android so it can be tested.
 */
data class Errand(
    val kind: Kind,
    val guiding: Boolean,
    /** Who she said it is to. */
    val who: String? = null,
    /** Their address or number, once it is known. */
    val address: String? = null,
    val subject: String? = null,
    val message: String? = null,
    /** Send has been pressed. */
    val sending: Boolean = false,
    /** The app that Send was last seen in. */
    val sendIn: String? = null,
    /** She has said it was to the wrong person, so whose chat is open no longer says who it is to. */
    val wrongPerson: Boolean = false,
    /** Its chat has been opened, or the email it is being written in has been seen. */
    val opened: Boolean = false,
    /** Parts she wants left as they are, or says are done whatever the screen shows. */
    val settled: Set<Part> = emptySet(),
    /** Who the email was last seen to be going to, as that can be pushed off the screen while its empty box is still there. */
    val going: String? = null,
    /** Who the email was addressed to before she said it was for someone else. */
    val wrongly: String? = null,
    /** What the app has put in each part. It is only put in again if she wants it changed, so that what she alters by hand is left. */
    val wrote: Map<Part, String> = emptyMap(),
    /** Parts she wants to be different from what was already said or written. */
    val changed: Set<Part> = emptySet(),
    /** She has said how she wants it done, and it has been begun. */
    val started: Boolean = false,
) {
    enum class Kind(val called: String) { EMAIL("email"), CHAT("WhatsApp message"), TEXT("text message") }

    fun words(part: Part): String? = when (part) {
        Part.TO -> address ?: who
        Part.SUBJECT -> subject
        Part.MESSAGE -> message
    }?.takeIf { it.isNotBlank() }

    /** With [words] for [part], in place of any there were. [written] is what its box already has in it. */
    fun saying(part: Part, words: String, written: String = ""): Errand {
        val old = words(part)
        if (words == old) return this
        val job = if (part == Part.SUBJECT) copy(subject = words) else copy(message = words)
        return if (old == null && written.isBlank()) job else job.copy(changed = changed + part, settled = settled - part)
    }

    /** With nothing for [part] any more, and what is there to be taken out. */
    fun without(part: Part): Errand = (if (part == Part.SUBJECT) copy(subject = null) else copy(message = null))
        .copy(changed = changed + part, settled = settled - part, wrote = wrote - part, sending = false)

    /** With what is in the box for [part] as it should be, whether the app put it there or she did. */
    fun done(part: Part, words: String? = null) = copy(changed = changed - part, wrote = if (words == null) wrote else wrote + (part to words))

    /** Whether she has altered [part] by hand since the app wrote it, going by what is there [now]. */
    fun alteredByHand(part: Part, now: String) = now.isNotBlank() && wrote[part]?.let { !HelperChecks.isSame(now, it) } == true

    /** With who it is [to] changed to, or filled in by, what she has said. */
    fun sendingTo(to: String): Errand {
        val given = if (kind == Kind.EMAIL) addressIn(to) else to.takeIf { it.none(Char::isLetter) }
        if (to == who || given != null && given == address) return this
        // An address she gives for someone already named is still theirs.
        return copy(going = null, wrongly = going ?: wrongly, who = if (given != null) who ?: to else to, address = given, opened = false, sending = false, wrongPerson = false, settled = settled - Part.TO)
    }

    val missing: List<Part> get() = parts.filter { words(it) == null && it !in settled }

    private val parts get() = if (kind == Kind.EMAIL) Part.entries else listOf(Part.TO, Part.MESSAGE)

    /** With what [scene] shows that may be needed once it is out of sight. */
    fun seeing(scene: Scene): Errand {
        if (kind != Kind.EMAIL) return this
        return goingTo(scene)?.let { copy(going = it) } ?: this
    }

    private fun toBox(scene: Scene) = scene.things.find { it.box != null && HelperChecks.isForAddress(it.name) }

    /** Who it is to, by what is in the box or beside it. Once chosen, they leave the box and are shown by name. */
    private fun goingTo(scene: Scene): String? =
        toBox(scene)?.typed?.ifBlank { null } ?: HelperChecks.recipients(scene.things.map { it.label })

    /** What to press below the To box for the whole address that is in it, and never for anybody else's. */
    private fun choiceFor(toBox: Seen, scene: Scene): Seen? {
        val address = addressIn(toBox.typed) ?: return null
        return scene.things.find { it.kind == "button" && it.label.lowercase().split(' ', ',', '<', '>', '(', ')').filter(String::isNotEmpty).let { words ->
            // The box itself has a button round it, with only the address on it.
            address in words && words.any { word -> word != address } && words.none { word -> '@' in word && word != address }
        } }
    }

    /** The box for the subject or the message, if it is on the screen. */
    fun boxFor(part: Part, scene: Scene): Seen? = when {
        part == Part.SUBJECT -> scene.things.find { it.box != null && SUBJECT.containsMatchIn(it.name) }
        kind == Kind.EMAIL -> messageBoxInEmail(scene)
        else -> messageBoxInChat(scene)
    }

    // Its name goes once something is in it, so it is known by being the last that isn't anything else.
    private fun messageBoxInEmail(scene: Scene) = scene.things.lastOrNull {
        it.box != null && !SUBJECT.containsMatchIn(it.name) && !NOT_THE_MESSAGE.containsMatchIn(it.name) && !HelperChecks.isForAddress(it.name)
    }

    private fun messageBoxInChat(scene: Scene) =
        scene.things.lastOrNull { it.box != null && CHAT_BOX.containsMatchIn(it.name) && !NOT_THE_MESSAGE.containsMatchIn(it.name) }

    fun next(scene: Scene): Step = when {
        // An alarm or a call has come up over it, so Send being out of sight doesn't mean that it was pressed.
        // Gmail goes back to the home screen when it wasn't opened from its inbox.
        sending && kind == Kind.EMAIL && scene.home -> Step.Sent
        sending && sendIn != null && scene.packageName != sendIn -> Step.Lost
        kind == Kind.EMAIL -> nextInEmail(scene)
        kind == Kind.CHAT -> nextInChat(scene)
        else -> nextInText(scene)
    }

    /** Whether [step] would take her away from the screen she is on, as what she needs isn't there. A text always has to be opened. */
    fun leavesFor(step: Step) = step == Step.Open || step == Step.GoBack || step == Step.OpenChat && (kind != Kind.TEXT || guiding && opened)

    private fun nextInEmail(scene: Scene): Step {
        val boxes = scene.things.filter { it.box != null }
        val subjectBox = boxes.find { SUBJECT.containsMatchIn(it.name) }
        val toBox = toBox(scene)
        // Gmail keeps everything else in the email out of sight until the address typed has been chosen from below it.
        toBox?.let { choiceFor(it, scene) }?.let { return it.press() }
        if (subjectBox == null) {
            // Gmail opens with the keyboard up and people to choose from, which leaves only To in sight.
            if (toBox != null) return if (goingTo(scene) == null && going == null && Part.TO !in settled) toBox.fill(Part.TO) else Step.Reveal
            if (sending) return Step.Sent
            // Not on the home screen, where she may have gone part way through.
            if (opened && !scene.home) return Step.Reveal
            // Even when it is done for her, she sees Gmail open and Compose pressed before she is asked anything. An email
            // that is handed to Gmail ready written comes up in a window that the app can't read on her tablet.
            if (scene.packageName != GMAIL) return Step.Open
            scene.button(COMPOSE)?.let { return it.press() }
            return Step.GoBack
        }
        val shown = goingTo(scene)
        // Another put in beside them would have it go to both.
        if (wrongly != null && (shown == wrongly || shown == null && toBox == null || shown == null && !guiding && scene.packageName == GMAIL)) {
            return Step.Readdress(wrongly, mapOf(Part.SUBJECT to subjectBox.typed, Part.MESSAGE to (messageBoxInEmail(scene)?.typed ?: message.orEmpty())))
        }
        val going = shown ?: going
        if (toBox != null && going == null && Part.TO !in settled) return toBox.fill(Part.TO)
        if (needs(Part.SUBJECT, subjectBox)) return subjectBox.fill(Part.SUBJECT)
        val messageBox = messageBoxInEmail(scene) ?: return Step.Reveal
        if (needs(Part.MESSAGE, messageBox)) return messageBox.fill(Part.MESSAGE)
        val send = scene.button(SEND) ?: return Step.Reveal
        return Step.Send(send.id, send.label, send.where, buildMap {
            put(Part.TO, going ?: words(Part.TO).orEmpty())
            put(Part.SUBJECT, subjectBox.typed)
            put(Part.MESSAGE, messageBox.typed)
        })
    }

    /** The chat with them in WhatsApp's list, if there is only one it could be. */
    fun onlyChat(scene: Scene): Seen? = who?.let(::plain)?.ifEmpty { null }?.let { name ->
        scene.things.filter { scene.packageName == WHATSAPP && it.kind == "button" && "top" !in it.where && isThem(it.label, name) }.singleOrNull()
    }

    private fun nextInChat(scene: Scene): Step {
        val name = who?.let(::plain).orEmpty()
        val messageBox = messageBoxInChat(scene)
        // On a tablet the chat is beside the list of them, so whose it is goes by the name along the top.
        val withThem = messageBox != null && (name.isEmpty() || (opened && !guiding) || scene.things.any { it.id != messageBox.id && it.box == null && "top" in it.where && isThem(it.label, name) })
        if (withThem) {
            if (sending && messageBox!!.typed.isBlank()) return Step.Sent
            if (name.isEmpty() && !guiding) return Step.Ask(Part.TO)
            if (needs(Part.MESSAGE, messageBox!!)) return messageBox.fill(Part.MESSAGE)
            val send = scene.button(SEND) ?: return Step.Reveal
            return Step.Send(send.id, send.label, send.where, mapOf(Part.TO to who.orEmpty(), Part.MESSAGE to messageBox.typed))
        }
        if (name.isEmpty()) return Step.Ask(Part.TO)
        if (!guiding) return Step.OpenChat
        if (scene.packageName != WHATSAPP) return Step.Open
        scene.things.find { it.kind == "button" && isThem(it.label, name) }?.let { return it.press() }
        scene.things.find { it.box != null && LOOK_FOR.containsMatchIn(it.name) }?.let {
            return if (it.typed.isBlank()) Step.Search(it.id, it.name, it.where, who.orEmpty()) else Step.Lost
        }
        // The list of contacts, or the list of chats.
        return (if (scene.things.any { SELECT.containsMatchIn(it.label) }) scene.button(LOOK_BUTTON) else null ?: scene.button(NEW_CHAT))?.press() ?: Step.GoBack
    }

    /**
     * The messages app hides its message box, so for her it is opened with everything written. When she writes it, there
     * is only where the box is to go by, and Send, which comes once there is something in it.
     */
    private fun nextInText(scene: Scene): Step {
        if (guiding) {
            if (words(Part.TO) == null) return Step.Ask(Part.TO)
            if (!opened) return Step.OpenChat
            scene.things.find { it.kind == "button" && HelperRules.onlyPicksNumber(it.label) }?.let { return it.press() }
            if (sending) return Step.Sent
            scene.button(SEND)?.let { return Step.Send(it.id, it.label, it.where, mapOf(Part.TO to who.orEmpty())) }
            return hiddenBox(scene)?.let { Step.Fill(Part.MESSAGE, it.id, "", it.where, message) } ?: Step.OpenChat
        }
        missing.firstOrNull()?.let { return Step.Ask(it) }
        if (!opened) return Step.OpenChat
        // Choosing between numbers comes first, if there is more than one.
        scene.things.find { it.kind == "button" && HelperRules.onlyPicksNumber(it.label) }?.let { return it.press() }
        val send = scene.button(SEND) ?: return if (sending) Step.Sent else Step.Lost
        if (sending) return Step.Sent
        return Step.Send(send.id, send.label, send.where, mapOf(Part.TO to who.orEmpty(), Part.MESSAGE to message.orEmpty()))
    }

    private fun hiddenBox(scene: Scene) = scene.things.find { it.kind == "text box" && it.box == null }

    /** Whether the box in the messages app is there and, as Send isn't, has nothing in it. */
    fun isTextEmpty(scene: Scene) = hiddenBox(scene) != null && scene.button(SEND) == null

    /** Whether she has something typed in the messages app, which shows only by Send being there. */
    fun isTextTyped(scene: Scene) = kind == Kind.TEXT && scene.button(SEND) != null

    /** Whether there is something to be done about a box: nothing in it, or not what she wants when the app is writing it. */
    private fun needs(part: Part, box: Seen): Boolean {
        if (box.typed.isBlank()) return part !in settled
        // With nothing wanted in its place, it is only to be emptied.
        val want = words(part) ?: return part in changed
        if (guiding) return part in changed && !HelperChecks.isSame(box.typed, want)
        if (wrote[part] == want) return false
        // Her new words may be some of the old ones, so finding them in there isn't enough.
        return if (part in changed) box.typed.trim() != want.trim() else !HelperChecks.holds(want, box.typed)
    }

    /** With what she has [typed] in the box for [part]: whether it is what she had said, or null if she hadn't. */
    fun matches(part: Part, typed: String): Boolean? {
        val want = words(part) ?: return null
        // One wrong letter in an address and it won't arrive. Otherwise it is hers to word as she likes, give or take.
        return if (part == Part.TO && '@' in want) typed.trim(' ', ',').equals(want.trim(), ignoreCase = true) || '@' !in typed
        else HelperChecks.alike(typed, want) && !HelperChecks.isStartOf(typed, want)
    }

    /** Which part goes in the box called [name]. */
    fun partFor(name: String): Part? = when {
        HelperChecks.isForAddress(name) -> Part.TO
        SUBJECT.containsMatchIn(name) -> Part.SUBJECT
        LOOK_FOR.containsMatchIn(name) || NOT_THE_MESSAGE.containsMatchIn(name) -> null
        else -> Part.MESSAGE
    }

    private val Seen.name get() = box?.name.orEmpty()
    private val Seen.typed get() = box?.typed.orEmpty()
    private fun Seen.press() = Step.Press(id, label, where)
    private fun Seen.fill(part: Part) = Step.Fill(part, id, name, where, words(part), typed)
    private fun Scene.button(called: Regex) = things.find { it.kind == "button" && called.matches(it.label.trim()) }

    companion object {
        const val GMAIL = "com.google.android.gm"
        const val WHATSAPP = "com.whatsapp"
        private val SUBJECT = Regex("""\bsubject\b""", RegexOption.IGNORE_CASE)
        private val COMPOSE = Regex("compose|write", RegexOption.IGNORE_CASE)
        private val SEND = Regex("send( (message|now|sms|mms|email|encrypted message))?", RegexOption.IGNORE_CASE)
        private val NEW_CHAT = Regex("new chat|send message", RegexOption.IGNORE_CASE)
        private val LOOK_BUTTON = Regex("search", RegexOption.IGNORE_CASE)
        private val SELECT = Regex("^select contact", RegexOption.IGNORE_CASE)
        private val LOOK_FOR = Regex("""\bsearch\b|^name, number|\bask\b""", RegexOption.IGNORE_CASE)
        private val CHAT_BOX = Regex("""\bmessage\b""", RegexOption.IGNORE_CASE)
        private val NOT_THE_MESSAGE = Regex("""^(cc|bcc|from)\b|\bsearch\b|^name, number""", RegexOption.IGNORE_CASE)

        private fun plain(text: String) = text.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

        /** Whether [label] starts with their name, as a chat in the list does. */
        private fun isThem(label: String, name: String) = "${plain(label)} ".startsWith("$name ")

        /** What WhatsApp calls the clock beside a message that hasn't gone yet. */
        const val WAITING = "Pending"
        private val MARK = Regex("\\b($WAITING|Sent|Delivered|Read)\\b")

        /** What shows beside the newest message she has sent, if it can be read: the clock, or one of the ticks. */
        fun newestMark(scene: Scene): String? = scene.things.filter { it.kind == "picture" || it.kind == "text" }.mapNotNull { MARK.matchEntire(it.label.trim())?.value }.lastOrNull()

        /** Whether an email that is being written is open. */
        fun isNewEmail(scene: Scene): Boolean = scene.things.mapNotNull { it.box?.name }.let { names -> names.any(HelperChecks::isForAddress) && names.any(SUBJECT::containsMatchIn) }

        /** Whether any of a new email can be seen, though the keyboard may cover the rest. */
        fun isEmailOpen(scene: Scene): Boolean = scene.things.mapNotNull { it.box?.name }.any { HelperChecks.isForAddress(it) || SUBJECT.containsMatchIn(it) }

        /** Whether an email is open with something in it already, so that it may be an old one. */
        fun isEmailBegun(scene: Scene): Boolean = isEmailOpen(scene) &&
            (HelperChecks.recipients(scene.things.map { it.label }) != null || scene.things.any { it.box != null && it.box.typed.isNotBlank() && !NOT_THE_MESSAGE.containsMatchIn(it.box.name) })

        /** Whether what she [said] is about the email that is open, rather than a new one. */
        fun meansOpenEmail(said: String): Boolean = OPEN_EMAIL.containsMatchIn(said)

        private val OPEN_EMAIL = Regex("""\b(this|that|my) (new )?(e-?mail|draft)\b|\b(e-?mail|one|draft)( is|'s)? (already )?(open|here|on the screen)\b|\b(finish|carry on with|fill (it|this|that) in|fill in)\b""", RegexOption.IGNORE_CASE)

        /** Whose chat is open, if it is someone she has mentioned: the name along the top that is in what she [said]. */
        fun whoIsOpen(scene: Scene, said: String): String? {
            if (scene.things.none { it.box != null && CHAT_BOX.containsMatchIn(it.box.name) }) return null
            val heard = " ${plain(said)} "
            return scene.things.find { it.box == null && "top" in it.where && it.label.length <= LONGEST_NAME && plain(it.label).let { name -> name.length > 1 && " $name " in heard } }?.label
        }

        private const val LONGEST_NAME = 40

        /** What sort of message [job] is to write, or null if it is anything else, such as answering or passing one on. */
        fun kindOf(job: String): Kind? {
            if (!WRITES.containsMatchIn(job) || NOT_A_NEW_ONE.containsMatchIn(job)) return null
            // The first one named, as in "text Sue about the email".
            return KINDS.mapNotNull { (words, kind) -> words.find(job)?.let { it.range.first to kind } }.minByOrNull { it.first }?.second
        }

        /** Whether [job] is answering a message, rather than reading one or finding an answer. */
        fun isReply(job: String): Boolean = REPLY.containsMatchIn(job) && !READS.containsMatchIn(job)

        private val REPLY = Regex("""\b(reply|replying|respond|(text|write|message) (\w+ )?back|answer (the|that|this|her|his|their|\w+'s) (text|message|whatsapp))\b""", RegexOption.IGNORE_CASE)
        private val READS = Regex("""\b(read|find|look|check|delete|has|have|any|email|e-mail)\b""", RegexOption.IGNORE_CASE)

        private val KINDS = listOf(
            Regex("""\be-?mail""", RegexOption.IGNORE_CASE) to Kind.EMAIL,
            Regex("whatsapp", RegexOption.IGNORE_CASE) to Kind.CHAT,
            Regex("""\b(text|sms)\b""", RegexOption.IGNORE_CASE) to Kind.TEXT,
        )
        private val WRITES = Regex("""\b(send|sending|write|writing|compose|composing|text)\b""", RegexOption.IGNORE_CASE)
        private val NOT_A_NEW_ONE = Regex("""\b(reply|replying|answer|forward|forwarding|photos?|pictures?|video|attach\w*|read|find|delete|size|bigger|larger|unsubscribe)\b""", RegexOption.IGNORE_CASE)

        /** An address as it should be, from how speech gets written down, or null if it isn't one. */
        fun addressIn(said: String): String? = said.trim().lowercase()
            .replace(Regex("\\s+at\\s+"), "@").replace(Regex("\\s+dot\\s+"), ".").replace(" ", "")
            .takeIf { Regex("""[^@\s]+@[^@\s]+\.[a-z]{2,}""").matches(it) }
    }
}
