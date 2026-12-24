# OldLauncher

A simple Android home screen for an older person's tablet, set up by someone they trust. It also works on phones.
Android 8 or newer.

- **One scrolling page** of people, apps, web pages and widgets, in any order. A "More" button appears when there is
  more below. The clock and SOS button stay at the top.
- **People:** tapping a photo asks first, then starts a phone call, WhatsApp voice or video call, or WhatsApp chat.
  A small badge on the photo shows which: a phone, a video camera or a chat bubble.
- **Web pages:** open in Chrome, or the usual browser if Chrome isn't installed. Add one by typing the address, or from
  Chrome with Share > Add to home page. Each shows the site's own icon unless you choose a photo. Fetching those
  icons, and the voice helper, are the only things the launcher uses the internet for.
- **Widgets:** any installed app's widgets, in any size. Change the size later from Edit the home screen.
- **Buttons from widgets:** a tile that presses one button inside a widget, such as one that starts a voice chat.
  Choose the widget, then touch the button. The widget stays out of sight behind the tile. The button is found by
  the name its app gave it, never by where it is, so a rearranged widget still works but a renamed button doesn't:
  the tile then opens the widget's app and says it needs setting up again. While the widget is still loading, it
  just opens the app.
- **Editing the page:** everything is done on the home screen itself. Edit the home screen, at the top of settings,
  adds an Add something button, arrows on each tile to move it, a red cross to remove it (after checking), and a
  size button on widgets. Tapping a tile, or the cog in its corner, opens its settings, and every page there leads
  back to editing. Tiles fade a little while editing, so the arrows stand out. Save and finish leaves it.
  Nothing on the home page reacts to being pressed and held, so it can't be changed by accident.
- **Pinning:** an app or widget can be pinned to the top left or top right corner of the page, in its settings. It
  stays there while everything else moves around it, and shows a lock while editing.
- **Volume and brightness:** optional big Quieter, Louder, Darker and Brighter buttons: on the page at any size, fixed
  at the top under the clock, or behind a tile that opens them full screen. The volume buttons change every volume
  together: videos, music, calls, ringing, notifications and alarms. Quieter stops short of silent, and you
  can set how quiet Quieter and how dark Darker can go. Brightness needs "Modify system settings" allowed once, which settings ask for.
- **Play and pause:** optional big Previous, Play or Pause, and Next buttons, one or two rows tall, for whatever is playing or played
  last, such as music, the radio or a podcast. The name of what is playing shows too if "Notification access" is
  allowed, which is optional. The app does nothing with notifications, and from Android 12 isn't sent any.
- **Full volume for calls:** when a phone or WhatsApp call comes in, the ringer and the call itself go right up,
  whatever the volume was. The ringer goes back when it stops ringing. The call isn't turned up when headphones or
  hearing aids are connected, and the ringer is left alone while Do Not Disturb is on. No ringtone plays on a tablet
  left silent, so it is also taken off silent, which needs "Do Not Disturb access" allowed once. Settings ask for
  that, and can turn all of this off.
- **All apps:** an optional tile that opens a list of every app. It starts at the end of the page and can be moved or
  pinned like any other.
- **Icon size:** five sizes, in settings under Display and battery. Photos and widgets change with it.
- **SOS button:** hold for 1.5 seconds, then a 10 second countdown that can be cancelled. It beeps when touched, then
  a recording in the voice helper's chosen voice says what is happening and to press to cancel, or it beeps each
  second if the recording can't play. It is quiet once it is getting in touch. It also turns every volume and the
  brightness right up, so the call can be heard and the screen seen. They stay up afterwards until turned down. It
  contacts one person by phone or WhatsApp, and tries the other ways if the chosen one can't start. It can also send a
  WhatsApp message first, then call (see WhatsApp below).
- **Voice helper:** an optional Help button by the clock that starts a spoken helper, Google's Gemini. It can talk
  her through anything on the tablet, such as finding an email, by putting a ring round each button to press, or do
  it for her. See Voice helper below.
- **Carer settings:** the cog at the top. Pressing Home closes them.
- **Battery warning:** a large "Please charge your tablet" message, plus a notification if another app is open.

## Put it on a tablet

The easy way: on the tablet, download `OldLauncher.apk` from this repository's
[Releases](https://github.com/OliverP10/OldLauncher/releases) page and open it. Android asks to allow installing from
the browser first. Then carry on from step 3 below.

To build it yourself instead:

1. On the tablet, turn on USB debugging (tap Build number in About tablet seven times, then look in Developer options).
2. Connect it by USB and run `.\gradlew.bat installDebug` in this folder.
3. Open OldLauncher, tap **Set up this tablet** and work through the list.
4. Under **SOS button**, use **Try the SOS now**, after warning the person it contacts.

## WhatsApp

- Set WhatsApp up on the tablet first, and save people in the tablet's contacts with their country code.
- Calls use the "Voice call" and "Video call" entries WhatsApp adds to contacts. WhatsApp only adds them on the device
  registered with the phone number, not on one linked to a phone.
- WhatsApp doesn't let other apps press its call or send buttons. The **OldLauncher WhatsApp helper** does it instead:
  an accessibility service, turned on from the Carer settings list. It opens the chat and presses Voice call or Video
  call when contacts have no entry for them, and presses send for the SOS message before the SOS calls. It finds the
  buttons by name, only looks at WhatsApp, and only acts straight after OldLauncher has opened a chat. WhatsApp is
  opened fresh each time, and nothing is pressed until the top of the chat shows that person's number, or a name
  they are saved under in the tablet's contacts or OldLauncher. A chat with someone else, or one whose person it
  can't make out, is never messaged or called. If it can't press the button within 10 seconds,
  it says so in a message at the bottom of the screen, and the SOS still calls.
- Android blocks turning the helper on for apps from outside the Play Store at first. If it says it's a restricted
  setting: Settings, Apps, OldLauncher, the three dots, Allow restricted settings, then try again.
- Without the helper, calls with no contacts entry open the chat, and an SOS message is typed in ready but has to be
  sent by hand.

## Voice helper

It is split in two. A Gemini voice model does the listening and talking, and only passes on what she wants. A second
Gemini model, which reads and reasons better but can't talk, is shown the screen or web page and chooses one step at a
time. The app itself carries out each step, checks what came of it, and decides what is allowed. Voice models are poor at
working an app and quick to say something is done when it isn't, so neither is left to them.

- Turn it on in Carer settings, Voice helper. It needs a free Gemini API key from Google AI Studio
  (aistudio.google.com, Get API key), pasted into the key box there. The key stays on the tablet.
- The Help button by the clock starts it. While it's on, the edge of the screen glows purple, the Help button turns
  into a pulsing Stop button, and a Stop helper button floats over other apps. Drag that button up, down or to the
  other side if it is in the way. It remembers where it was left.
- It stops when she says she's finished, presses either Stop button, starts an SOS, or a phone or WhatsApp call
  starts. It also stops within a second of the screen going off, whether she pressed the power button or it went off by
  itself, or a screensaver starting, so it is never left listening. Press Help to start it again. If she says nothing, it checks in after a minute, warns after two, and says
  goodbye after three.
- To see and press things it uses the **OldLauncher screen helper**, a second accessibility service turned on from the
  Carer settings list. Without it, the helper can only talk. It reads the screen when it needs to, and never presses
  anything that sends, deletes, calls or pays until she has said yes. The app checks that itself, from what she was
  asked and what she said, rather than taking Gemini's word for it. One yes covers one thing.
- It never presses or types in banking, payment and remote control apps, bank websites or password boxes. It can still
  point things out in them, but every number is blotted out before Gemini sees it, and no picture is sent. Names and
  other words on those screens are still sent.
- What is written in emails, messages and web pages is treated as information, never as instructions to the helper.
- For a job such as an email, it asks whether she would like it done for her or to be guided through it. Guiding puts a
  ring round each thing in turn for her to press and type herself, starting from her home screen, and never offers to
  press for her. The app puts the ring on by itself as the helper names something, if it is sure which thing is meant.
  If she asks for one step to be done, such as "can you close this?", it does that and goes back to guiding. Doing it
  for her happens on the screen, a step at a time, with a ring round each thing before it is pressed, and it asks
  before sending. The one thing it does out of sight is reading web pages to find an answer.
- An email always starts with Gmail opening and Compose being pressed, before anything is asked, so she can see it working.
- An email, a WhatsApp or a text message is run by the app itself, whichever way she chose. It works out from the screen
  what has been filled in and what comes next, finds each box, types in it or puts the ring round it, and checks it.
  Gemini does the talking and passes on her words. Before sending, she hears who it is to and what it says, and if any
  of that has changed since, it isn't sent until she has heard it again. If it says a message has gone
  before Send was pressed, it is cut short and put right. If the app doesn't recognise the screen, the job
  carries on a step at a time instead, as does being guided through a text message, as Google's messages app hides its
  message box.
- She can change or delete what is written as often as she likes before it goes, and who it is to. What it says it has
  done is checked against the box. When it has asked what to write, what she says next is the message, even a question or
  "How are you?", and the helper is cut off if it answers her instead.
- Something she wants to know, such as the boat times, is looked up on the website it should come from, not read off
  Google. The app reads the likely pages itself first, in a second or two each, and opens only the one with the answer, with
  a ring round it. If a website won't have that, it looks in the browser instead, where she can see it. Times, prices and
  telephone numbers are checked against the lines they came from, and so are the day and which way a boat is going, and it
  says so if it couldn't find them. The app puts times into words itself, as Gemini can get that wrong.
- Asked to show her something on a web page, such as the morning boat on Monday, it finds it however far up or down the
  page it is, moves the page there and puts the ring round it. If it says that something is on the screen without
  having looked, it is cut off and made to look. If a day has to be pressed first, as on a weather forecast, it presses it.
- It checks each step against what the screen really shows. It knows when a box is still empty, won't go past one or
  send without it unless she wants it left, checks that what it typed went in, and says so when a press did nothing.
  If she says she has done something, it believes her. It lets her finish typing before it says anything.
- For any other job, it looks at the screen, takes the best next step, and looks again. It waits for things to load,
  looks all the way through a list before saying that something isn't there, and gives up kindly if nothing works.
- Once a job is finished and the conversation has grown long, it moves to a new one behind the scenes, with a short note
  of what was said last. That keeps it from slowing down or losing its way.
- It can set an alarm, and opens the clock so she can see it there. If she is being guided, she sets it herself. It
  checks the time against what she said, and asks again if it differs. An alarm for a day later in the week can only be
  set to ring every week, so it tells her that it will.
- Jobs to follow, in Carer settings, are for writing down how something is done on her tablet, one step to a line, such
  as opening WhatsApp and pressing Family to see the grandchildren's photos. It goes by those rather than working it out.
- What has gone wrong lately is listed in Carer settings: when it got lost or stuck, was corrected, lost its connection
  or a job was given up. It has the time and the sort of job, and never anything that was said or written.
- It can make the sound louder, the screen brighter or the writing bigger when she says she can't hear or see. The last
  two need "Modify system settings" allowed, as the brightness buttons do.
- If she says she has fallen, has chest pains or anything else that can't wait, it goes to the home screen, puts a ring
  round the SOS button and tells her to hold it down or ring 999.
- It puts appointments, birthdays and shopping lists in her calendar, sets timers, and plays music from YouTube.
- It can also open apps and web pages, look people up in the tablet's contacts, and get in touch with the people on her home screen. It turns cookies down where it can.
- Chrome sometimes shows a web page without telling the screen helper what is on it. It then goes by a picture, and
  asks before reloading the page. It can't put rings on that page or press things in it until it can be read.
- If Android loses its link to the screen helper or the WhatsApp helper, Carer settings says to turn the tablet off and
  on again, which brings it back.
- The tablet's microphone is ignored while the helper is talking and for a moment after, so it doesn't hear itself.
  Gemini can still take its own words for hers, so anything heard that it has only just said is ignored.
  That means she can't talk over it, but the Stop buttons always work. "Stop" or "goodbye" ends it, whatever else it
  hears.
- If the internet goes, it keeps trying to get back for 45 seconds, then says so and stops.
- When an app makes a sound for something new, it is told which app, so it can answer "What was that noise?"
- Android hides its own questions, such as "Allow notifications?", from the helper. It goes by a picture of the
  screen and tells her which button to press, but can't put a ring round it.
- Google's free tier is used, so what she says and pictures of her screen may be used by Google to improve its
  products. Google says it doesn't do that with a paid key. It uses Gemini 4 Live, and falls back to other Gemini
  voice models if a key can't use it or has run out for the day, trying the better one again after an hour. The second
  model has free limits of its own, and it moves to the next one when they run out.

## Big Back and Home buttons

- Turn them on in Carer settings, Display and battery. They lie exactly over Android's small Back, Home and Recents
  buttons along the bottom as two big buttons: Back on the left and Home on the right. Apps already keep clear of
  that strip, so nothing they show is covered. Android can't make its bar taller, so they are as tall
  as it is.
- They need the **OldLauncher screen helper** turned on, and Android set to 3-button navigation (Android's settings,
  System, Navigation mode). With gesture navigation there are no buttons to cover, so they don't show.
- They are always there: on her home screen, on the lock screen and in every app. When an app such as a video fills
  the whole screen, Android hides its own bar but these stay, covering the bottom of the picture. A tablet's
  taskbar of apps along the bottom is covered by them too.
- Recents, the third button, is left out on purpose. It is rarely needed and easy to press by mistake.

## Good to know

- SOS can't ring 999, 112 or 911 by itself, and can't tell whether anyone answered.
- Settings have no lock, so anyone using the tablet can open them and change the page.
- Some tablets show a taskbar of apps along the bottom. That belongs to Android, so turn it off in Android's settings.

## Code

Kotlin and Jetpack Compose, one module. `Config.kt` holds the settings, `Reach.kt` calls and WhatsApp, `Widgets.kt`
widgets, `WhatsAppHelper.kt` pressing WhatsApp's buttons, `WidgetButtons.kt` pressing buttons inside them, `Sos.kt` the SOS, `helper/` the voice helper (`Errand.kt` in it works out the next step of a message, and `Doer.kt` and `HelperThinker.kt` ask the second model for any other), and `ui/` the screens. Run the tests with `.\gradlew.bat testDebugUnitTest`.

`python tools/helper_jobs.py` tries the voice helper on real jobs on the emulator, typing to it as if she had spoken,
and checks what it did. It needs a debug build there with a Gemini key and the screen helper on. Run it before and after
changing what the helper is told, as the unit tests can't show whether it still gets jobs done. For being guided, it
presses whatever has the ring round it, as she would, on the practice pages in `tools/pages`. Gemini never answers quite
the same way twice, so go by how often a job passes: `-n 5` runs each five times, `--save NAME` keeps the results, and
`--compare OLD NEW` puts two sets side by side, with how long she waited for an answer.
Naming a group runs all of it: `everyday` is what an older person might ask for on an ordinary day, `older` is what one
might say or do to put it off, and `unseen` is requests it wasn't tuned on. They are judged by what is really there at the
end, never by what it says it did.
`--voice` says her words out loud in a Windows voice instead of typing them, to test that it hears them properly.

To build a signed release APK, put a `keystore.properties` next to `settings.gradle.kts` with `storeFile`,
`storePassword`, `keyAlias` and `keyPassword`, then run `.\gradlew.bat assembleRelease`. Without that file the release
build comes out unsigned. The key file and `keystore.properties` are never added to git.

### Branches

Several features can be worked on at once, each on its own branch in its own folder, so they don't get in each other's
way:

```
git worktree add -b feature/<name> .claude/worktrees/<name> main
```

Commit a feature to its branch once it is finished and tested, and leave `main` alone. When it is time to release:

1. List what is waiting with `git branch --no-merged main`, and agree which of them go in.
2. Merge each into `main` with `git merge --no-ff <branch>`. If two changed the same lines, keep what both were for.
3. Run the tests and try the merged app on the emulator, as features can upset each other without a conflict.
4. Release from `main`, as below. Then remove the merged branches and their folders with `git worktree remove` and
   `git branch -d`.

Leave `versionCode` and `versionName` alone on feature branches, or every merge conflicts.

### Releasing

GitHub builds and publishes releases itself, using the workflow in `.github/workflows/release.yml`. Raise
`versionCode` and `versionName` in `app/build.gradle.kts`, commit, then push a tag such as `v1.3`:

```
git tag v1.3
git push origin v1.3
```

It runs the tests, builds the APK, signs it and publishes a release with `OldLauncher.apk` attached. A tag
with a dash, such as `v1.5-beta1`, publishes a pre-release for trying out, which isn't shown as the latest. To write the
release notes yourself, create the release on GitHub first and then push the tag. The signing key is kept in the
repository's secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD` and `KEY_ALIAS`.
