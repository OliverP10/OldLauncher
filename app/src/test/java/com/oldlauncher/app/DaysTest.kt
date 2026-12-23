package com.oldlauncher.app

import com.oldlauncher.app.helper.Days
import com.oldlauncher.app.helper.Line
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
}
