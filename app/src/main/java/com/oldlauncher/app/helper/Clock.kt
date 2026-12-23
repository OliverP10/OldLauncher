package com.oldlauncher.app.helper

/**
 * Times of day put into words by the app. The model that reads a page only copies them out in figures, as when it was
 * left to put them into words, a boat at 19:15 once became half past seven.
 */
object Clock {
    private val TIME = Regex("""(?<![\d:.£,])(\d{1,2})(?::([0-5]\d)|\.([0-5]\d)(?= ?[ap]\.?m\b))?(?! ?\d| ?%)( ?(?:[ap]m\b|[ap]\.m\b\.?))?((?: (?:in the|this|that|tomorrow|(?:on )?\w+day)) (morning|afternoon|evening|night))?""", RegexOption.IGNORE_CASE)
    private val RANGE = Regex("""(\d[:.]\d\d(?: ?[ap]m)?) ?[-\u2013\u2014] ?(\d{1,2}[:.]\d\d)""", RegexOption.IGNORE_CASE)
    private val HOURS = listOf("twelve", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven")
    private val UNITS = listOf("", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "a quarter", "sixteen", "seventeen", "eighteen", "nineteen")

    /** [answer] with every time in it as people say it: "19:15" is "a quarter past seven in the evening". */
    fun aloud(answer: String): String {
        // Only a page that uses all twenty-four hours says whether its 08:00 is in the morning.
        val byTwentyFour = Regex("""(?<![\d:.])(0\d|1[3-9]|2[0-3]):[0-5]\d(?! ?[ap]\.?m)""", RegexOption.IGNORE_CASE).containsMatchIn(answer)
        return Regex("""[^.!?]*(?:[.!?](?=\S)[^.!?]*)*[.!?]*\s*""").findAll(RANGE.replace(answer, "$1 to $2")).joinToString("") { sentence(it.value, byTwentyFour) }
    }

    private fun sentence(words: String, byTwentyFour: Boolean): String = TIME.replace(words) { m ->
        val half = m.groupValues[4].lowercase().filter { it in "apm" }
        val minutes = m.groupValues[2] + m.groupValues[3]
        var hour = m.groupValues[1].toInt()
        if (minutes.isEmpty() && half.isEmpty() || hour > 24 || half.isNotEmpty() && hour !in 1..23) return@replace m.value
        if (half == "pm" && hour < 12) hour += 12
        if (half == "am" && hour == 12) hour = 0
        hour %= 24
        val minute = minutes.ifEmpty { "0" }.toInt()
        val said = m.groupValues[6].lowercase()
        val part = when {
            half.isEmpty() && !byTwentyFour -> null
            hour < 12 -> "morning"
            hour < 18 -> "afternoon"
            hour < 21 -> "evening"
            else -> "night"
        }
        val time = inWords(hour, minute)
        val day = m.groupValues[5]
        when {
            part == null || time == "midnight" || time == "twelve noon" -> time + day
            // What it said of the time of day is put right when it can't be so.
            said.isNotEmpty() -> time + if ((said == "morning") == (part == "morning")) day else day.dropLast(said.length) + if (part == "night") "evening" else part
            // Said already, as in "this evening at 19:15".
            Regex("""\b(${if (part == "morning") "morning" else "afternoon|evening|night|tonight"})\b""").containsMatchIn(words.lowercase()) -> time
            part == "night" -> "$time at night"
            else -> "$time in the $part"
        }
    }.replace(Regex("""\ba a\b"""), "a")

    private fun inWords(hour: Int, minute: Int): String {
        val at = HOURS[hour % 12]
        val next = HOURS[(hour + 1) % 12]
        fun some(n: Int) = when {
            n < 20 -> UNITS[n]
            n == 20 -> "twenty"
            else -> "twenty-" + if (n == 25) "five" else UNITS[n - 20]
        } + if (n % 5 == 0) "" else if (n == 1) " minute" else " minutes"
        return when {
            minute == 0 && hour == 0 -> "midnight"
            minute == 0 && hour == 12 -> "twelve noon"
            minute == 0 -> "$at o'clock"
            minute == 30 -> "half past $at"
            minute < 30 -> "${some(minute)} past $at"
            else -> "${some(60 - minute)} to $next"
        }
    }
}
