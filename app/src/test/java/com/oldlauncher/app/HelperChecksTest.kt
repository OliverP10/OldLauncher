package com.oldlauncher.app

import com.oldlauncher.app.helper.Box
import com.oldlauncher.app.helper.BoxNews
import com.oldlauncher.app.helper.BoxWatch
import com.oldlauncher.app.helper.HelperChecks
import com.oldlauncher.app.helper.HelperPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HelperChecksTest {
    @Test fun aHintIsNotSomethingTyped() {
        assertEquals("", HelperChecks.typedIn("Subject", "Subject", showingHint = true))
        assertEquals("", HelperChecks.typedIn("Subject", "Subject", showingHint = false))
        assertEquals("", HelperChecks.typedIn("", "", showingHint = false))
        assertEquals("Lunch", HelperChecks.typedIn("Lunch", "Subject", showingHint = false))
    }

    @Test fun knowsWhetherTheWordsWentIn() {
        assertTrue(HelperChecks.holds("See you  Sunday", "See you Sunday\n"))
        assertTrue(HelperChecks.holds("It's lunch", "It\u2019s lunch"))
        assertTrue(HelperChecks.holds("a@b.com", "A@b.com, "))
        assertTrue(HelperChecks.holds("07700900123", "07700 900123"))
        assertTrue(HelperChecks.holds("", ""))
        assertFalse(HelperChecks.holds("", "Old words"))
        assertFalse(HelperChecks.holds("Lunch", ""))
        assertFalse(HelperChecks.holds("sue@example.com", "msue@example.co"))
        assertFalse(HelperChecks.holds("07700900123", "0770090012"))
    }

    @Test fun nothingIsSentWithABoxLeftEmpty() {
        val boxes = listOf(Box("To", ""), Box("Subject", ""), Box("Compose email", "Hello"), Box("Search in mail", ""))
        assertEquals(listOf("Subject"), HelperChecks.leftEmpty("Send", boxes))
        assertEquals(emptyList<String>(), HelperChecks.leftEmpty("Attach files", boxes))
        assertEquals(emptyList<String>(), HelperChecks.leftEmpty("Sender: Sue", boxes))
        assertEquals(emptyList<String>(), HelperChecks.leftEmpty("Send", listOf(Box("Subject", "Lunch"), Box("Compose email", "Hello"))))
    }

    @Test fun noticesABoxGonePast() {
        val boxes = listOf(Box("To", ""), Box("Subject", ""), Box("Compose email", ""))
        assertEquals(listOf("Subject"), HelperChecks.passedOver("Compose email", boxes))
        assertEquals(emptyList<String>(), HelperChecks.passedOver("Subject", boxes))
        assertEquals(emptyList<String>(), HelperChecks.passedOver("Something else", boxes))
        assertTrue(HelperChecks.isBefore("Subject", "Compose email", boxes))
        assertFalse(HelperChecks.isBefore("Compose email", "Subject", boxes))
        assertFalse(HelperChecks.isBefore("Gone", "Subject", boxes))
        assertTrue(HelperPrompt.box("Compose email", BoxNews.Pressed, listOf("Subject")).contains("\"Subject\" still EMPTY"))
    }

    private val none: (String) -> String? = { null }

    @Test fun pressingABoxIsNotFillingIt() {
        val watch = BoxWatch("Subject", "", focusBefore = "To")
        assertNull(watch.update(0, "", "To", none))
        assertEquals(BoxNews.Pressed, watch.update(1000, "", "Subject", none))
        assertNull(watch.update(60_000, "", "Subject", none))
        assertNull(watch.filled)
        // She goes on to the message without typing a subject: it says so once.
        assertEquals(BoxNews.LeftEmpty("Compose email"), watch.update(61_000, "", "Compose email", none))
        assertNull(watch.update(62_000, "", "Compose email", none))
        // Then she goes back and types it, slowly.
        assertNull(watch.update(70_000, "", "Subject", none))
        assertNull(watch.update(71_000, "Lun", "Subject", none))
        assertNull(watch.update(74_000, "Lunch", "Subject", none))
        assertNull(watch.update(77_000, "Lunch", "Subject", none))
        assertEquals(BoxNews.Typed("Lunch"), watch.update(78_000, "Lunch", "Subject", none))
        assertNull(watch.update(90_000, "Lunch", "Subject", none))
        // Typing more is told too, and sooner once she moves on.
        assertNull(watch.update(91_000, "Lunch Sunday", "Subject", none))
        assertEquals(BoxNews.Typed("Lunch Sunday"), watch.update(92_000, "Lunch Sunday", "Compose email", none))
    }

    @Test fun aBoxThatWasReadyAllAlong() {
        val watch = BoxWatch("To", "", focusBefore = "To")
        assertNull(watch.update(0, "", "To", none))
        watch.touched()
        assertEquals(BoxNews.Pressed, watch.update(500, "", "To", none))
        assertNull(watch.update(1000, "", "To", none))
    }

    @Test fun pressingADifferentBox() {
        assertEquals(BoxNews.LeftEmpty("Compose email"), BoxWatch("Subject", "", "To").update(1000, "", "Compose email", none))
    }

    @Test fun anAddressBecomesAButton() {
        val watch = BoxWatch("To", "", "To")
        assertNull(watch.update(0, "sue@example.co", "To", none))
        assertNull(watch.update(600, "", "Subject") { "sue@example.com" })
        assertEquals("sue@example.com", watch.filled)
        assertEquals(BoxNews.Typed("sue@example.com"), watch.update(1700, "", "Subject") { "sue@example.com" })
        // It hasn't been left empty, though the box looks it.
        assertNull(watch.update(9000, "", "Subject") { "sue@example.com" })
    }

    @Test fun aBoxThatGoes() {
        assertEquals(BoxNews.GoneEmpty, BoxWatch("Subject", "", null).update(0, null, null, none))
        val typed = BoxWatch("Search", "", null)
        assertNull(typed.update(0, "weather", "Search", none))
        assertEquals(BoxNews.Done("weather"), typed.update(600, null, null, none))
        // A search box can empty just before it goes.
        val emptied = BoxWatch("Search", "", null)
        assertNull(emptied.update(0, "weather", "Search", none))
        assertNull(emptied.update(600, "", "Search", none))
        assertEquals(BoxNews.Done("weather"), emptied.update(1200, null, null, none))
        // What was already there isn't news.
        assertNull(BoxWatch("Subject", "Lunch", null).update(0, null, null, none))
    }

    @Test fun knowsANewScreenFromAnOldOne() {
        val before = listOf("Search", "Leeds", "Rain", "4 degrees", "News")
        assertTrue(HelperChecks.movedOn(before, listOf("Search", "York", "Sun", "7 degrees")))
        assertFalse(HelperChecks.movedOn(before, before + "Something new"))
        assertTrue(HelperChecks.movedOn(before, before + listOf("York", "Sun", "7 degrees", "Light wind")))
        assertFalse(HelperChecks.movedOn(before, before.drop(1)))
        assertFalse(HelperChecks.movedOn(emptyList(), before))
    }

    @Test fun notesSayWhetherAStepIsFinished() {
        assertTrue(HelperPrompt.box("Subject", BoxNews.Pressed).contains("isn't finished"))
        assertTrue(HelperPrompt.box("Subject", BoxNews.Typed("Lunch")).contains("\"Lunch\""))
        assertTrue(HelperPrompt.box("Subject", BoxNews.LeftEmpty("Compose email")).contains("still EMPTY"))
        assertTrue(HelperPrompt.pressed("Send", false, "Gmail", "Attach files").contains("\"Attach files\" rather than"))
        assertFalse(HelperPrompt.pressed("Send", false, "Gmail", null).contains("rather than"))
    }
}
