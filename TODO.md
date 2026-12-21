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

## Voice helper: stay on track in long conversations

After ten minutes or so it gets lost in complicated jobs. Every look at the screen stays in the conversation, which
reached about 100,000 tokens a reply in the 17:25 test on 21 December. Past a limit, the oldest part is dropped, and
with it what she asked for and how she wanted it done.

- **The job with every step:** put a line in each tool answer saying the job, what is done and what is next, such as
  "Email Sue about lunch. Done: To, Subject. Next: the message." The app already keeps the job and its steps, but only
  shows them at finish_job.
- **Smaller screens:** leave out the browser's tabs and toolbar, which come with every screen, and send only what has
  changed since the last look.
- **A fresh start for each job:** once a job is finished, start a new conversation with a short note of what has been
  going on, so it never grows long enough to lose the start.
- **Test it:** a practice session of several jobs one after another, as none of the jobs in tools/helper_jobs.py is long.

## Voice helper: depend less on the model getting it right

Most of the app's checks are there to catch Gemini saying it has done what it hasn't, or asking what it has already
been told. They go by wording, so a new way of saying it gets past them.

- **The app runs the everyday jobs:** for sending an email or a WhatsApp, the app goes through the steps itself: finds
  each box, rings it and checks it. Gemini only talks and supplies the words.
- **A careful model plans, the voice model talks:** for longer jobs, the text model that helps when it is stuck
  (HelperThinker) works out each step, and the live model only says it.
- **Run each practice job several times:** one pass hides something that goes wrong one time in five. Count how often
  each one passes, so a change can be seen to help.
