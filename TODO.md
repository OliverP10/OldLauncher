# To do

Things to add or change, not started unless they say so. Take one off when it is released.

## Media playback controls on the home screen

A tile with big Play/Pause, Back and Next buttons for whatever is playing, such as music, the radio or a podcast.

- Built like the volume and brightness buttons: one tile, any size, added from Add something.
- The buttons alone need nothing allowed, as Android passes them to whichever app played last.
- Showing what is playing, with its name and picture, needs "Notification access" allowed once in Android's settings.
  That lets the app see every notification, so make it optional and use it for nothing else.
- To decide: whether to show what is playing, and what the tile does when nothing is.
- Check with the apps she really uses. YouTube's free app stops when it is left, so there may be nothing to control.

## Move the All apps button

All apps is always last on the page. Let it be moved like any other tile.

- Make it an ordinary item on the page, so it gets the arrows, the red cross and pinning to a top corner.
- Anyone who has it turned on keeps it, at the end where it is now, until they move it.
- The voice helper looks for it at the end of the page, so its directions need changing too.

## Voice helper: what is left of staying on track

The app now runs emails, WhatsApps and texts itself, starts a new conversation once a job is over, and practice jobs can
be run several times over. Still worth doing:

- **More everyday jobs run by the app:** finding a photo, setting an alarm or reading out the newest message could work
  the way `Errand.kt` does, going by the screen for what comes next. Pick them by what she really asks for.
- **Send only what has changed on the screen:** most of what is sent each time she presses something is the same as the
  time before.
- **A careful model plans, the voice model talks:** for jobs the app doesn't run itself, the text model that helps when
  it is stuck (`HelperThinker`) works out each step, and the live model only says it.

## Voice helper: more tests with real sound

`python tools/helper_jobs.py --voice` says her words in one clear Windows voice. It hears those well, but that can't
show how it copes with an older voice, or takes the television for hers.

- Try a few voices, some slow and with pauses, and with a television in the background.
- When she stops between sentences it can start to answer, then stop as she goes on. Try longer and shorter pauses
  before it answers. It waits 0.9 seconds now, and Google suggests 0.5 to 0.8.

## Voice helper: learn from what goes wrong

- Keep a short list on the tablet of when it got lost, was cut short, or she gave up, with no words from her messages,
  shown in Carer settings. That says what to fix next better than guessing does.
- Let the carer write down a job in a few steps, such as "to see the grandchildren's photos, open WhatsApp and press
  Family", for the helper to follow.
