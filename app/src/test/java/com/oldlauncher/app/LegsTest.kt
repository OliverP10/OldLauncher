package com.oldlauncher.app

import com.oldlauncher.app.helper.Days
import com.oldlauncher.app.helper.Doer
import com.oldlauncher.app.helper.Legs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LegsTest {
    private val out = "Scheduled | Departure | 08:00 | Douglas | Arrival | 11:45 | Heysham | Ferry | Manxman | Scheduled"
    private val back = "DEPARTURE | 13:45 | Heysham | ARRIVAL | 17:30 | Douglas | FERRY | Manxman | Scheduled"

    @Test fun aSailingIsSaidInWords() {
        assertEquals("Scheduled | LEAVES Douglas at 08:00, ARRIVES Heysham at 11:45 | Ferry | Manxman | Scheduled", Legs.plain(out))
        assertEquals("LEAVES Heysham at 13:45, ARRIVES Douglas at 17:30 | FERRY | Manxman | Scheduled", Legs.plain(back))
        assertEquals("Departed | LEFT Heysham at 02:15, ARRIVES Douglas at 05:53 | Ferry", Legs.plain("Departed | Departed at | 02:15 | Heysham | Expected | 05:53 | Douglas | Ferry"))
        assertEquals("Opening times | 09:00 | 17:30", Legs.plain("Opening times | 09:00 | 17:30"))
    }

    @Test fun theBoatComingInIsNotOneGoingOut() {
        val asked = "What are the boat times tomorrow from Douglas?"
        assertNotNull(Legs.wrongWay(asked, "There is one departing Douglas at eight o'clock in the morning and another at quarter to two in the afternoon.", listOf(out, back)))
        assertNotNull(Legs.wrongWay(asked, "There is one at quarter to two.", listOf(back)))
        assertNull(Legs.wrongWay(asked, "The only one tomorrow is at eight o'clock in the morning.", listOf(out, back)))
        assertNull(Legs.wrongWay("When are the boats tomorrow?", "One leaves Douglas at eight, and one leaves Heysham at quarter to two.", listOf(out, back)))
        assertNull(Legs.wrongWay("My son is coming from Heysham, when does he get in?", "The boat from Heysham leaves at quarter to two and gets in at half past five.", listOf(back)))
        assertNull(Legs.wrongWay("When does the clinic open?", "At nine o'clock.", listOf("Monday | 09:00 | 17:00")))
    }

    @Test fun leavingThingsOutIsNotWrong() {
        assertTrue(Doer.onlyLeftOut("The answer includes 19:30, 21:00, 22:00, and Amandaland, but misses 18:30 Escape to the Country."))
        assertTrue(Doer.onlyLeftOut("It doesn't mention the 13:45 sailing."))
        assertFalse(Doer.onlyLeftOut("The lines show a sailing from Larne to Douglas at 15:45, but the answer says it is from Douglas to Larne."))
        assertFalse(Doer.onlyLeftOut("It misses the 13:45, and says Heysham instead of Douglas."))
    }

    @Test fun nothingOnSundayIsCheckedAgainstWhatIsThere() {
        val today = LocalDate.of(2026, 12, 23)
        val sunday = LocalDate.of(2026, 12, 27)
        assertNotNull(Days.denies("What time is the last boat back on Sunday?", "There are none listed for Sunday.", listOf(today, sunday, sunday), today))
        assertNull(Days.denies("Are there boats on Friday?", "There are none listed for Friday.", listOf(today, sunday), today))
        assertNull(Days.denies("What time on Sunday?", "At two o'clock on Sunday.", listOf(sunday), today))
    }
}
