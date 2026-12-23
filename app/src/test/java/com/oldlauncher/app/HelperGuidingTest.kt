package com.oldlauncher.app

import com.oldlauncher.app.helper.Consent
import com.oldlauncher.app.helper.HelperRules
import com.oldlauncher.app.helper.HelperRules.Thing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guiding her: the ring, one step done for her when she asks, and not taking its own words for hers. */
class HelperGuidingTest {
    private val chat = listOf(
        Thing(1, "Sue Smith", "button", "top right"),
        Thing(2, "Sue Smith picture, 14:36, Sue Smith, see you soon", "button", "left side"),
        Thing(3, "Message", "text box", "bottom"),
        Thing(4, "Send", "button", "bottom right"),
        Thing(5, "Send me the photo when you can", "text", "right side"),
        Thing(6, "Close", "button", "top left"),
        Thing(7, "Close tab", "button", "top right"),
    )

    @Test fun aQuestionCanBeWhatSheWantsToWrite() {
        for (said in listOf("What would you like to say?", "What would you like the subject to be?", "That's the address in. What should the message say?", "Tell me what you'd like to write.", "What would you like me to put?"))
            assertTrue(said, HelperRules.asksWhatToWrite(said))
        for (said in listOf("What would you like help with today?", "Shall I press Send?", "Who would you like to write to?", "What would you like me to search for in the email?", ""))
            assertFalse(said, HelperRules.asksWhatToWrite(said))
        for (said in listOf("Can you look that up", "Google how many episodes there are", "look it up please", "Can you find out for me", "Search for it"))
            assertTrue(said, HelperRules.asksToLookUp(said))
        for (said in listOf("How many episodes are there in Game of Thrones?", "No, don't look it up", "Look at the garden, it's lovely", "Put it in the message"))
            assertFalse(said, HelperRules.asksToLookUp(said))
    }

    @Test fun knowsWhenItAsksWhichWay() {
        assertTrue(HelperRules.asksWhichWay("Would you like me to do that for you, or would you like to be guided through it?"))
        assertTrue(HelperRules.asksWhichWay("Would you like me to do it for you, or guide you through it?"))
        assertFalse(HelperRules.asksWhichWay("I'll guide you through it. Press Gmail."))
    }

    @Test fun noticesWhenItOnlySaysItWill() {
        for (said in listOf("I'll scroll up to check the older messages in the chat.", "None there. Let me have a look further up.", "I\u2019m going to search for that now."))
            assertTrue(said, HelperRules.saysItWill(said))
        for (said in listOf("Let me know what you'd like to write.", "Shall I look further?", "I'll check it when you've typed it.", "I'll scroll up. There it is, a picture of the beach.", "Press the To box.", ""))
            assertFalse(said, HelperRules.saysItWill(said))
    }

    @Test fun ringsWhatItAsksHerToPress() {
        assertEquals(4, HelperRules.meantBy("That looks lovely. Now press the Send button, on the right.", chat))
        assertEquals(3, HelperRules.meantBy("Please press the text box at the bottom where it says Message.", chat))
        assertEquals(7, HelperRules.meantBy("Press \"Close tab\" at the top.", chat))
        assertEquals(9, HelperRules.meantBy("Please press the \"TAKE ME TO GMAIL\" button at the bottom.", listOf(Thing(9, "TAKE ME TO GMAIL", "button", "bottom"))))
        val email = listOf(Thing(1, "To", "text box", "top"), Thing(2, "Subject", "text box", "top"))
        assertEquals(1, HelperRules.meantBy("Please press the box that says To, near the top of the screen.", email))
        assertEquals(1, HelperRules.meantBy("Press the To box.", email))
        assertNull(HelperRules.meantBy("Press it to carry on.", email))
        // The last thing asked is what counts.
        assertEquals(4, HelperRules.meantBy("You pressed Message. Press Send when you're happy with it.", chat))
    }

    @Test fun ringsNothingUnlessItIsSure() {
        // Her name is at the top of the chat and in the list too.
        assertNull(HelperRules.meantBy("Tap on the name Sue Smith.", chat))
        assertEquals(1, HelperRules.meantBy("Press Sue Smith at the top right.", chat))
        assertNull(HelperRules.meantBy("Press the green one.", chat))
        assertNull(HelperRules.meantBy("Shall I press Send?", chat))
        assertNull(HelperRules.meantBy("I'm pressing Send now.", chat))
        assertNull(HelperRules.meantBy("Don't press Send yet.", chat))
        assertNull(HelperRules.meantBy("Your message is ready to send.", chat))
    }

    @Test fun noOffersToDoItOnceSheIsGuided() {
        assertTrue(HelperRules.offersToDoIt("That looks right. Shall I press Send"))
        assertTrue(HelperRules.offersToDoIt("Would you like me to do it for you, or"))
        assertTrue(HelperRules.offersToDoIt("Do you want me to send it now?"))
        assertFalse(HelperRules.offersToDoIt("Would you like me to read it back to you?"))
        assertFalse(HelperRules.offersToDoIt("Press Send when you're happy with it."))
        assertFalse(HelperRules.offersToDoIt("What would you like to say to Sue?"))
    }

    @Test fun doesOneStepWhenAsked() {
        for (said in listOf("Can you close this article?", "Tap them", "Could you type how are you doing today?", "You press it please", "Please open it"))
            assertTrue(said, HelperRules.asksForStep(said))
        for (said in listOf("Can you guide me through messaging Sue?", "Can you show me how to open it?", "I pressed it", "How are you?", "Can you highlight it?", "Yes", "Hello Sue, are you coming to tea?"))
            assertFalse(said, HelperRules.asksForStep(said))
    }

    @Test fun knowsWhenItHasSaidWhatToType() {
        assertTrue(HelperRules.saysWhatToType("Press the To box and type in sue@example.com."))
        assertFalse(HelperRules.saysWhatToType("Press the box that says Message, to type in it."))
        assertFalse(HelperRules.saysWhatToType("Press the Subject box."))
        assertFalse(HelperRules.saysWhatToType("What would you like to type to Sue?"))
    }

    @Test fun atTheEndOfAPageItLooksTheOtherWay() {
        assertTrue("scroll up before" in HelperRules.noFurther("down"))
        assertTrue("scroll down before" in HelperRules.noFurther("up"))
        assertTrue("scroll left before" in HelperRules.noFurther("right"))
    }

    @Test fun readsThePageSheHasOpenBeforeSearching() {
        assertTrue(HelperRules.isAboutPage("Steam Packet last boat from Douglas tomorrow", "steam-packet.com/sailing-status"))
        assertTrue(HelperRules.isAboutPage("natwest opening times", "https://www.natwest.com/"))
        assertFalse(HelperRules.isAboutPage("weather in Leeds today", "steam-packet.com/sailing-status"))
        assertFalse(HelperRules.isAboutPage("shepherd's pie recipe", "www.bbc.co.uk/news"))
    }

    @Test fun addsTheWwwASiteCantBeFoundWithout() {
        val sites = setOf("www.steam-packet.com", "bbc.co.uk", "www.bbc.co.uk")
        fun opened(url: String) = HelperRules.withWww(url) { it in sites }
        assertEquals("https://www.steam-packet.com/sailing-status", opened("https://steam-packet.com/sailing-status"))
        assertEquals("https://www.steam-packet.com/", opened("https://www.steam-packet.com/"))
        assertEquals("https://bbc.co.uk/news", opened("https://bbc.co.uk/news"))
        // Nothing can be found while the internet is off, so it is left as it was.
        assertEquals("https://nowhere.example/a", opened("https://nowhere.example/a"))
        assertEquals("http://10.0.2.2:8765/chat.html", opened("http://10.0.2.2:8765/chat.html"))
        assertTrue(HelperRules.didNotLoad("This site can't be reached DNS_PROBE_FINISHED_NXDOMAIN"))
        assertFalse(HelperRules.didNotLoad("Sailing Status, Steam Packet"))
    }

    @Test fun neverReadsOutItsOwnInstructions() {
        assertTrue(HelperRules.readsOutOrders("Now, highlight Send (element 22) and say"))
        assertTrue(HelperRules.readsOutOrders("Highlight Send and tell her it is ready"))
        // Oddly put, but she can follow it, and cutting it off leaves her with half a sentence.
        assertFalse(HelperRules.readsOutOrders("Now highlight the Send button next to the message box and press it when you're ready"))
        assertFalse(HelperRules.readsOutOrders("Press Send when you're happy with it."))
        assertFalse(HelperRules.readsOutOrders("I'll highlight Send, then you can press it when you're ready."))
    }

    @Test fun tellsAPageFromSearchResults() {
        assertTrue(HelperRules.isOwnPage("steam-packet.com/sailing-status"))
        assertFalse(HelperRules.isOwnPage("google.com/search?q=boats"))
        assertFalse(HelperRules.isOwnPage("www.google.co.uk"))
        assertFalse(HelperRules.isOwnPage(""))
    }

    @Test fun believesHerWhenSheSaysItIsDone() {
        for (said in listOf("I've done that", "I have typed it", "It's there", "Done", "It's already in", "I did press it"))
            assertTrue(said, HelperRules.saysDone(said))
        for (said in listOf("I haven't done it", "I have no idea", "What have I done?", "I've got a question", "I have to find it first", "Not done yet"))
            assertFalse(said, HelperRules.saysDone(said))
    }

    @Test fun knowsItsOwnWords() {
        val said = "I've checked your chat with Sue, and there are no pictures from her there."
        assertTrue(HelperRules.isItsOwn("I've checked your chat with Sue and there are no pictures from her there", said, cutOff = false))
        // Cut off before it was heard, so it was never written down.
        assertTrue(HelperRules.isItsOwn("I'll scroll down for you now.", said, cutOff = true))
        assertTrue(HelperRules.isItsOwn("To close it, please press \"Close tab\" at the very top left of the screen.", said, cutOff = true))
        assertFalse(HelperRules.isItsOwn("I'll scroll down for you now.", said, cutOff = false))
        assertFalse(HelperRules.isItsOwn("Can you scroll down for me now?", said, cutOff = true))
        // Picking one of the things it offered, or saying yes.
        assertFalse(HelperRules.isItsOwn("Pictures from her", said, cutOff = false))
        assertFalse(HelperRules.isItsOwn("Yes", said, cutOff = true))
    }

    @Test fun anAnswerInTheWordsOfTheQuestionIsHers() {
        val asked = "It says \"Catching up\". Would you like to leave it as it is, or change it?"
        assertFalse(HelperRules.isItsOwn("Leave it as it is.", asked, cutOff = false))
        assertTrue(HelperRules.isItsOwn("Would you like to leave it as it is", asked, cutOff = false))
        assertTrue(HelperRules.isItsOwn("Would you like to leave it as it is, or change it?", asked, cutOff = false))
        // Not once it has gone on to say something else.
        assertTrue(HelperRules.isItsOwn("Leave it as it is.", "$asked I'll leave it as it is.", cutOff = false))
    }

    @Test fun sayingItIsHighlightedMeansARing() {
        val email = listOf(Thing(1, "To", "text box", "top"), Thing(2, "Subject", "text box", "top"), Thing(3, "Name, number, @username", "text box", "top"))
        for (said in listOf("I have highlighted the subject box for you to type in now.", "I've highlighted the box for you.", "There's a yellow ring round it.", "Please select Tom from the list of results below."))
            assertTrue(said, HelperRules.asksHerToPress(said))
        for (said in listOf("I haven't highlighted it yet.", "The Back button can't be highlighted.", "Shall I highlight it?", "The highlight of the day was the parade.", "Pick up the phone if it rings."))
            assertFalse(said, HelperRules.asksHerToPress(said))
        assertEquals(2, HelperRules.meantBy("I have highlighted the subject box for you to type in now.", email))
        assertEquals(4, HelperRules.meantBy("Now highlight the Send button next to the message box and press it.", chat))
        // "Name" is an everyday word.
        assertNull(HelperRules.meantBy("Now press on Tom's name in the list below.", email))
    }

    @Test fun knowsWhenSheWantsToSeeSomething() {
        for (said in listOf("Can you show me them?", "Could you show me the table?", "But it's gone. Can you show it?", "I can't see it", "Can you show me?"))
            assertTrue(said, HelperRules.asksToSee(said))
        for (said in listOf("Show me how to do it", "What time is the last boat?", "Guide me through it", "I'll see it tomorrow"))
            assertFalse(said, HelperRules.asksToSee(said))
    }

    @Test fun believesHerWhenSheSaysItIsRight() {
        for (said in listOf("That's correct.", "Okay, I've typed it in and it's correct.", "Leave it as it is", "It's fine", "Yes, that's right"))
            assertTrue(said, HelperRules.saysRight(said))
        for (said in listOf("That's not right", "Is that right?", "It's on the right", "What's right?", "It's right but change the time", "Is it on the left and right"))
            assertFalse(said, HelperRules.saysRight(said))
    }

    @Test fun doesNotAskAgainForWhatGoesInABox() {
        for (said in listOf("Who would you like to send it to?", "Press the box below, and let me know what you'd like to say.", "Tell me who it's for."))
            assertTrue(said, HelperRules.hasAskedFor(said))
        assertFalse(HelperRules.hasAskedFor("Press the Subject box."))
    }

    @Test fun doItForMeIsAYesToACallButNotToSending() {
        fun agreed(question: String, answer: String, label: String) = Consent().run {
            startsAnswering(question)
            hears(answer)
            covers(label, 1000)
        }
        val call = "Before I call Tom, would you like me to do it for you, or guide you through it?"
        assertTrue(agreed(call, "Do it for me.", "Call Tom"))
        assertFalse(agreed(call, "Guide me through it.", "Call Tom"))
        assertFalse(agreed(call, "Yes", "Call Tom"))
        assertFalse(agreed("Would you like me to send the message for you, or guide you through it?", "Do it for me.", "Send"))
        assertFalse(agreed("Would you like me to send the message for you, or guide you through it?", "Do it for me.", "Call Tom"))
    }

    @Test fun itsOwnQuestionIsNoYes() {
        fun agreed(question: String, answer: String) = Consent().run {
            startsAnswering(question)
            hears(answer)
            covers("Send", 1000)
        }
        assertFalse(agreed("Your message is ready. Shall I press Send?", "Press Send."))
        assertTrue(agreed("Your message is ready. Shall I press Send?", "Yes, press Send"))
        assertTrue(agreed("Your message is ready. Shall I press Send?", "Yes"))
        assertTrue(agreed("You've typed your message.", "Can you press Send for me?"))
        assertFalse(agreed("You've typed your message.", "Should I press Send?"))
        // Saying it won't send it is no question about sending it, and a yes to one thing or another says neither.
        assertFalse(agreed("I won't send the message. Would you like me to leave it here, or shall we do something else?", "Yes, that's right, carry on"))
        assertFalse(agreed("I won't send it yet. Is that all right?", "Yes"))
        assertFalse(agreed("Shall I press Send, or would you like to change it?", "Yes"))
        assertTrue(agreed("Shall I press Send, or would you like to change it?", "Yes, send it"))
        assertTrue(agreed("I haven't sent it yet. Shall I press Send?", "Yes please"))
    }

    @Test fun aYesThatCameToNothingStillStands() {
        val consent = Consent()
        consent.startsAnswering("Shall I press Send?")
        consent.hears("Yes.")
        assertTrue(consent.covers("Send", 1000))
        // Stopped by her saying more, before anything was pressed.
        consent.giveBack(500)
        consent.hears(" Press Send.")
        assertTrue(consent.covers("Send", 3000))
        // It was pressed this time, so it isn't pressed again.
        consent.giveBack(3500)
        assertFalse(consent.covers("Send", 4000))
    }
}
