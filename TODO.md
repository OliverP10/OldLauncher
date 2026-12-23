# To do

Things to add or change, not started unless they say so. Take one off when it is released.

## Emails done for her: finished, to be tried on her tablet

Beta 10 asked everything before it opened Gmail, and then left the email empty. An email handed to Gmail ready written
opens in a window that the app couldn't read on her tablet. Now Gmail opens first, Compose is pressed, and each answer is
typed in its box. It works in the emulator's Gmail, which is older than hers. Take this off once it has worked on hers.

## Voice helper: what still goes wrong now and then

Gemini never answers quite the same way twice, so each of these is something that happens sometimes.

- **Chrome shows a page that the app can't read.** It waits up to 14 seconds, then says so and offers to load it again.
  The `several` job shows it, when an email page is opened after two other pages. Opening the same pages by hand doesn't.
- **A website that turns the app away,** as Boots does after a good many tries. It then looks in the browser, and as a
  last resort says what Google shows and that it may not be right. That can take a minute.
- **It takes the television for her.** Gemini can't tell voices apart, so it is only told what a television sounds like.
  "The television or radio is often on" in Carer settings has it leave quiet sounds alone, which hasn't been tried in a
  real room yet. Try it with `--voice --tv`.
- **What a noise was.** Android doesn't always tell the app that a message has come, above all when there is one from
  the same person already. It then says it isn't sure, and offers to look.

## Voice helper: a stronger model for open-ended jobs

A free Gemini key gets only 20 goes a day at Gemini 4 (seen on 23 December 2026), and one job can take ten. So it plans
each job and is asked again when something isn't working, and Flash-Lite does the steps in between. A key with billing
set up has no such limit: with one, `do_job` could ask Gemini 4 at every step. Compare the two on the same jobs first.

## Voice helper: more everyday jobs run by the app

The app runs emails, WhatsApps, texts, alarms, timers, looking things up, bus timetables, playing music, and opening the
newest text or photo itself. Reading out the newest WhatsApp or email could be next, once it has been seen on her tablet.
Go by what she really asks for, and by the list of what has gone wrong in Carer settings.

## Voice helper: more tests with real sound

`python tools/helper_jobs.py --voice` says her words in one clear Windows voice, with `--slow`, `--tv` and `--pauses`
to make it harder. Most jobs have only been run typed. Try a few voices, and a real older person's if one is willing.
