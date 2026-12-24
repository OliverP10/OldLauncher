package com.oldlauncher.app.helper

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** Which day things on a web page are for, so that Saturday's boat is never given to her as tomorrow's. */
object Days {
    private const val WEEKDAY = "(mon|tues?|wed(?:nes)?|thu(?:rs?)?|fri|sat(?:ur)?|sun)(?:day)?"
    private const val MONTH = "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"
    private val HEADING = Regex("""^(?:$WEEKDAY[ ,]+)?(?:the )?(\d{1,2})(?:st|nd|rd|th)?(?: of)? $MONTH(?:[ ,]+(\d{4}))?$""")
    private val WITH_DAY = Regex("^$WEEKDAY\\b")
    private val DATE = Regex("""\b(\d{1,2})(?:st|nd|rd|th)?(?: of)? $MONTH\b|\b$MONTH (?:the )?(\d{1,2})(?:st|nd|rd|th)?\b""")
    private val DAY_NAME = Regex("""\b(monday|tuesday|wednesday|thursday|friday|saturday|sunday)s?\b""")

    /** The day each of [lines] is under, for a page that is set out by day. Null for all where it isn't, or can't be told. */
    fun of(lines: List<Line>, today: LocalDate): List<LocalDate?> {
        val headings = lines.map { if (it.link || it.box) null else heading(it.words, today) }
        val under = arrayOfNulls<LocalDate>(lines.size)
        var now: LocalDate? = null
        for (i in lines.indices) {
            now = headings[i] ?: now
            under[i] = now
        }
        // A row of days to press has nothing under any but the last, which says nothing of what comes after it.
        val used = lines.indices.filter { headings[it] == null && HelperRules.timesSaid(lines[it].words).isNotEmpty() }.mapNotNull { under[it] }.distinct()
        val inOrder = headings.filterNotNull().let { it == it.sorted() }
        if (used.size >= 2 && inOrder) return under.toList()
        // A timetable for the one day, which may well not be today. A date gone by is more likely when the page was written.
        val only = headings.indices.filter { headings[it] != null && WITH_DAY.containsMatchIn(lines[it].words.lowercase()) }
        if (used.size == 1 && only.isNotEmpty() && headings.filterNotNull().distinct().size == 1 && !headings[only[0]]!!.isBefore(today)) return under.toList()
        return List(lines.size) { null }
    }

    fun heading(words: String, today: LocalDate): LocalDate? {
        val m = HEADING.find(words.lowercase().replace(Regex("\\s+"), " ").trim().trimEnd(':')) ?: return null
        return date(m.groupValues[2], m.groupValues[3], m.groupValues[4], today)
    }

    /** With no year said, the one that brings it nearest to today. */
    private fun date(day: String, month: String, year: String, today: LocalDate): LocalDate? {
        val m = MONTHS.indexOf(month.take(3)) + 1
        fun at(y: Int) = runCatching { LocalDate.of(y, m, day.toInt()) }.getOrNull()
        if (year.isNotEmpty()) return at(year.toInt())
        return (today.year - 1..today.year + 1).mapNotNull(::at).minByOrNull { kotlin.math.abs(it.toEpochDay() - today.toEpochDay()) }
    }

    /** The days that are spoken of in [words]. */
    fun saidIn(words: String, today: LocalDate): Set<LocalDate> {
        val said = words.lowercase().replace('\u2019', '\'')
        return buildSet {
            if (Regex("""\b(today|tonight|this (morning|afternoon|evening))\b""").containsMatchIn(said)) add(today)
            if (Regex("""\bday after tomorrow\b""").containsMatchIn(said)) add(today.plusDays(2))
            if (Regex("""(?<!day after )\btomorrow\b""").containsMatchIn(said)) add(today.plusDays(1))
            if ("christmas day" in said) date("25", "dec", "", today)?.let(::add)
            if ("boxing day" in said) date("26", "dec", "", today)?.let(::add)
            if ("christmas eve" in said) date("24", "dec", "", today)?.let(::add)
            DAY_NAME.findAll(said).forEach { add(next(DayOfWeek.valueOf(it.groupValues[1].uppercase()), today)) }
            DATE.findAll(said).forEach { m ->
                val g = m.groupValues
                date(g[1].ifEmpty { g[4] }, g[2].ifEmpty { g[3] }, "", today)?.let(::add)
            }
        }
    }

    /**
     * Whether [line] is something to press for what there is on [wanted], such as one of the days along the top of a
     * weather forecast, that hasn't been pressed yet.
     */
    fun opens(line: Line, wanted: LocalDate?, today: LocalDate): Boolean {
        val words = line.words.lowercase().replace(Regex("\\s+"), " ").trim()
        if (wanted == null || !line.link || words.length > DAY_LINK || !STARTS_WITH_DAY.containsMatchIn(words) || SHOWING in words) return false
        // A date says more than the name of a day, which comes round every week.
        val dates = DATE.findAll(words).mapNotNull { m -> m.groupValues.let { g -> date(g[1].ifEmpty { g[4] }, g[2].ifEmpty { g[3] }, "", today) } }.toSet()
        // "Sun 3rd", with no month, is only that day if it is the 3rd.
        if (dates.isEmpty() && DAY_NUMBER.find(words)?.let { it.groupValues[2].toInt() != wanted.dayOfMonth } == true) return false
        return dates.ifEmpty { saidIn(words.replace(WITH_DAY) { FULL.getValue(it.groupValues[1].take(3)) }, today) } == setOf(wanted)
    }

    /** Put after the day of a row of them that the rest of the page is about. */
    const val SHOWING = "(the one showing now)"
    private const val DAY_LINK = 160
    private val STARTS_WITH_DAY = Regex("^(?:$WEEKDAY\\b|today\\b|tomorrow\\b|\\d{1,2}(?:st|nd|rd|th)?(?: of)? $MONTH\\b)")
    private val DAY_NUMBER = Regex("^$WEEKDAY,? (\\d{1,2})(?:st|nd|rd|th)?\\b(?![:.]\\d)")
    private val FULL = DayOfWeek.entries.associate { it.name.lowercase().let { name -> name.take(3) to name } }

    private fun next(day: DayOfWeek, today: LocalDate) = today.plusDays(((day.value - today.dayOfWeek.value + 7) % 7).toLong())

    /**
     * What is wrong with an answer that comes from lines for the days [used], if it is given to her as being about another
     * day. With no day in the [answer], she will take it to be for the one she asked about.
     */
    fun mixedUp(question: String, answer: String, used: List<LocalDate>, today: LocalDate): String? {
        val told = saidIn(answer, today).ifEmpty { saidIn(question, today) }
        if (told.isEmpty()) {
            // She takes a time with no day to it to be for today.
            if (used.isEmpty() || today in used || HelperRules.timesSaid(answer).isEmpty()) return null
            return "the line it comes from is for ${used.distinct().joinToString(" and ", transform = ::name)}, not today, and it didn't say so"
        }
        val other = used.distinct().filter { it !in told }
        // The same day next week is said by its name too.
        if (other.isEmpty() || other.all { o -> told.any { it.dayOfWeek == o.dayOfWeek && o.isAfter(it) } && DAY_NAME.containsMatchIn(answer.lowercase()) }) return null
        return "it gave a line for ${other.joinToString(" and ", transform = ::name)} as if it were for ${told.sorted().joinToString(" and ", transform = ::name)}"
    }

    private val NONE = Regex("""\b(none|nothing|no (more |other |further )?(boats?|sailings?|ferries|ferry|flights?|buses|trains?|times?|services?|matches|games?|programmes?|\w+ (listed|scheduled|shown))|(isn't|aren't|not) (any|listed|shown|scheduled))\b""")

    /** What is wrong with being told that there is nothing for a day when [there] shows that the page has something for it. */
    fun denies(question: String, answer: String, there: List<LocalDate?>, today: LocalDate): String? {
        if (!NONE.containsMatchIn(answer.lowercase().replace('\u2019', '\''))) return null
        val day = saidIn(answer, today).ifEmpty { saidIn(question, today) }.singleOrNull() ?: return null
        val many = there.count { it == day }
        return if (many == 0) null else "it said there is nothing for ${name(day)}, and $many lines are marked with that day. Go through each of those, and say there is nothing only if none of them is what she asked about"
    }

    /** The days people ask about without needing a website, as Gemini gets them wrong when it has to count. */
    fun ahead(today: LocalDate): String {
        fun away(day: LocalDate) = when (val days = java.time.temporal.ChronoUnit.DAYS.between(today, day)) {
            0L -> "today"
            1L -> "tomorrow"
            else -> "in $days days"
        }
        val christmas = LocalDate.of(today.year, 12, 25).let { if (it.isBefore(today)) it.plusYears(1) else it }
        val newYear = LocalDate.of(today.year + 1, 1, 1)
        val week = (1L..7L).joinToString(", ") { name(today.plusDays(it)) }
        return "Christmas Day is ${name(christmas)}, ${away(christmas)}. New Year's Day is ${name(newYear)}, ${away(newYear)}. The next seven days are $week."
    }

    fun name(day: LocalDate): String =
        "${day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.UK)} ${day.dayOfMonth} ${day.month.getDisplayName(TextStyle.FULL, Locale.UK)}"

    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
}
