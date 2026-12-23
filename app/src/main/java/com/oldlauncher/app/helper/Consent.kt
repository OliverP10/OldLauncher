package com.oldlauncher.app.helper

/**
 * Whether she has really said yes to something that can't be undone. Gemini says whether she agreed, but it can be
 * mistaken, or misled by something written on the screen, so this goes by what was asked and what she said back.
 * One yes covers one thing.
 */
class Consent {
    private var question = ""
    private val answer = StringBuilder()
    private var turn = 0
    private var usedTurn = -1
    private var usedFor = ""
    private var usedAt = 0L

    /** She has started to speak. [question] is all the helper had said since she last did. */
    @Synchronized fun startsAnswering(question: String) {
        this.question = question
        answer.clear()
        turn++
    }

    @Synchronized fun hears(text: String) {
        answer.append(text)
    }

    /** Whether she has agreed to pressing [label], with [around] being what else its window says. [now] is in milliseconds. */
    @Synchronized fun covers(label: String, now: Long, around: List<String> = emptyList()): Boolean {
        if (usedAt > 0 && now - usedAt < FOLLOW_UP_MS && isSameAgain(label, around)) return true
        if (turn == usedTurn) return false
        // "Press Send" is as clear as it gets, whether or not she had just been asked.
        // Nor when all that was heard is the end of what the helper itself had just said.
        val heard = answer.toString().trim()
        if (heard.count { it == ' ' } > 0 && question.trim().trimEnd('?', '.', '!').endsWith(heard.trimEnd('?', '.', '!'), ignoreCase = true)) return false
        if (!HelperRules.tellsItTo(answer.toString(), label)) {
            if (!question.contains('?') || !HelperRules.agrees(answer.toString())) return false
            // A plain yes to "this, or that?" doesn't say which.
            // "Do it for me" does, when a call is all there is to do. Anything written is still to be read back to her.
            val callForHer = label.startsWith("Call ") && HelperRules.asksWhichWay(question) && HelperRules.wantsGuiding(answer.toString()) == false
            val about = if (HelperRules.asksEitherOr(question) && !callForHer) "" else HelperRules.withoutDenials(question)
            if (!HelperRules.isAbout("$about $answer", label)) return false
        }
        usedTurn = turn
        usedFor = label
        usedAt = now
        return true
    }

    /** What she had just agreed to was stopped before it was done, so her yes still stands. [pressedAt] is when anything was last pressed. */
    @Synchronized fun giveBack(pressedAt: Long) {
        if (usedAt == 0L || pressedAt >= usedAt) return
        usedTurn = -1
        usedAt = 0L
    }

    /**
     * Android and apps often ask "Are you sure?" straight after, which is the same thing she said yes to. But an OK to
     * something else isn't, and nor is the same button again: that would be a second message sent, or another one deleted.
     */
    private fun isSameAgain(label: String, around: List<String>): Boolean {
        val asked = around.filter { '?' in it }
        if (HelperRules.isJustOk(label)) return around.none { it.isNotBlank() && HelperRules.needsHerYes(it) && !HelperRules.sameAct(usedFor, it) } || asked.any { HelperRules.sameAct(usedFor, it) }
        if (!HelperRules.sameAct(usedFor, label)) return false
        return !label.trim().equals(usedFor.trim(), ignoreCase = true) || (around.size <= SMALL_WINDOW && asked.any { HelperRules.sameAct(usedFor, it) })
    }

    private companion object {
        const val FOLLOW_UP_MS = 20_000L
        /** A question from an app says little else. */
        const val SMALL_WINDOW = 8
    }
}

/** Notices when the same thing is being tried over and over without getting anywhere. */
class StuckWatch {
    private val tries = mutableMapOf<String, Int>()

    /** How many times [action] has now been done from this very [screen]. */
    fun tried(action: String, screen: String): Int {
        val key = "$action|${screen.hashCode()}"
        return (tries[key] ?: 0).plus(1).also { tries[key] = it }
    }

    fun clear() = tries.clear()
}

/** What she wants done, and what the screen will show once it is, so a long job doesn't lose its way. */
data class Goal(
    val wanted: String,
    val finishedWhen: String,
)
