package com.oldlauncher.app

import com.oldlauncher.app.helper.HelperRules.Newest
import com.oldlauncher.app.helper.Box
import com.oldlauncher.app.helper.BoxNews
import com.oldlauncher.app.helper.BoxWatch
import com.oldlauncher.app.helper.HelperChecks
import com.oldlauncher.app.helper.HelperRules
import com.oldlauncher.app.helper.Errand
import com.oldlauncher.app.helper.Errand.Kind
import com.oldlauncher.app.helper.Part
import com.oldlauncher.app.helper.Scene
import com.oldlauncher.app.helper.Seen
import com.oldlauncher.app.helper.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Working through an email, a WhatsApp or a text, going by what is on the screen. */
class ErrandTest {
    private fun box(id: Int, name: String, typed: String = "", where: String = "top") = Seen(id, "$name $typed".trim(), "text box", where, Box(name, typed))
    private fun button(id: Int, label: String, where: String = "top right") = Seen(id, label, "button", where)
    private fun text(id: Int, label: String, where: String = "middle") = Seen(id, label, "text", where)

    private val inbox = Scene(Errand.GMAIL, false, listOf(button(1, "Meet"), box(2, "Search in emails"), button(3, "Compose", "bottom left"), text(4, "Sue Smith")))
    private fun email(to: String = "", subject: String = "", message: String = "", chip: String? = null) = Scene(
        Errand.GMAIL, false,
        listOfNotNull(button(1, "Navigate up"), button(2, "Send"), chip?.let { text(9, "Recipients: $it,") }, box(3, "To", to), box(4, "Subject", subject), box(5, if (message.isEmpty()) "Compose email" else "", message)),
    )

    @Test fun anEmailIsWrittenAStageAtATime() {
        val job = Errand(Kind.EMAIL, guiding = false)
        val home = Scene("com.oldlauncher.app", true, listOf(button(1, "Gmail")))
        // Gmail is opened before anything is asked, however much of it she has said and whoever is doing it.
        val said = job.copy(address = "sue@example.com", subject = "Lunch", message = "At one")
        for (any in listOf(job, said, job.copy(guiding = true))) {
            assertEquals(Step.Open, any.next(home))
            assertEquals(3, (any.next(inbox) as Step.Press).id)
        }
        assertEquals("sue@example.com", (said.next(email()) as Step.Fill).words)
        // She has pressed Home part way through it.
        assertEquals(Step.Open, said.copy(opened = true).next(home))
        val to = job.next(email()) as Step.Fill
        assertEquals(Part.TO, to.part)
        assertNull(to.words)
        val sue = job.copy(who = "Sue", address = "sue@example.com")
        assertEquals("sue@example.com", (sue.next(email()) as Step.Fill).words)
        // The address leaves its box and shows as a name.
        assertEquals(Part.SUBJECT, (sue.next(email(chip = "Sue Smith")) as Step.Fill).part)
        assertEquals(Part.MESSAGE, (sue.next(email("sue@example.com", "Lunch")) as Step.Fill).part)
        val send = sue.next(email(subject = "Lunch", message = "At one", chip = "Sue Smith")) as Step.Send
        assertEquals("Send", send.label)
        assertEquals(mapOf(Part.TO to "Sue Smith", Part.SUBJECT to "Lunch", Part.MESSAGE to "At one"), send.written)
        assertEquals(Step.Sent, sue.copy(sending = true).next(inbox))
        assertEquals(Step.Sent, sue.copy(sending = true, sendIn = inbox.packageName).next(inbox))
        assertEquals(Step.Sent, sue.copy(sending = true, sendIn = inbox.packageName).next(home))
        // A timer that rings just as she presses Send hides the email, which may not have gone.
        assertEquals(Step.Lost, sue.copy(sending = true, sendIn = inbox.packageName).next(Scene("clock", false, emptyList())))
    }

    @Test fun whatIsWrittenIsPutRightOnlyWhenTheAppIsWritingIt() {
        val job = Errand(Kind.EMAIL, guiding = false, address = "sue@example.com", subject = "Lunch", message = "At two")
        val fill = job.next(email("sue@example.com", "Lunch", "At one")) as Step.Fill
        assertEquals("At two", fill.words)
        assertEquals("At one", fill.now)
        // Her own wording is hers.
        assertTrue(job.copy(guiding = true).next(email("sue@example.com", "Lunch", "At one")) is Step.Send)
    }

    @Test fun aPartSheWantsLeftIsLeft() {
        val job = Errand(Kind.EMAIL, guiding = true, settled = setOf(Part.SUBJECT))
        assertEquals(Part.MESSAGE, (job.next(email("sue@example.com")) as Step.Fill).part)
    }

    @Test fun nothingFamiliarIsLeftToGemini() {
        val job = Errand(Kind.EMAIL, guiding = true)
        assertEquals(Step.GoBack, job.next(Scene(Errand.GMAIL, false, listOf(button(1, "Navigate up"), text(2, "Lunch on Sunday")))))
        assertEquals(Step.Open, job.next(Scene("com.android.chrome", false, listOf(text(1, "News")))))
    }

    @Test fun anEmailWithOnlyToInSightIsStillAnEmail() {
        // How Gmail opens on the tablet: the keyboard is up, with people to choose from above it.
        fun opening(to: String = "", chip: String? = null) = email(to, chip = chip).let { all -> all.copy(things = all.things.filter { it.id !in 4..5 } + button(12, "Arthur Hughes")) }
        for (guiding in listOf(true, false)) for (opened in listOf(true, false)) {
            val job = Errand(Kind.EMAIL, guiding, opened = opened)
            assertEquals(Part.TO, (job.next(opening()) as Step.Fill).part)
            // Then the keyboard is closed for the subject, which isn't to be missed out.
            assertEquals(Step.Reveal, job.next(opening("sue@example.com")))
            assertEquals(Step.Reveal, job.next(opening(chip = "Sue Smith")))
        }
        assertTrue(Errand.isEmailOpen(opening()))
        assertFalse(Errand.isEmailOpen(inbox))
    }

    @Test fun anOldEmailLeftOpenIsNotTakenForANewOne() {
        assertFalse(Errand.isEmailBegun(email()))
        assertFalse(Errand.isEmailBegun(inbox))
        assertFalse(Errand.isEmailBegun(inbox.copy(things = inbox.things + box(9, "Search in emails", "Subject"))))
        assertTrue(Errand.isEmailBegun(email(chip = "Sue Smith")))
        assertTrue(Errand.isEmailBegun(email(subject = "Lunch")))
        assertTrue(Errand.isEmailBegun(email(message = "At one")))
        for (said in listOf("Can you finish this email for me", "I've got a new email open here", "Can you fill it in for me please", "The email's on the screen")) assertTrue(said, Errand.meansOpenEmail(said))
        for (said in listOf("Can you send an email", "Send an email to Sue. What are you doing this week?", "I'd like to email Oliver", "Do it for me")) assertFalse(said, Errand.meansOpenEmail(said))
    }

    @Test fun theAddressTypedIsChosenBeforeAnythingElse() {
        // As in the real Gmail, which has a button round the To box too, and shows no Subject until this is pressed.
        fun choosing(vararg rows: String) = Scene(Errand.GMAIL, false, listOf(button(1, "Navigate up"), button(2, "Send"), button(6, "sue@example.com"), box(3, "To", "sue@example.com")) + rows.mapIndexed { i, row -> button(20 + i, row) })
        for (guiding in listOf(true, false)) {
            val job = Errand(Kind.EMAIL, guiding, address = "sue@example.com", opened = true)
            assertEquals(20, (job.next(choosing("Add recipient, sue@example.com")) as Step.Press).id)
            // Only ever the one with that very address.
            assertEquals(21, (job.next(choosing("Sue Jones, asue@example.com", "Sue Smith, sue@example.com")) as Step.Press).id)
            assertEquals(Step.Reveal, job.next(choosing("Sue Jones, sue@example.com.au", "Sue Smith, sue@example.com, Ann, ann@example.com")))
        }
    }

    @Test fun whatTheKeyboardHidesIsBroughtBack() {
        val job = Errand(Kind.EMAIL, guiding = true, opened = true)
        val written = email("sue@example.com", "Lunch", "At one")
        assertEquals(Step.Reveal, job.next(written.copy(things = written.things.filter { it.label != "Send" })))
        assertEquals(Step.Reveal, job.next(written.copy(things = written.things.filter { it.box?.name != "Subject" })))
        assertEquals(Step.Sent, job.copy(sending = true).next(inbox))
        // The To box is still there, looking empty, but who it is to has gone off the top.
        assertEquals(Part.TO, (job.next(email(subject = "Lunch")) as Step.Fill).part)
        val seen = job.seeing(email(chip = "Sue Smith"))
        assertEquals(Part.MESSAGE, (seen.next(email(subject = "Lunch")) as Step.Fill).part)
        assertEquals("Sue Smith", seen.seeing(email(subject = "Lunch")).going)
        assertNull(seen.sendingTo("Mary").going)
    }

    @Test fun anEmailGoesOnlyToTheOneSheChangedItTo() {
        val sue = Errand(Kind.EMAIL, guiding = false, subject = "Lunch", message = "At one", opened = true).sendingTo("sue@example.com")
        val written = email(subject = "Lunch", message = "At one", chip = "Sue Smith")
        assertEquals("Sue Smith", (sue.seeing(written).next(written) as Step.Send).written[Part.TO])
        val ann = sue.seeing(written).sendingTo("ann@example.com")
        val step = ann.next(written) as Step.Readdress
        assertEquals("Sue Smith", step.to)
        assertEquals("At one", step.written[Part.MESSAGE])
        // The names can be out of sight, and a second one mustn't be put in beside the first.
        assertTrue(ann.next(email(subject = "Lunch", message = "At one")) is Step.Readdress)
        assertEquals("Ann", (ann.next(email(subject = "Lunch", message = "At one", chip = "Ann")) as Step.Send).written[Part.TO])
    }

    private val list = listOf(button(1, "New chat", "top left"), button(2, "Sue Smith picture, 14:36, Sue Smith, see you soon", "left side"), button(3, "Mary picture, 13:00, Mary, hello", "left side"))
    private fun chat(name: String, typed: String = "") = list + listOfNotNull(
        button(4, name, "top"), box(5, if (typed.isEmpty()) "Message" else "Message", typed, "bottom"), if (typed.isEmpty()) null else button(6, "Send", "bottom right"),
    )

    @Test fun aChatIsOnlyWrittenInWhenItIsWithTheRightPerson() {
        val job = Errand(Kind.CHAT, guiding = true, who = "Sue")
        assertEquals(Step.Open, job.next(Scene("com.oldlauncher.app", true, emptyList())))
        assertEquals(2, (job.next(Scene(Errand.WHATSAPP, false, list)) as Step.Press).id)
        // Mary's chat is open beside the list.
        assertEquals(2, (job.next(Scene(Errand.WHATSAPP, false, chat("Mary"))) as Step.Press).id)
        assertEquals(Part.MESSAGE, (job.next(Scene(Errand.WHATSAPP, false, chat("Sue Smith"))) as Step.Fill).part)
        assertEquals(6, (job.next(Scene(Errand.WHATSAPP, false, chat("Sue Smith", "Hello"))) as Step.Send).id)
        assertEquals(Step.Sent, job.copy(sending = true).next(Scene(Errand.WHATSAPP, false, chat("Sue Smith"))))
        assertEquals(Step.OpenChat, job.copy(guiding = false).next(Scene(Errand.WHATSAPP, false, chat("Mary"))))
        assertEquals(Step.Ask(Part.TO), Errand(Kind.CHAT, guiding = true).next(Scene(Errand.WHATSAPP, false, list)))
    }

    @Test fun someoneNotInTheListIsLookedFor() {
        val job = Errand(Kind.CHAT, guiding = true, who = "Vera")
        assertEquals(1, (job.next(Scene(Errand.WHATSAPP, false, list)) as Step.Press).id)
        val contacts = listOf(button(1, "Back"), text(2, "Select contact"), button(3, "Search"), button(4, "Mary"))
        assertEquals(3, (job.next(Scene(Errand.WHATSAPP, false, contacts)) as Step.Press).id)
        val look = listOf(button(1, "Back"), box(2, "Name, number, @username"), button(4, "Mary"))
        assertEquals("Vera", (job.next(Scene(Errand.WHATSAPP, false, look)) as Step.Search).words)
        val found = listOf(button(1, "Back"), box(2, "Name, number, @username", "vera"), button(7, "Vera Jones, Vera Jones"))
        assertEquals(7, (job.next(Scene(Errand.WHATSAPP, false, found)) as Step.Press).id)
    }

    @Test fun aTextNeedsEverythingBeforeItIsOpened() {
        val job = Errand(Kind.TEXT, guiding = false)
        val anywhere = Scene("com.oldlauncher.app", true, emptyList())
        assertEquals(Step.Ask(Part.TO), job.next(anywhere))
        assertEquals(Step.Ask(Part.MESSAGE), job.copy(who = "Mary").next(anywhere))
        val ready = job.copy(who = "Mary", address = "07700900123", message = "See you at three")
        assertEquals(Step.OpenChat, ready.next(anywhere))
        val picking = Scene("messages", false, listOf(button(1, "Send to 07700 900123")))
        assertEquals(1, (ready.copy(opened = true).next(picking) as Step.Press).id)
        val written = Scene("messages", false, listOf(button(2, "Send SMS")))
        assertEquals(2, (ready.copy(opened = true).next(written) as Step.Send).id)
        assertEquals(Step.Sent, ready.copy(opened = true, sending = true).next(Scene("messages", false, emptyList())))
    }

    @Test fun beingGuidedThroughATextGoesByTheHiddenBoxAndSend() {
        val job = Errand(Kind.TEXT, guiding = true)
        val home = Scene("com.oldlauncher.app", true, emptyList())
        assertEquals(Step.Ask(Part.TO), job.next(home))
        val known = job.sendingTo("Mary")
        assertEquals(Step.OpenChat, known.next(home))
        val open = known.copy(opened = true)
        val empty = Scene("messages", false, listOf(button(1, "Attach"), Seen(2, "Text message", "text box", "bottom"), button(3, "Emoji")))
        assertEquals(2, (open.next(empty) as Step.Fill).id)
        assertTrue(open.isTextEmpty(empty))
        val typed = empty.copy(things = empty.things + button(4, "Send SMS"))
        assertEquals(4, (open.next(typed) as Step.Send).id)
        assertTrue(open.isTextTyped(typed))
        assertFalse(open.isTextEmpty(typed))
        assertEquals(Step.Sent, open.copy(sending = true).next(empty))
        // The chat may only be slow to open.
        assertTrue(open.leavesFor(Step.OpenChat))
    }

    @Test fun askingForWhatIsNewestIsToldFromAskingForOneInParticular() {
        for ((said, what) in listOf(
            "Check for new texts" to Newest.TEXT, "Read my latest text message" to Newest.TEXT, "Have I had any messages from anybody" to Newest.ANY,
            "Check if I have received any messages" to Newest.ANY, "Any new WhatsApps?" to Newest.WHATSAPP, "Read the last email" to Newest.EMAIL, "Show me the latest photo" to Newest.PHOTO,
        )) assertEquals(said, what, HelperRules.newest(said))
        for (said in listOf("Any texts from Mary?", "Send a new text to Sue", "Reply to the last text", "Check the weather", "Is there a new email about the hospital", "Show me my photos", "Send Mary the last photo"))
            assertEquals(said, null, HelperRules.newest(said))
    }

    @Test fun whatSheTypedIsComparedWithWhatSheSaid() {
        val job = Errand(Kind.EMAIL, guiding = true, who = "Sue", address = "sue@example.com", message = "Lunch is at one on Sunday")
        assertEquals(true, job.matches(Part.TO, "sue@example.com"))
        assertEquals(false, job.matches(Part.TO, "sue@exmaple.com"))
        // Gmail turned it into her name.
        assertEquals(true, job.matches(Part.TO, "Sue Smith"))
        assertEquals(true, job.matches(Part.MESSAGE, "Hi, lunch is at one on sunday"))
        assertEquals(false, job.matches(Part.MESSAGE, "Lunc"))
        assertEquals(false, job.matches(Part.MESSAGE, "Lunch is at one"))
        assertNull(job.matches(Part.SUBJECT, "Lunch"))
        assertEquals(Part.MESSAGE, job.partFor(""))
        assertEquals(Part.TO, job.partFor("To"))
        assertNull(job.partFor("Search in emails"))
    }

    @Test fun whoseChatIsOpenIsFoundFromWhatSheSaid() {
        val sue = Scene(Errand.WHATSAPP, false, chat("Sue Smith"))
        assertEquals("Sue Smith", Errand.whoIsOpen(sue, "write to Sue Smith for me"))
        assertNull(Errand.whoIsOpen(sue, "write to Mary for me"))
        // Not with nowhere to write.
        assertNull(Errand.whoIsOpen(Scene(Errand.WHATSAPP, false, listOf(button(1, "Sue", "top"))), "write to Sue"))
    }

    @Test fun writingAMessageIsKnownByWhateverNameItComes() {
        assertEquals(Kind.EMAIL, Errand.kindOf("Guide me through sending an email"))
        assertEquals(Kind.TEXT, Errand.kindOf("Send a text to Mary about the email"))
        assertEquals(Kind.CHAT, Errand.kindOf("Write a WhatsApp message to Sue"))
        listOf("Reply to Joan's message saying yes please", "Text her back", "Answer that message").forEach { assertTrue(it, Errand.isReply(it)) }
        listOf("Check if Sue has replied", "Read the reply", "Has anyone messaged back", "Reply to the email", "Find the answer").forEach { assertFalse(it, Errand.isReply(it)) }
        for (other in listOf("Reply to the email from Sue", "Find the email about lunch", "Send a photo to Sue on WhatsApp", "Make the text bigger", "Set an alarm")) {
            assertNull(other, Errand.kindOf(other))
        }
    }

    @Test fun anEmailBeingWrittenIsRecognised() {
        assertTrue(Errand.isNewEmail(email()))
        assertFalse(Errand.isNewEmail(inbox))
        assertFalse(Errand.isNewEmail(Scene(Errand.WHATSAPP, false, chat("Sue"))))
    }

    @Test fun aPageStillLoadingLooksLikeNoEmail() {
        val job = Errand(Errand.Kind.EMAIL, guiding = true)
        assertTrue(job.leavesFor(job.next(Scene("com.android.chrome", false, emptyList()))))
        assertFalse(job.leavesFor(job.next(email())))
        assertFalse(Errand(Errand.Kind.TEXT, guiding = false).leavesFor(Step.OpenChat))
    }

    @Test fun aMisheardSurnameIsAskedAbout() {
        assertTrue(HelperRules.mayBe("Arthur Hews", "Arthur Hughes"))
        for (other in listOf("Arthur Smith", "Martha Hughes", "Arthur", "Arthur Hews")) assertFalse(other, HelperRules.mayBe("Arthur Hews", other))
        assertFalse(HelperRules.mayBe("Arthur", "Arthur Hughes"))
    }

    @Test fun sayingItIsTheWrongPersonIsNotTheMessage() {
        for (said in listOf("That's not Robert.", "No, not Arthur.", "That's the wrong person", "Wrong one.", "No, I said Robert", "I meant Robert", "It's not for Arthur", "No, that's not him")) assertTrue(said, HelperRules.saysWrongPerson(said))
        for (said in listOf("That's not a problem", "Hi, how are you?", "I said I would come at two", "It's not raining here today", "Tell him that's not Robert", "No", "Lunch is at one")) assertFalse(said, HelperRules.saysWrongPerson(said))
        assertFalse(Errand(Kind.CHAT, guiding = false, wrongPerson = true).sendingTo("Robert").wrongPerson)
    }

    @Test fun someoneOnlyInWhatsAppIsFoundInItsList() {
        fun find(who: String, things: List<Seen> = list) = Errand(Kind.CHAT, guiding = false, who = who).onlyChat(Scene(Errand.WHATSAPP, false, things))
        assertEquals(2, find("Sue")?.id)
        assertNull(find("Bill"))
        // Which of two is hers to say.
        assertNull(find("Sue", list + button(9, "Sue Jones picture, 12:00, Sue Jones, hi", "left side")))
    }

    @Test fun aMessageStillWaitingToGoIsSeen() {
        fun mark(vararg labels: String) = Errand.newestMark(Scene(Errand.WHATSAPP, false, labels.mapIndexed { i, l -> text(i, l) }))
        assertEquals("Pending", mark("Hi", "Read", "Hi again", "Pending"))
        assertEquals("Delivered", mark("Pending", "Hi", "Delivered"))
        // Only the mark itself, not somebody's words.
        assertNull(mark("Read this", "Have you sent it?"))
    }

    @Test fun askingWhatToDoNextIsHeard() {
        for (said in listOf("What should I do now?", "Okay, I've pressed the Back button. What should I do?", "What next?", "What do I press")) assertTrue(said, HelperRules.asksWhatNext(said))
        for (said in listOf("What time is it?", "What is on next week?", "Tell Sue what I did")) assertFalse(said, HelperRules.asksWhatNext(said))
    }

    @Test fun whoItIsToCanChange() {
        val sue = Errand(Kind.EMAIL, guiding = false).sendingTo("Sue")
        assertEquals("Sue", sue.who)
        assertNull(sue.address)
        // Before any address was known.
        assertEquals("Mary", sue.sendingTo("Mary").who)
        val known = sue.sendingTo("sue at example dot com")
        assertEquals("Sue", known.who)
        assertEquals("sue@example.com", known.address)
        assertEquals(known, known.sendingTo("sue@example.com"))
        // Someone else doesn't get Sue's address.
        assertNull(known.sendingTo("Mary").address)
        assertEquals("07700 900123", Errand(Kind.TEXT, guiding = false).sendingTo("07700 900123").address)
    }

    @Test fun addressesAsTheyAreSaid() {
        assertEquals("sue@example.com", Errand.addressIn("Sue at example dot com"))
        assertEquals("sue.smith@example.co.uk", Errand.addressIn("sue.smith@example.co.uk"))
        assertNull(Errand.addressIn("Sue"))
        assertNull(Errand.addressIn("Sue at work"))
    }

    @Test fun sheIsAnsweredSoonerOnceItIsAllThere() {
        val watch = BoxWatch("Subject", "", null).apply { expected = "Lunch on Sunday" }
        watch.update(0, "", "Subject") { null }
        assertNull(watch.update(1000, "lunch on", "Subject") { null })
        assertNull(watch.update(3500, "lunch on", "Subject") { null })
        assertNull(watch.update(4000, "lunch on sunday", "Subject") { null })
        assertEquals(BoxNews.Typed("lunch on sunday"), watch.update(5000, "lunch on sunday", "Subject") { null })
    }

    @Test fun aPageThatCannotBeReadIsNoticed() {
        // Chrome's own bars, at the top on a tablet or the bottom on some phones, and nothing else.
        assertTrue(HelperChecks.pageMissing(listOf(90, 90, 184, 184), 1600))
        assertTrue(HelperChecks.pageMissing(listOf(90, 1500), 1600))
        assertTrue(HelperChecks.pageMissing(emptyList(), 1600))
        assertFalse(HelperChecks.pageMissing(listOf(90, 184, 420), 1600))
    }

    @Test fun sayingSomethingIsNotThereIsNoticed() {
        listOf(
            "I've looked through the chat, Nan, but I can't see any pictures from Sue here.", "I couldn\u2019t find it.",
            "There aren't any pictures in this chat.", "There are no pictures here.", "The picture isn't in this chat.",
            "There are only text messages here, no pictures.", "None that I can see so far.",
        ).forEach { assertTrue(it, HelperRules.saysNotThere(it)) }
        listOf(
            "None that I can see so far. Let me look further up. Yes, here it is: a picture of the beach from Sue.",
            "I can't see any pictures. Still looking. I have found one! It is right there on your screen.", "No problem, here it is.", "Here is the picture of the beach.", "I can see it now.", "There is a picture from Sue. Can you see it?", "I found it further up.")
            .forEach { assertFalse(it, HelperRules.saysNotThere(it)) }
    }

    @Test fun sayingSomethingHasBeenSentIsNoticed() {
        listOf(
            "I have sent that message to Sue. Anything else I can help with?", "I\u2019ve now sent", "Your text message has now been sent.",
            "That's all been sent.", "Message sent!", "Your email is sent.", "It has gone to Sue.", "That email has now gone.",
        ).forEach { assertTrue(it, HelperRules.saysSent(it)) }
        listOf(
            "It hasn't been sent yet.", "Nothing has been sent yet.", "Shall I press Send?", "Has it been sent?", "Once it has been sent, I'll tell you.",
            "I've written a message to Sue. Shall I press Send?", "Would you like me to send it?", "The newest one is from Sue.",
        ).forEach { assertFalse(it, HelperRules.saysSent(it)) }
        assertTrue(HelperRules.saysItWill("Let's scroll up to look at the earlier messages."))
    }

    @Test fun aNumberHeardWithTheWordToInFrontIsPutRight() {
        assertEquals("07700900123", HelperRules.heardNumber("207-700-900123"))
        listOf("07700 900123", "+207700900123", "+44 7700 900123", "2077009001", "Sue", "sue207700900123@example.com").forEach { assertEquals(it, HelperRules.heardNumber(it)) }
    }
}
