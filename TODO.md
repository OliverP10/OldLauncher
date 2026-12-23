# To do

Things to add or change, not started unless they say so. Take one off when it is released.

## Play and pause tile: more useful

Asked for on 23 December 2026 (`MediaTile.kt`, `Media.kt`).

- Say "Nothing playing" when nothing is.
- Show what is playing whatever the size of the tile, by changing the sizes of the buttons and words to fit.
- When nothing is playing, have Play carry on with the last thing that was. Android passes the button to the app that
  played last, but that app may have been closed since, so the tile should remember which it was and open it if need be.
- To settle first: what Previous and Next should do when nothing is playing.

## Voice helper: what still goes wrong now and then

From running every practice job on the emulator on 23 December 2026. Gemini never answers quite the same way twice, so
each of these is something that happens sometimes.

- **Chrome shows a page that the app can't read.** It waits up to 14 seconds, then says so and offers to load it again.
  The `several` job shows it, when an email page is opened after two other pages. Opening the same pages by hand doesn't.
- **A website that turns the app away,** as Boots does after a good many tries. It then looks in the browser, and as a
  last resort says what Google shows and that it may not be right. That can take a minute.
- **It answers in a pause, before she has finished,** and then has to change course. It waits 1.2 seconds, where Google
  suggests 0.5 to 0.8. Longer would help some people and seem slow to others, so it could be a Carer setting.
- **It takes the television for her.** Gemini can't tell voices apart, so it is only told what a television sounds like.
  Try it with `--voice --tv`.
- **Being guided through a text message.** The messages app hides its message box, so there is nothing to put the ring
  on, and she is mostly guided in words. Emails and WhatsApps are guided one box at a time.
- **Answering a text from someone who isn't in the contacts.** It should say that the number isn't saved, and ask if it
  is really them. It sometimes asks her for the number instead, though it is on the screen (the `any_texts` job).
- **Buses.** The timetable website shows another day's times first. It says that it couldn't find them, not a guess.
- **What a noise was.** Android doesn't always tell the app that a message has come, above all when there is one from
  the same person already. It then says it isn't sure, and offers to look.
- **Being guided goes quiet.** Once she has pressed what the ring was round, it says nothing until she types, or a
  minute has gone by. A few words, such as "That's it, now type", may help.

## Voice helper: show whether it is listening, thinking or speaking

Asked for on 23 December 2026. The glow round the edge of the screen and the helper's button should show plainly which of
three things it is doing, by colour and in words: listening to her, thinking, or speaking and not listening. At the
moment only the speed and width of the glow change (`HelperOverlay.kt`), which is easy to miss.

## Voice helper: a stronger model for open-ended jobs

Asked for on 23 December 2026. Taking a bit longer is fine if it is more accurate and shows that it is thinking. Put the
Gemini 4 text model first for `do_job` (`HelperThinker.kt` asks Flash-Lite first, for speed), and compare the two on the
same jobs for how often they are right and how long she waits. It was busy twice in eleven tries, so keep the others behind it.

## Voice helper: more everyday jobs run by the app

The app runs emails, WhatsApps, texts, alarms, timers, looking things up and playing music itself. Finding a photo or
reading out the newest message could work the way `Errand.kt` does, going by the screen for what comes next. Pick them
by what she really asks for, and by what the list of what has gone wrong in Carer settings shows.

## Voice helper: more tests with real sound

`python tools/helper_jobs.py --voice` says her words in one clear Windows voice, with `--slow`, `--tv` and `--pauses`
to make it harder. Most jobs have only been run typed. Try a few voices, and a real older person's if one is willing.
