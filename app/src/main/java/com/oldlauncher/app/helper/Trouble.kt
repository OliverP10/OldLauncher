package com.oldlauncher.app.helper

import org.json.JSONArray
import org.json.JSONObject

/** Something that went wrong while helping, kept for the carer. Always one of these, so nothing private is ever in it. */
enum class Trouble(val says: String) {
    LOST("Didn't know what to press next"),
    STUCK("Got stuck and asked for advice"),
    NOT_TYPED("Said something was typed that wasn't, and was corrected"),
    NOT_SENT("Said a message had been sent that hadn't, and was corrected"),
    NOT_CLEARED("Said a message had been deleted or changed that hadn't, and was corrected"),
    ANSWERED("Answered what she wanted written, as if it was said to the helper, and was corrected"),
    NOT_DONE("Said it would do something and didn't, and was reminded"),
    GIVEN_UP("The job was given up"),
    DROPPED("Lost its connection for a moment"),
    NO_START("Couldn't start or carry on"),
}

/** [during] is the sort of job, such as "email", if it was one the app knows. */
data class TroubleNote(val what: Trouble, val during: String?, val at: Long) {
    val says get() = what.says + during?.let { ", writing ${if (it.first() in "aeiou") "an" else "a"} $it" }.orEmpty()

    companion object {
        /** Enough to see a pattern, without going back for ever. */
        const val MOST = 40
        private const val AGAIN_MS = 60_000L

        /** The same thing again within a minute, such as each try at getting a connection back, is only listed once. */
        fun added(to: List<TroubleNote>, note: TroubleNote): List<TroubleNote> {
            val again = to.any { it.what == note.what && it.during == note.during && note.at - it.at in 0..AGAIN_MS }
            return if (again) to else (to + note).takeLast(MOST)
        }

        fun toJson(notes: List<TroubleNote>): String =
            JSONArray(notes.map { JSONObject().put("what", it.what.name).putOpt("during", it.during).put("at", it.at) }).toString()

        fun fromJson(text: String): List<TroubleNote> = JSONArray(text).let { a ->
            List(a.length()) { a.getJSONObject(it) }.mapNotNull { o ->
                val what = Trouble.entries.find { it.name == o.optString("what") } ?: return@mapNotNull null
                TroubleNote(what, o.optString("during").ifEmpty { null }, o.optLong("at"))
            }
        }
    }
}
