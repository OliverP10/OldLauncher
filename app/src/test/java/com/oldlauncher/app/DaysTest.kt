package com.oldlauncher.app

import com.oldlauncher.app.helper.Days
import com.oldlauncher.app.helper.HelperRules
import com.oldlauncher.app.helper.Line
import com.oldlauncher.app.helper.PageReader
import com.oldlauncher.app.helper.PageText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DaysTest {
    private val today = LocalDate.of(2026, 12, 23)
    private fun december(day: Int) = LocalDate.of(2026, 12, day)
    private val page = listOf(
        "Last updated:", "02:15 23/12/26", "Wednesday, 23 December 2026", "DEPARTURE | 08:00 | Douglas", "DEPARTURE | 19:15 | Douglas",
        "Thursday, 24 December 2026", "DEPARTURE | 08:00 | Douglas", "DEPARTURE | 13:45 | Heysham",
        "Saturday, 26 December 2026", "DEPARTURE | 07:30 | Douglas", "DEPARTURE | 10:00 | Douglas",
    ).map { Line(it) }

    @Test fun eachSailingIsForTheDayAboveIt() {
        assertEquals(listOf(null, null, 23, 23, 23, 24, 24, 24, 26, 26, 26).map { it?.let(::december) }, Days.of(page, today))
        val read = PageText.numbered(page, today = today)
        assertTrue(read, "11 (Saturday 26 December) DEPARTURE | 10:00 | Douglas" in read)
        assertTrue(read, "\n9 Saturday, 26 December 2026\n" in read)
    }

    @Test fun aRowOfDaysToPressSaysNothingOfWhatFollows() {
        val tabs = listOf("Wed 23 Dec", "Thu 24 Dec", "Fri 25 Dec", "08:00 | rain", "09:00 | dry").map { Line(it) }
        assertTrue(Days.of(tabs, today).all { it == null })
        // Nor do the dates of news stories, in no order.
        val news = listOf("24 December 2026", "The 08:00 boat was late", "3 December 2026", "The 09:00 boat was late").map { Line(it) }
        assertTrue(Days.of(news, today).all { it == null })
    }

    @Test fun datesAreReadAsWritten() {
        for (it in listOf("Thursday, 24 December 2026", "Thu 24 Dec", "24th December", "Thursday 24th of December:")) assertEquals(it, december(24), Days.heading(it, today))
        assertEquals(LocalDate.of(2027, 1, 2), Days.heading("Saturday 2 January", today))
        for (it in listOf("Thursday", "On 24 December the office is shut", "24 pounds", "31 February")) assertNull(it, Days.heading(it, today))
        assertEquals(setOf(december(24), december(26)), Days.saidIn("Nothing on the 25th. The last one tomorrow is at eight, then Saturday at half past seven", today))
        assertEquals(setOf(december(25)), Days.saidIn("There are none on December the 25th", today))
    }

    @Test fun saturdaysBoatIsNotTomorrows() {
        val asked = "What time does the last boat leave Douglas tomorrow?"
        assertNotNull(Days.mixedUp(asked, "The last boat from Douglas tomorrow leaves at ten o'clock in the morning.", listOf(december(26)), today))
        assertNotNull(Days.mixedUp(asked, "It leaves at ten in the morning.", listOf(december(26)), today))
        assertNull(Days.mixedUp(asked, "The last one tomorrow is at eight in the morning.", listOf(december(24)), today))
        assertNull(Days.mixedUp(asked, "None leave tomorrow. The next is on Saturday, at ten.", listOf(december(26)), today))
        assertNotNull(Days.mixedUp("When is the next boat?", "The next one leaves at ten in the morning.", listOf(december(26)), today))
        assertNull(Days.mixedUp("When is the next boat?", "The next one leaves on Saturday at ten in the morning.", listOf(december(26)), today))
        val wrong = Days.mixedUp(asked, "Tomorrow at ten.", listOf(december(26)), today)
        assertEquals("it gave a line for Saturday 26 December as if it were for Thursday 24 December", wrong)
        assertFalse(wrong!!.isEmpty())
    }

    @Test fun christmasIsCountedForIt() {
        assertTrue(Days.ahead(LocalDate.of(2026, 12, 23)).startsWith("Christmas Day is Friday 25 December, in 2 days. New Year's Day is Friday 1 January, in 9 days."))
        assertTrue(Days.ahead(LocalDate.of(2026, 12, 24)).startsWith("Christmas Day is Friday 25 December, tomorrow."))
        assertTrue(Days.ahead(LocalDate.of(2026, 12, 26)).startsWith("Christmas Day is Saturday 25 December, in 364 days."))
    }

    @Test fun aTimetableForAnotherDayIsNotTodays() {
        val wednesday = LocalDate.of(2026, 12, 23)
        val saturday = LocalDate.of(2026, 12, 26)
        val lines = listOf(Line("Timetable"), Line("Saturday 26 December 2026"), Line("Lord Street | 07:40 | 08:10 | 08:40"))
        assertEquals(listOf(null, saturday, saturday), Days.of(lines, wednesday))
        assertNotNull(Days.mixedUp("When's the next bus from Douglas to Ramsey?", "The next bus is at 08:10.", listOf(saturday), wednesday))
        assertNull(Days.mixedUp("When's the next bus from Douglas to Ramsey?", "On Saturday the first bus is at 07:40.", listOf(saturday), wednesday))
        assertNull(Days.mixedUp("When's the next bus?", "The next bus is at 12:10.", listOf(wednesday), wednesday))
        // The day an article was written says nothing of the times in it.
        val article = listOf(Line("Monday 21 December 2026"), Line("The shop is open from 9:00 to 17:30."))
        assertEquals(listOf(null, null), Days.of(article, wednesday))
    }

    @Test fun aDayToPressIsToldFromOneThatIsOnlyMentioned() {
        fun link(words: String) = Line(words, link = true, to = "https://www.bbc.co.uk/weather/3042237/day5")
        val monday = december(28)
        listOf("Monday 28th December , Light Cloud , High 10\u00b0 Low 9\u00b0", "Mon 28th", "Monday", "28 December", "Mon 28 Dec").forEach { assertTrue(it, Days.opens(link(it), monday, today)) }
        // Another day, the one already open, something written about a day, and the same day a week on.
        listOf(
            "Tuesday 29th December , Light Rain", "Monday 28th December , Light Cloud (the one showing now)", "What to watch on Monday 28 December",
            "Mon 4th", "Monday 4th January", "Hourly", "See all",
        ).forEach { assertFalse(it, Days.opens(link(it), monday, today)) }
        assertFalse(Days.opens(Line("Monday, 28 December 2026"), monday, today))
        assertFalse(Days.opens(link("Monday"), null, today))
        assertTrue(Days.opens(link("Tomorrow"), december(24), today))
    }

    @Test fun theSameBoatOnAnotherDayIsNotTheOne() {
        // As the browser gives it, with more at the top.
        val shown = listOf(Line("Menu", link = true), Line("Inspire me", link = true)) + page + listOf(Line("Sunday, 27 December 2026"), Line("DEPARTURE | 07:30 | Douglas"))
        val read = page + listOf(Line("Sunday, 27 December 2026"), Line("DEPARTURE | 07:30 | Douglas"))
        assertEquals(shown.lastIndex, PageReader.sameLine(read, read.lastIndex, shown, today))
        assertEquals(11, PageReader.sameLine(read, 9, shown, today))
        // Not all of it has come yet: none is better than one that is much like it.
        assertEquals(-1, PageReader.sameLine(read, read.lastIndex, shown.dropLast(2), today))
        val boat = "DEPARTURE | 02:15 | Heysham | ARRIVAL | 06:00 | Douglas | FERRY | Manxman | Scheduled"
        val other = "DEPARTURE | 07:30 | Douglas | ARRIVAL | 12:00 | Liverpool | FERRY | Manxman | Scheduled"
        assertEquals(-1, PageReader.sameLine(listOf(Line(boat)), 0, listOf(Line("Menu"), Line(other)), today))
        assertEquals(1, PageReader.sameLine(listOf(Line(boat)), 0, listOf(Line(other), Line(boat)), today))
    }

    @Test fun askingToSeeSomethingIsNotAskingHow() {
        listOf(
            "Can you show me the morning sailing on Monday?", "Show me Sunday", "Let me see the boats on Tuesday then", "I can't see it", "Where is it?",
            "Could I see the one on Monday", "Can you point it out to me",
        ).forEach { assertTrue(it, HelperRules.asksToBeShown(it)) }
        listOf("Show me how to send an email", "What time is the boat on Monday?", "Can you tell Sue I'll be late", "What's the weather like?").forEach { assertFalse(it, HelperRules.asksToBeShown(it)) }
        listOf("Let me see. The sailing to Liverpool is on your screen now.", "It's right there in front of you.", "There it is, just below the date.", "You can see it at the top of the page.")
            .forEach { assertTrue(it, HelperRules.saysOnScreen(it)) }
        listOf("Would you like to see it on the screen?", "I'll have a look for you.", "The boat leaves at half past seven.", "It isn't on the screen.").forEach { assertFalse(it, HelperRules.saysOnScreen(it)) }
    }
}
