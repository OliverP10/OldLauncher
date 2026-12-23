package com.oldlauncher.app

import com.oldlauncher.app.helper.Box
import com.oldlauncher.app.helper.BoxNews
import com.oldlauncher.app.helper.BoxWatch
import com.oldlauncher.app.helper.Errand
import com.oldlauncher.app.helper.Errand.Kind
import com.oldlauncher.app.helper.HelperChecks
import com.oldlauncher.app.helper.HelperRules
import com.oldlauncher.app.helper.Part
import com.oldlauncher.app.helper.Scene
import com.oldlauncher.app.helper.Seen
import com.oldlauncher.app.helper.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Changing or deleting a message once it is written, and what the helper says about it. */
class MessageChangesTest {
    private fun chat(typed: String) = Scene(
        Errand.WHATSAPP, false,
        listOf(Seen(1, "Sue", "button", "top"), Seen(2, "Message $typed", "text box", "bottom", Box("Message", typed)), Seen(3, "Send", "button", "bottom right")),
    )
    private fun email(message: String) = Scene(
        Errand.GMAIL, false,
        listOf(
            Seen(1, "Send", "button", "top right"), Seen(2, "To", "text box", "top", Box("To", "sue@example.com")),
            Seen(3, "Subject", "text box", "top", Box("Subject", "Lunch")), Seen(4, message, "text box", "middle", Box(if (message.isEmpty()) "Compose email" else "", message)),
        ),
    )
    private fun toSue(message: String) = Errand(Kind.CHAT, guiding = false, who = "Sue", message = message, opened = true).done(Part.MESSAGE, message)

    @Test fun wordsTakenOutAreTakenOutThoughTheRestIsThere() {
        val fill = toSue("Lunch is at one on Sunday").saying(Part.MESSAGE, "Lunch is at one").next(chat("Lunch is at one on Sunday")) as Step.Fill
        assertEquals("Lunch is at one", fill.words)
        assertEquals("Lunch is at one on Sunday", fill.now)
    }

    @Test fun aChangeIsMadeOnceEachTime() {
        var job = toSue("At one").saying(Part.MESSAGE, "At two")
        assertEquals("At two", (job.next(chat("At one")) as Step.Fill).words)
        job = job.done(Part.MESSAGE, "At two")
        assertTrue(job.next(chat("At two")) is Step.Send)
        job = job.saying(Part.MESSAGE, "At one")
        assertEquals("At one", (job.next(chat("At two")) as Step.Fill).words)
    }

    @Test fun whatSheAltersByHandIsKept() {
        val job = toSue("Lunch is at one")
        assertTrue(job.next(chat("Lunch is at two, love Nan")) is Step.Send)
        assertTrue(job.alteredByHand(Part.MESSAGE, "Lunch is at two, love Nan"))
        assertTrue(job.alteredByHand(Part.MESSAGE, "Lunch"))
        assertFalse(job.alteredByHand(Part.MESSAGE, "Lunch is at one."))
        assertFalse(job.alteredByHand(Part.MESSAGE, ""))
    }

    @Test fun changingTheMessageLeavesTheRestOfAnEmail() {
        val job = Errand(Kind.EMAIL, guiding = false, address = "sue@example.com", subject = "Lunch", message = "At one", opened = true)
            .done(Part.SUBJECT, "Lunch").done(Part.MESSAGE, "At one").saying(Part.MESSAGE, "At two")
        assertEquals(Part.MESSAGE, (job.next(email("At one")) as Step.Fill).part)
        val send = job.done(Part.MESSAGE, "At two").next(email("At two")) as Step.Send
        assertEquals(mapOf(Part.TO to "sue@example.com", Part.SUBJECT to "Lunch", Part.MESSAGE to "At two"), send.written)
    }

    @Test fun deletedWordsHaveToGoBeforeAnythingElse() {
        val job = toSue("How are you").without(Part.MESSAGE)
        assertNull(job.message)
        val fill = job.next(chat("How are you")) as Step.Fill
        assertNull(fill.words)
        assertEquals("How are you", fill.now)
        assertEquals("", (job.done(Part.MESSAGE).next(chat("")) as Step.Fill).now)
        assertEquals("Message", job.boxFor(Part.MESSAGE, chat("How are you"))?.box?.name)
        assertEquals("At one", job.copy(kind = Kind.EMAIL).boxFor(Part.MESSAGE, email("At one"))?.box?.typed)
    }

    @Test fun guidedSheIsShownWhatToChange() {
        val job = Errand(Kind.CHAT, guiding = true, who = "Sue", message = "At one", opened = true)
        assertTrue(job.next(chat("At half one")) is Step.Send)
        val change = job.saying(Part.MESSAGE, "At two", "At one")
        assertEquals("At two", (change.next(chat("At one")) as Step.Fill).words)
        assertTrue(change.next(chat("At two.")) is Step.Send)
        assertTrue(change.done(Part.MESSAGE).next(chat("At two o'clock")) is Step.Send)
        // Changed before she has typed any of it, it is simply what to type.
        assertEquals(emptySet<Part>(), Errand(Kind.CHAT, guiding = true).saying(Part.MESSAGE, "At two").changed)
    }

    @Test fun emptyingABoxIsOnlyNewsWhenItWasWanted() {
        fun news(expected: String?): BoxNews? = BoxWatch("Message", "How are you", "Message").run {
            this.expected = expected
            update(0, "How are you", "Message") { null }
            update(1000, "", "Message") { null }
            update(2500, "", "Message") { null }
        }
        assertEquals(BoxNews.Emptied, news(""))
        assertFalse(news(null) == BoxNews.Emptied)
    }

    @Test fun sayingItHasBeenDeletedIsNoticed() {
        listOf(
            "I have deleted the message.", "I\u2019ve deleted that for you.", "I have deleted the message, Nan. Anything else?", "The message has been deleted.", "I've now cleared the box.",
            "I've removed all of the text.", "That message has now been removed.", "Okay. I have deleted it.", "The words have gone.", "I've got rid of it.",
        ).forEach { assertTrue(it, HelperRules.saysCleared(it)) }
        listOf(
            "I haven't deleted it yet.", "Shall I delete the message?", "Once I have deleted it, I'll tell you.", "I've deleted the bit about Sunday.", "The message has gone to Sue.",
            "I've deleted that and written \"At two\" instead.", "It has gone through.", "I have written the message.", "I've deleted the", "I've removed the photo.",
        ).forEach { assertFalse(it, HelperRules.saysCleared(it)) }
        assertTrue(HelperRules.saysChanged("I've changed it to two o'clock."))
        assertFalse(HelperRules.saysChanged("Shall I say I've changed it?"))
    }

    @Test fun answeringWhatIsToBeWrittenIsNoticed() {
        listOf(
            "I'm very well, thank you. " to "How are you", "I\u2019m very well thank you, Nan." to "How are you?", "Oh, I'm doing well, thank you! And you?" to "How are you",
            "You're very welcome." to "Thank you dear", "I love you too, Nan." to "I love you", "Good night, sleep well." to "Night night darling", "That's very kind of you." to "You are wonderful",
            "I'm just here, ready to help you." to "What are you up to", "I'm so sorry to hear that." to "I've not been well",
        ).forEach { (said, her) -> assertTrue(said, HelperRules.answersHer(said, her)) }
        listOf(
            "I've written \"How are you\". Shall I press Send?" to "How are you", "Good night, and sleep well. Shall I press Send?" to "Good night and sleep well", "It says: How are you?" to "How are you",
            "Thank you, Nan. I've put that in." to "At one", "I'm happy to put that in." to "How are you", "Lovely. It says \"I love you\"." to "I love you", "Right, I'm just putting that in." to "Hello",
        ).forEach { (said, her) -> assertFalse(said, HelperRules.answersHer(said, her)) }
    }

    @Test fun aQuestionForAFriendIsNotForTheHelper() {
        val her = "How many episodes are there in Game of Thrones?"
        assertTrue(HelperRules.passesOver("I'll just check that for you. There are", her, false))
        assertTrue(HelperRules.passesOver("There are seventy-three episodes in total", her, false))
        assertFalse(HelperRules.passesOver("There are", her, false))
        assertFalse(HelperRules.passesOver("Lovely, I'll put that in for you now, Nan.", her, false))
        // It said it would, and didn't.
        assertTrue(HelperRules.passesOver("Lovely, I'll put that in.", her, true))
        for (it in listOf("Um", "Hang on a minute", "I don't know what to say", "What should I put?", "Oh never mind", "Pardon?", "Can you google how many episodes there are", "No")) {
            assertFalse(it, HelperRules.passesOver("Take your time, Nan. There's no hurry at all.", it, true))
        }
        for (it in listOf("What do you think of the new curtains?", "Are you coming on Sunday", "I don't like it here", "Yes I'd love to come")) assertTrue(it, HelperRules.passesOver("That sounds lovely, Nan, tell me more.", it, true))
    }

    @Test fun goodbyeCanBeTheMessage() {
        listOf("Goodbye", "Bye bye", "Good night", "Night night", "Bye for now").forEach { assertTrue(it, HelperRules.isFarewell(it)) }
        listOf("Stop", "Turn off", "Stop the helper", "That's all").forEach { assertFalse(it, HelperRules.isFarewell(it)) }
        assertTrue(HelperRules.asksWhatToWrite("What would you like to say?"))
        assertTrue(HelperRules.asksWhatToWrite("What would you like to send to Sue?"))
    }

    @Test fun aYesWithAChangeIsNotAYes() {
        listOf("Yes, but make it two o'clock", "Yes but change it", "Actually make it two", "Yes, and add love Nan", "Yes, but take off the last bit", "I suppose so", "I think so", "Maybe", "If you think so").forEach { assertFalse(it, HelperRules.agrees(it)) }
        listOf("Yes please", "Yes, press send", "Go on then", "Yes, that's right", "Yes dear, send it").forEach { assertTrue(it, HelperRules.agrees(it)) }
    }

    @Test fun aSentMessageIsFoundInTheChat() {
        assertTrue(HelperRules.hasWords("You, Lunch is at one on Sunday. 10:24 Delivered", "lunch is at one on Sunday"))
        assertFalse(HelperRules.hasWords("Lunch is at one", "lunch is at one on Sunday"))
        assertFalse(HelperRules.hasWords("Goodness", "good"))
        assertFalse(HelperRules.hasWords("Anything", ""))
    }

    @Test fun theSameMessageAgainIsNoticed() {
        assertTrue(HelperRules.sameMessage("lunch is at one on Sunday", "Lunch is at one on Sunday."))
        assertFalse(HelperRules.sameMessage("lunch is at two on Sunday", "Lunch is at one on Sunday."))
        assertFalse(HelperRules.sameMessage("Good night", "Good morning"))
        assertFalse(HelperRules.sameMessage(null, "Good morning"))
        assertFalse(HelperRules.sameMessage("", ""))
    }

    @Test fun aMisheardNumberIsAskedForAgain() {
        listOf("20770900123", "207-709-00123", "0770900123", "07700 9001234").forEach { assertTrue(it, HelperRules.misheardNumber(it)) }
        listOf("07700 900123", "+447700900123", "01624 650000", "0800 1111", "650000", "999", "5550123", "Sue", "sue1234567890@example.com").forEach { assertFalse(it, HelperRules.misheardNumber(it)) }
        assertEquals("07700 900 123", HelperRules.inParts("07700-900123"))
        assertEquals("999", HelperRules.inParts("999"))
    }

    @Test fun anAnswerToTheHelperIsNotWritten() {
        listOf("You do it.", "Not yet.", "No, not yet", "Carry on.", "Press Send.", "Yes, press send", "Do it for me please").forEach { assertTrue(it, HelperRules.isAnswerToIt(it, it)) }
        listOf("How are you?", "Yes", "No", "Go on your own", "You do it so well", "Not yet, but soon").forEach { assertFalse(it, HelperRules.isAnswerToIt(it, it)) }
        assertFalse(HelperRules.isAnswerToIt("Not yet", "Tell her not yet"))
        assertFalse(HelperRules.isAnswerToIt("Carry on", "Say carry on"))
    }

    @Test fun whatSheWasAskedIsAskedAgainOverATelevision() {
        assertEquals("Shall I do it for you, or guide you through it?", HelperRules.lastQuestion("I can help with that. Shall I do it for you, or guide you through it?"))
        listOf("", "I've sent it.", "Hello Nan. What would you like help with today?").forEach { assertNull(HelperRules.lastQuestion(it)) }
    }

    @Test fun askingHerToPressSendIsNoticed() {
        listOf("Please tap Send to finish sending your message.", "Now press the green Send button.").forEach { assertTrue(it, HelperRules.asksHerToSend(it)) }
        listOf("Shall I press Send?", "Please press Messages.", "Press the box, and we'll send it after.").forEach { assertFalse(it, HelperRules.asksHerToSend(it)) }
    }

    @Test fun noToSendingIsNotNoToTheWords() {
        listOf("No.", "No, not yet", "Not yet.", "No, don't send it yet", "Wait a minute").forEach { assertTrue(it, HelperRules.isOnlyNo(it)) }
        listOf("No, delete it", "Take that out", "No, get rid of it", "No, make it two o'clock", "").forEach { assertFalse(it, HelperRules.isOnlyNo(it)) }
    }
}
