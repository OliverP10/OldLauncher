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
        // Long enough to look for the next letter.
        assertNull(watch.update(80_000, "Lunch", "Subject", none))
        assertEquals(BoxNews.Typed("Lunch"), watch.update(81_000, "Lunch", "Subject", none))
        assertNull(watch.update(90_000, "Lunch", "Subject", none))
        // Typing more is told too, and sooner once she moves on.
        assertNull(watch.update(91_000, "Lunch Sunday", "Subject", none))
        assertEquals(BoxNews.Typed("Lunch Sunday"), watch.update(92_000, "Lunch Sunday", "Compose email", none))
    }

    @Test fun aFullStopMeansSheHasProbablyFinished() {
        val watch = BoxWatch("Message", "", focusBefore = null)
        assertNull(watch.update(0, "See you at three.", "Message", none))
        assertNull(watch.update(2000, "See you at three.", "Message", none))
        assertEquals(BoxNews.Typed("See you at three."), watch.update(3000, "See you at three.", "Message", none))
    }

    @Test fun aHintAnAppDoesNotOwnUpTo() {
        assertEquals("", HelperChecks.typedIn("Message", "", false))
        assertEquals("", HelperChecks.typedIn("Type a message…", "", false))
        assertEquals("Message Sue about lunch", HelperChecks.typedIn("Message Sue about lunch", "", false))
        // A box with a name of its own says what is in it.
        assertEquals("Message", HelperChecks.typedIn("Message", "Subject", false))
    }

    @Test fun someoneChosenIsNotAnEmptyBox() {
        assertEquals("Sue Smith", HelperChecks.recipients(listOf("Compose", "Recipients: Sue Smith,", "Subject")))
        assertNull(HelperChecks.recipients(listOf("Recipients: ", "To", "Subject")))
        assertTrue(HelperChecks.isForAddress("To"))
        assertFalse(HelperChecks.isForAddress("Tomorrow"))
        // Chosen from those offered, so it shows by name and not by what she typed.
        val watch = BoxWatch("To", "", "To")
        assertNull(watch.update(0, "su", "To", none))
        assertNull(watch.update(600, "", "To") { "Sue Smith" })
        assertEquals("Sue Smith", watch.filled)
    }

    @Test fun tellsScrollingFromANewPage() {
        val before = listOf("Ann", "Bob", "Cat", "Dan", "Eve")
        assertTrue(HelperChecks.onlyScrolled(before, listOf("Dan", "Eve", "Fay", "Guy", "Hal")))
        assertFalse(HelperChecks.onlyScrolled(listOf("New email", "Send", "To", "Subject", "Lunch"), listOf("Inbox", "Message sent", "New email")))
        assertFalse(HelperChecks.onlyScrolled(emptyList(), before))
    }

    @Test fun bringsAWholePictureIntoSight() {
        // 300 of a picture 800 high is showing at the bottom of the page.
        assertEquals(500, HelperChecks.toBringIn(top = 1100, bottom = 1400, height = 800, viewTop = 100, viewBottom = 1400))
        assertEquals(-500, HelperChecks.toBringIn(top = 100, bottom = 400, height = 800, viewTop = 100, viewBottom = 1400))
        assertEquals(0, HelperChecks.toBringIn(top = 200, bottom = 1000, height = 800, viewTop = 100, viewBottom = 1400))
        assertEquals(0, HelperChecks.toBringIn(top = 100, bottom = 1400, height = 2000, viewTop = 100, viewBottom = 1400))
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
        // Taken by the app, so there is nothing left to question.
        assertEquals(BoxNews.Typed("sue@example.com", accepted = true), watch.update(1700, "", "Subject") { "sue@example.com" })
        // It hasn't been left empty, though the box looks it.
        assertNull(watch.update(9000, "", "Subject") { "sue@example.com" })
    }

    @Test fun aNameInTheToBoxIsAnAddressThatHasGoneIn() {
        val note = HelperPrompt.box("To", BoxNews.Typed("Sue Smith", accepted = true), empty = listOf("Subject", "Compose email"))
        assertTrue(note, "the \"To\" box is DONE" in note)
        assertTrue(note, "Still EMPTY: \"Subject\" and \"Compose email\"" in note)
        assertFalse(note, "letter by letter" in note)
        assertFalse(HelperPrompt.box("Subject", BoxNews.Typed("Lunch"), empty = listOf("Subject")).contains("Still EMPTY"))
        assertEquals(listOf("Subject"), HelperChecks.stillEmpty(listOf(Box("To", ""), Box("Subject", ""), Box("Compose email", "Hi"))))
    }

    @Test fun aBoxReadyAllAlongIsNotGoneBackTo() {
        // What was ready to type in couldn't be told at first. It was To, which she hasn't touched since.
        val watch = BoxWatch("Subject", "", focusBefore = null)
        assertNull(watch.update(0, "", "To", none))
        assertNull(watch.update(3000, "", "To", none))
        assertFalse(watch.started)
        assertEquals(BoxNews.Pressed, watch.update(4000, "", "Subject", none))
    }

    @Test fun gmailsGreyWordsAreNotAMessage() {
        assertEquals("", HelperChecks.typedIn("Compose email", "", false))
        assertTrue(HelperChecks.isPrompt("Compose email"))
        assertEquals("Compose a tune", HelperChecks.typedIn("Compose a tune", "", false))
    }

    private fun row(top: Int, vararg words: String) = words.mapIndexed { i, w -> HelperChecks.Cell(w, i * 200, top, i * 200 + 150, top + 40) }

    @Test fun readsATableARowAtATime() {
        val table = row(0, "Route", "Depart", "Arrive", "Status") + row(50, "Heysham > Isle of Man", "13:55", "17:40", "Departed") +
            row(100, "Isle of Man > Heysham", "19:15", "23:00", "Scheduled")
        assertEquals(
            listOf("Route | Depart | Arrive | Status", "Heysham > Isle of Man | 13:55 | 17:40 | Departed", "Isle of Man > Heysham | 19:15 | 23:00 | Scheduled"),
            HelperChecks.rows(table),
        )
        // The page behind it is level with it, but is listed somewhere else altogether.
        val behind = List(10) { HelperChecks.Cell("Behind $it", 900, 500 + it * 50, 950, 540 + it * 50) } + HelperChecks.Cell("Liverpool", 850, 50, 990, 90)
        assertEquals(HelperChecks.rows(table), HelperChecks.rows(table + behind))
    }

    @Test fun readsARowWithHeadingsInside() {
        fun card(top: Int, leaves: String, from: String) = listOf(
            HelperChecks.Cell("DEPARTURE", 100, top, 300, top + 20), HelperChecks.Cell(leaves, 100, top + 25, 180, top + 55), HelperChecks.Cell(from, 190, top + 25, 300, top + 55),
            HelperChecks.Cell("ARRIVAL", 400, top, 600, top + 20), HelperChecks.Cell("23:00", 400, top + 25, 480, top + 55), HelperChecks.Cell("Heysham", 490, top + 25, 600, top + 55),
        )
        val rows = HelperChecks.rows(card(0, "19:15", "Douglas") + card(100, "02:00", "Larne"))
        assertEquals(listOf("19:15 | Douglas | 23:00 | Heysham", "02:00 | Larne | 23:00 | Heysham"), rows)
    }

    @Test fun knowsWhenItHasNotTypedWhatItSays() {
        val said = "I've typed \"Hihow are you\". Shall I press Send?"
        val empty = listOf(Box("Message", ""))
        val typed = listOf(HelperChecks.Entry("Hi, how are you?", "Message"))
        // Said without doing it, and typed but lost since.
        assertTrue(HelperChecks.claimsWhatIsNotThere(said, empty, emptyList()))
        assertTrue(HelperChecks.claimsWhatIsNotThere(said, empty, typed))
        assertTrue(HelperChecks.claimsWhatIsNotThere(said, listOf(Box("Message", "See you soon")), emptyList()))
        assertTrue(HelperChecks.claimsWhatIsNotThere("I have typed that for you.", empty, emptyList()))
        // Really there, or somewhere that can't be seen.
        assertFalse(HelperChecks.claimsWhatIsNotThere(said, listOf(Box("Message", "Hi, how are you?")), typed))
        assertFalse(HelperChecks.claimsWhatIsNotThere(said, emptyList(), typed))
        assertFalse(HelperChecks.claimsWhatIsNotThere("I have typed: I'll be there at three. Shall I press Send?", emptyList(), listOf(HelperChecks.Entry("I'll be there at three", ""))))
        // An address leaves its box, and none of these say anything has been typed.
        assertFalse(HelperChecks.claimsWhatIsNotThere("I've typed \"sue@example.com\".", listOf(Box("To", ""), Box("Subject", "")), listOf(HelperChecks.Entry("sue@example.com", "To"))))
        for (other in listOf("I've put it on the screen for you.", "You've typed \"Hi\".", "I've typed it and sent it.", "I haven't typed it yet."))
            assertFalse(other, HelperChecks.claimsWhatIsNotThere(other, empty, emptyList()))
    }

    @Test fun waitsToHearWhatItSaysItTyped() {
        assertFalse(HelperChecks.claimIsWhole("I've typed \"Hi. How"))
        assertTrue(HelperChecks.claimIsWhole("I've typed \"Hi. How are you?\""))
        assertFalse(HelperChecks.claimIsWhole("I've typed it"))
        assertTrue(HelperChecks.claimIsWhole("I've typed it for you."))
    }

    @Test fun aRowKeepsItsStatusButNotTheToolbar() {
        val toolbar = List(4) { HelperChecks.Cell("See $it tabs", it * 200, 0, it * 200 + 150, 40, button = true) }
        val rows = HelperChecks.rows(
            toolbar + row(100, "Tab one", "Tab two", "Tab three") + row(200, "Leaves", "From", "To") + row(300, "19:15", "Douglas", "Heysham") +
                HelperChecks.Cell("Cancelled", 700, 275, 850, 312) + row(400, "02:15", "Heysham", "Douglas"),
        )
        assertEquals(listOf("Leaves | From | To", "19:15 | Douglas | Heysham | Cancelled", "02:15 | Heysham | Douglas"), rows)
    }

    @Test fun mostThingsAreNotATable() {
        assertEquals(emptyList<String>(), HelperChecks.rows(row(0, "Gmail", "Chrome", "Photos") + row(100, "WhatsApp", "Maps", "Phone")))
        assertEquals(emptyList<String>(), HelperChecks.rows(row(0, "Sue Smith", "14:36") + row(100, "Bob", "09:12")))
        assertEquals(emptyList<String>(), HelperChecks.rows(emptyList()))
    }

    @Test fun findsWordsOnAPage() {
        val page = listOf("Sailings", "Heysham", "13:55", "Douglas", "17:40", "Isle of Man", "19:15", "Heysham", "23:00", "We sail at 19:15 most evenings of the year")
        assertEquals(6, HelperChecks.findWords("19:15", page).first())
        assertEquals(0, HelperChecks.findWords("sailings", page).first())
        // From different things in the same row.
        assertEquals(6, HelperChecks.findWords("19:15 Heysham", page).first())
        assertEquals(emptyList<Int>(), HelperChecks.findWords("Belfast", page))
        assertEquals(emptyList<Int>(), HelperChecks.findWords("19:15 Belfast", page))
        assertEquals(emptyList<Int>(), HelperChecks.findWords("", page))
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
        assertTrue(HelperPrompt.box("Subject", BoxNews.LeftEmpty("Compose email")).contains("still looks EMPTY"))
        assertTrue(HelperPrompt.pressed("Send", false, "Gmail", "Attach files").contains("\"Attach files\" rather than"))
        assertFalse(HelperPrompt.pressed("Send", false, "Gmail", null).contains("rather than"))
    }
}
