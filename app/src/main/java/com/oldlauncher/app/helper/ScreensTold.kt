package com.oldlauncher.app.helper

/**
 * Remembers the last screen Gemini was given, so that the next can be told as what is different. One only counts once
 * the message it is in has been [sent], as newer news can take the place of a message that is still being worked out.
 */
class ScreensTold {
    private data class Given(val app: String, val text: String, val timesShortened: Int)

    private var given: Given? = null
    /** The last one in the message being worked out. */
    private var next: Given? = null

    @Synchronized
    fun start() {
        next = null
    }

    @Synchronized
    fun sent() {
        next?.let { given = it }
        next = null
    }

    @Synchronized
    fun forget() {
        given = null
        next = null
    }

    /** For a screen that was asked for, which is always given whole. */
    @Synchronized
    fun whole(app: String, text: String) {
        next = Given(app, text, 0)
    }

    /** What to say for [text]: only what has changed, or all of it if that is most of it or it hasn't been given whole lately. */
    @Synchronized
    fun shortened(app: String, text: String): String {
        val last = next ?: given
        val shorter = last?.takeIf { it.app == app && it.timesShortened < WHOLE_EVERY && isScreen(it.text) && isScreen(text) }
            ?.let { HelperChecks.changes(it.text, text) }
        next = Given(app, text, if (shorter == null) 0 else (last?.timesShortened ?: 0) + 1)
        return shorter ?: text
    }

    /** Not when it says that there is nothing to see yet, or that Android won't let it be read. */
    private fun isScreen(text: String) = text.startsWith("[")

    private companion object {
        /** So the whole screen is never too far back. */
        const val WHOLE_EVERY = 5
    }
}
