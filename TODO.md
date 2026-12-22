# To do

Things to add or change, not started unless they say so. Take one off when it is released.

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
