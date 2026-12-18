# OldLauncher

A simple Android home screen for an older person's tablet, set up by someone they trust. It also works on phones.
Android 8 or newer.

- **One scrolling page** of people, apps, web pages and widgets, in any order. A "More" button appears when there is
  more below. The clock and SOS button stay at the top.
- **People:** tapping a photo asks first, then starts a phone call, WhatsApp voice or video call, or WhatsApp chat.
- **Web pages:** open in Chrome, or the usual browser if Chrome isn't installed. Add one by typing the address, or from
  Chrome with Share > Add to home page. Each shows the site's own icon unless you choose a photo. Fetching those
  icons is the only thing the launcher uses the internet for.
- **Widgets:** any installed app's widgets, in any size. Change the size later from Edit the home screen.
- **Buttons from widgets:** a tile that presses one button inside a widget, such as one that starts a voice chat.
  Choose the widget, then touch the button. The widget stays out of sight behind the tile. The button is found by
  the name its app gave it, never by where it is, so a rearranged widget still works but a renamed button doesn't:
  the tile then opens the widget's app and says it needs setting up again. While the widget is still loading, it
  just opens the app.
- **Editing the page:** everything is done on the home screen itself. Edit the home screen, at the top of settings,
  adds an Add something button, arrows on each tile to move it, a red cross to remove it (after checking), and a
  size button on widgets. Tapping a tile opens its settings, and every page there leads back to editing. Save and
  finish leaves it.
  Nothing on the home page reacts to being pressed and held, so it can't be changed by accident.
- **Volume and brightness:** optional big Quieter, Louder, Darker and Brighter buttons: on the page at any size, fixed
  at the top under the clock, or behind a tile that opens them full screen. Quieter stops short of silent, and you
  can set how quiet Quieter and how dark Darker can go. Brightness needs "Modify system settings" allowed once, which settings ask for.
- **All apps:** an optional tile at the end of the page that opens a list of every app.
- **Icon size:** five sizes, in settings under Display and battery. Photos and widgets change with it.
- **SOS button:** hold for 1.5 seconds, then a 5 second countdown that can be cancelled. It contacts one person by phone
  or WhatsApp, and tries the other ways if the chosen one can't start.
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
- Calls use the "Voice call" and "Video call" entries WhatsApp adds to contacts. If someone has no entry yet, the chat
  opens instead. The settings screens say when this is the case.
- WhatsApp doesn't let other apps press send. An SOS message is typed in ready, but they have to send it.

## Good to know

- SOS can't ring 999, 112 or 911 by itself, and can't tell whether anyone answered.
- Settings have no lock, so anyone using the tablet can open them and change the page.
- Some tablets show a taskbar of apps along the bottom. That belongs to Android, so turn it off in Android's settings.

## Code

Kotlin and Jetpack Compose, one module. `Config.kt` holds the settings, `Reach.kt` calls and WhatsApp, `Widgets.kt`
widgets, `WidgetButtons.kt` pressing buttons inside them, `Sos.kt` the SOS, and `ui/` the screens. Run the tests with `.\gradlew.bat testDebugUnitTest`.

To build a signed release APK, put a `keystore.properties` next to `settings.gradle.kts` with `storeFile`,
`storePassword`, `keyAlias` and `keyPassword`, then run `.\gradlew.bat assembleRelease`. Without that file the release
build comes out unsigned. The key file and `keystore.properties` are never added to git.

### Releasing

GitHub builds and publishes releases itself, using the workflow in `.github/workflows/release.yml`. Raise
`versionCode` and `versionName` in `app/build.gradle.kts`, commit, then push a tag such as `v1.3`:

```
git tag v1.3
git push origin v1.3
```

It runs the tests, builds the APK, signs it and publishes a release with `OldLauncher.apk` attached. To write the
release notes yourself, create the release on GitHub first and then push the tag. The signing key is kept in the
repository's secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD` and `KEY_ALIAS`.
