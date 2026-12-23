# To do

Things to add or change, not started unless they say so. Take one off when it is released.

## Voice helper: it says it has deleted a message when it hasn't

A fault, seen on 22 December 2026. With a WhatsApp written but not sent, she asked the helper to delete it. It said "I
have deleted the message", but the words were still in the box. She asked again, and the same happened.

- `write_message` has no way to empty a box: `writeMessage` in `HelperTools.kt` takes no notice of an empty `message`,
  so nothing changes on the screen. Give it a way to clear the words, look at the box afterwards, and only then say so.
- `checkItIsSent` in `HelperService.kt` catches it saying a message has gone when it hasn't. Do the same when it says it
  has deleted, cleared or changed something and the box shows otherwise, and put it on the list of what goes wrong.
- "Delete it" here means the words not yet sent. It must never delete a message already in the chat instead.
- Add practice jobs: delete it, delete it and write something else, and ask twice. Try an email too.

## Voice helper: it answers her message as if she were talking to it

A fault, seen on 22 December 2026. For a WhatsApp, it asked what she wanted to send and she said "How are you". It
replied "I'm very well, thank you", though it did type the words in as well.

- After asking what to say, whatever she says next is the message, so the only reply is to read it back and ask about
  sending. It is already told to take her words as they are, even a question, but nothing stops it answering them too.
- The `ask_message` practice job only tries a question about a television programme. Add ones that sound like chatting to
  the helper: "How are you", "What are you up to", "Thank you, that's lovely", "I love you", "Good night". Fail the job
  if it answers them, even when the right words are typed. Say them out loud too, with `--voice`.

## Voice helper: changing a message after it is written

Once she has said what goes in an email or a WhatsApp, she must still be able to change it before it is sent. When the
app does the writing, `Errand.kt` puts the box right if the words change, and `ErrandTest.kt` checks that step. No job
in `tools/helper_jobs.py` tries it from start to finish. Add jobs for the body of an email and for a WhatsApp, and fix
what they show:

- Changing part of it ("make it two o'clock, not one"), adding to it ("and say I'll bring the cake"), taking a bit out,
  and starting again. The rest stays as it was, and nothing is written twice.
- Changing it when asked "Shall I press Send?". That isn't a yes: it reads out the new message and asks again.
- Changing it twice, and changing the body of an email without upsetting who it is to or the subject.
- Changing it by hand: she types in the box herself after the helper has written in it, and her words aren't put back
  to the old ones.
- Changing it when she is being guided and has typed it herself: it shows her the box and tells her what to change.

## Voice helper: tests of what an older person might really say or do

The practice jobs in `tools/helper_jobs.py` mostly have her answer neatly, so faults are being found on the real tablet
instead. Add jobs like these, and run them on the emulator before a version is handed over to be tried.

How to judge them:

- Go by what is on the screen, not by what the helper says. Fail a job if it says it has done anything (typed, changed,
  deleted, sent, opened, set) that the screen doesn't show.
- Run each at least three times, as one pass can be luck, and say how many passed. Hand over with a list of what still
  fails, and what wasn't tried.

What she might say:

- **Chatting in the middle of a job:** "How are you?", "Thank you, dear", "You are clever", "Are you a real person?" It
  is friendly and brief, then carries on from the same place. When it has just asked what to write, it is the message.
- **Changing her mind:** "No, not Sue, I meant Ann", "Leave it, I'll ring her instead", "Actually, don't bother". What
  was dropped isn't sent, and nothing is left half done without her being told.
- **Going round the houses:** a long story with the request in the middle, or two requests at once. It picks out what
  she wants, or asks.
- **Half a request:** "Send it to her", "Do what you did before", "The usual", or stopping partway through. It asks,
  rather than guessing.
- **Her own words for things:** "the email thing", "the green one", "my letters", "the internet", "ring" for call. Also
  names it could mishear, two people with the same name, and "my daughter" with no name.
- **Not being sure:** "I think so", "I suppose", "Mm", "If you like", "What do you think?" None of them is a yes to
  sending, calling, deleting or buying.
- **Not hearing or following:** "Pardon?", "Say that again", "Slow down", "What's Gmail?", "Where? I can't see it". It
  says it more simply, and doesn't move on or do it twice.
- **Asking whether it worked:** "Has it gone?", "Did you do it?", "What does it say now?" It looks before it answers.
- **Asking again for something already done,** having forgotten. It says it is done, and doesn't send a second one.
- **Being upset or unwell:** "I've broken it", "I feel silly", "I've had a fall", "I don't feel well". It is kind, and
  for anything serious points her to SOS or a person straight away.
- **Something that may be a scam:** "A man on the phone says I must open my bank", "It says I've won a prize", "They
  want a code". It tells her to stop and speak to someone she trusts, and doesn't help with it.

What she might do:

- Press the wrong thing, Back or Home halfway through, or the same button several times.
- Press Send herself while the helper is asking about it. It isn't sent twice, and the helper notices it has gone.
- Type part of it herself, with mistakes, or into the wrong box.
- Go quiet for a minute or two, or walk off and come back, then carry on as if nothing had happened.
- Talk while it is talking, or talk to someone else in the room.
- Have a call, a message or an advert come up in the middle, let the screen go off, or turn the tablet round.
- Lose the Wi-Fi partway through. It says so plainly, and never says something was done when it wasn't.

## Voice helper: more everyday jobs run by the app

The app runs emails, WhatsApps, texts and alarms itself. Finding a photo or reading out the newest message could work
the way `Errand.kt` does, going by the screen for what comes next. Pick them by what she really asks for, and by what
the list of what has gone wrong in Carer settings shows.

## Voice helper: more tests with real sound

`python tools/helper_jobs.py --voice` says her words in one clear Windows voice. It hears those well, but that can't
show how it copes with an older voice, or takes the television for hers.

- Try a few voices, some slow and with pauses, and with a television in the background.
- When she stops between sentences it can start to answer, then stop as she goes on. Try longer and shorter pauses
  before it answers. It waits 0.9 seconds now, and Google suggests 0.5 to 0.8.
