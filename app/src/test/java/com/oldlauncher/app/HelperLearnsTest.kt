package com.oldlauncher.app

import com.oldlauncher.app.helper.Goal
import com.oldlauncher.app.helper.HelperChecks
import com.oldlauncher.app.helper.HelperPrompt
import com.oldlauncher.app.helper.HelperRules
import com.oldlauncher.app.helper.ScreensTold
import com.oldlauncher.app.helper.Trouble
import com.oldlauncher.app.helper.TroubleNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only what changed on the screen, the jobs written down for it, and the list of what went wrong. */
class HelperLearnsTest {
    private val screen = (1..10).joinToString("\n", postfix = "\n") { "[$it] button \"Number $it\" — middle" }

    @Test fun onlyWhatChangedIsSent() {
        val typed = screen.replace("[4] button \"Number 4\"", "[4] text box \"Subject\" has in it \"Lunch\"").replace("[9] button \"Number 9\" — middle\n", "")
        val said = HelperChecks.changes(screen, typed)!!
        assertTrue(said.contains("[4] text box"))
        assertTrue(said.contains("Gone: [9]"))
        assertFalse(said.contains("Number 5"))
        // Changed, not gone.
        assertFalse(said.contains("Gone: [4]"))
        assertTrue(HelperChecks.changes(screen, screen)!!.startsWith("Exactly the same"))
        // Mostly different, or nothing to go by: all of it.
        assertNull(HelperChecks.changes(screen, screen.replace("Number", "Other")))
        assertNull(HelperChecks.changes("", screen))
        assertNull(HelperChecks.changes(screen, ""))
    }

    @Test fun aScreenOnlyCountsOnceItHasBeenSent() {
        val told = ScreensTold()
        val typed = screen.replace("Number 4", "Lunch")
        told.start()
        assertEquals(screen, told.shortened("Gmail", screen))
        // Never sent, as something newer happened: it can't be told what is different from that.
        told.start()
        assertEquals(typed, told.shortened("Gmail", typed))
        told.sent()
        told.start()
        assertTrue(told.shortened("Gmail", screen).startsWith("The same as the last screen"))
        // Another app, or a new conversation: all of it.
        assertEquals(screen, told.shortened("Chrome", screen))
        told.sent()
        told.forget()
        assertEquals(screen, told.shortened("Chrome", screen))
    }

    @Test fun theWholeScreenIsSentNowAndThen() {
        val told = ScreensTold()
        val sent = (1..7).map { n -> told.start(); told.shortened("Gmail", screen.replace("Number 4", "Time $n")).also { told.sent() } }
        assertEquals(listOf(0, 6), sent.indices.filter { sent[it].startsWith("[") })
    }

    @Test fun alarmTimes() {
        assertEquals(7 to 30, HelperRules.timeIn("07:30"))
        assertEquals(19 to 5, HelperRules.timeIn("19.05"))
        for (not in listOf("half seven", "25:00", "7:75", "")) assertNull(not, HelperRules.timeIn(not))
    }

    @Test fun jobsWrittenDownAreInTheInstructions() {
        fun prompt(vararg jobs: HelperJob) = HelperPrompt.build("Nan", "tablet", emptyList(), emptyList(), "", true, "Sunday", jobs = jobs.toList())
        assertTrue(prompt(HelperJob("See the photos", "Open WhatsApp\nPress Family\n")).contains("- See the photos: Open WhatsApp; Press Family"))
        assertFalse(prompt(HelperJob("", ""), HelperJob("Half done", "")).contains("Jobs her family"))
        val config = Config(helperJobs = listOf(HelperJob("See the photos", "Open WhatsApp\nPress Family")))
        assertEquals(config, Config.fromJson(config.toJson()))
    }

    @Test fun troublesAreKeptAndOldOnesDropped() {
        var notes = emptyList<TroubleNote>()
        repeat(TroubleNote.MOST + 5) { notes = TroubleNote.added(notes, TroubleNote(Trouble.LOST, "email", it * 100_000L)) }
        assertEquals(TroubleNote.MOST, notes.size)
        assertEquals(500_000L, notes.first().at)
        assertEquals(notes, TroubleNote.fromJson(TroubleNote.toJson(notes)))
        assertEquals("Didn't know what to press next, writing an email", notes.first().says)
        assertEquals("The job was given up", TroubleNote(Trouble.GIVEN_UP, null, 0).says)
    }

    @Test fun oneLostConnectionIsListedOnce() {
        var notes = emptyList<TroubleNote>()
        listOf(0L, 1_000L, 3_000L, 90_000L).forEach { notes = TroubleNote.added(notes, TroubleNote(Trouble.DROPPED, null, it)) }
        assertEquals(listOf(0L, 90_000L), notes.map { it.at })
        assertEquals(3, TroubleNote.added(notes, TroubleNote(Trouble.LOST, "email", 90_500L)).size)
    }

    @Test fun thePlanSurvivesALostConnection() {
        assertTrue(HelperPrompt.resume("", "", Goal("Set an alarm", "It shows", plan = "1. Open Clock")).contains("1. Open Clock"))
    }

    @Test fun anAlarmForTomorrowRingsOnce() {
        // A Tuesday, at five past four in the afternoon.
        val now = java.util.Calendar.getInstance().apply { set(2026, java.util.Calendar.DECEMBER, 22, 16, 5) }
        fun repeats(day: Int, hour: Int, weekly: Boolean = false) = HelperRules.alarmRepeats(listOf(day), hour, 30, weekly, now)
        assertFalse(repeats(java.util.Calendar.WEDNESDAY, 7))
        assertFalse(repeats(java.util.Calendar.TUESDAY, 18))
        assertTrue(repeats(java.util.Calendar.WEDNESDAY, 7, weekly = true))
        // Later in the week can't be asked for just once.
        assertTrue(repeats(java.util.Calendar.FRIDAY, 7))
        assertTrue(repeats(java.util.Calendar.TUESDAY, 7))
        assertTrue(HelperRules.alarmRepeats((1..7).toList(), 7, 30, false, now))
    }

    @Test fun theTimeSheSaidIsWorkedOut() {
        fun at(hour: Int, minute: Int = 0) = setOf(hour % 12 * 60 + minute)
        mapOf(
            "I need waking up at twenty to eight tomorrow" to at(7, 40),
            "Wake me at twenty-five to nine" to at(8, 35),
            "ten to nine every Wednesday for the bins" to at(8, 50),
            "half past seven" to at(7, 30), "half seven will do" to at(7, 30), "a quarter to 6" to at(5, 45), "20 to 8" to at(7, 40),
            "at 7:40 please" to at(7, 40), "Set it for 7.40" to at(7, 40), "seven forty-five" to at(7, 45), "seven o'clock" to at(7),
            "five past twelve" to at(12, 5), "ten to one" to at(12, 50), "at eight" to at(8), "8 in the morning" to at(8), "at 19:15" to at(7, 15),
        ).forEach { (said, time) -> assertEquals(said, time, HelperRules.timesSaid(said)) }
        // Changing her mind leaves both.
        assertEquals(at(7) + at(7, 30), HelperRules.timesSaid("At seven o'clock. No, make it half past seven"))
        listOf("Wake me up tomorrow", "Ring 07700 900123", "Wake me in ten minutes", "I have two tablets to take", "for five minutes").forEach {
            assertEquals(it, emptySet<Int>(), HelperRules.timesSaid(it))
        }
    }
}
