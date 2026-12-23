package com.oldlauncher.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.delay

/** What is playing, or was until it was paused. Everything but [playing] needs [Media.canSeeWhat]. */
data class NowPlaying(
    val playing: Boolean, val title: String? = null, val by: String? = null, val picture: Bitmap? = null,
    /** There is something there to carry on with, rather than only the memory of what was playing last. */
    val open: Boolean = false,
) {
    /** The words for the tile: what is playing in large letters, and a little more about it below. */
    val words: Pair<String, String?>
        get() = when {
            playing -> (title ?: "Playing") to by
            open && title != null -> title to "Paused"
            title != null -> "Nothing playing" to "Last: $title"
            else -> "Nothing playing" to null
        }
}

/** What she last pressed: whether it was Play, rather than Pause, and when. */
data class Pressed(val play: Boolean, val at: Long) {
    /**
     * [seen], but as she left it. Without being allowed to see what is playing, music still counts as playing for two or
     * three seconds after it is paused. The button would go on saying Pause, and pressing it to play would do nothing.
     */
    fun over(seen: NowPlaying, time: Long) = if (time - at < CATCHES_UP_MS) seen.copy(playing = play) else seen

    private companion object {
        const val CATCHES_UP_MS = 4000L
    }
}

/** Starts, stops and skips whatever is playing: music, the radio, a podcast. */
class Media(private val context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(context, NowPlayingAccess::class.java)

    /** Whether the carer has allowed what is playing to be seen. The buttons work without it. */
    val canSeeWhat: Boolean get() = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

    /** The one playing, or else the one used last, as Android puts them in that order. */
    private fun controller(): MediaController? {
        if (!canSeeWhat) return null
        // Turned off again a moment ago, it is refused.
        val all = runCatching { sessions?.getActiveSessions(listener) }.getOrNull().orEmpty()
        return all.find { it.isPlaying } ?: all.firstOrNull { it.playbackState != null }
    }

    private val MediaController.isPlaying
        get() = playbackState?.state.let { it == PlaybackState.STATE_PLAYING || it == PlaybackState.STATE_BUFFERING }

    /** What was playing last and in which app, for when that app has been closed since. */
    private val last = context.getSharedPreferences("last_played", Context.MODE_PRIVATE)

    fun now(): NowPlaying {
        val controller = controller() ?: return (audio?.isMusicActive == true).let { playing ->
            // Without the app there is no knowing whether it is still the same thing.
            if (playing) NowPlaying(true) else NowPlaying(false, last.getString("title", null), last.getString("by", null))
        }
        val about = controller.metadata
        fun words(vararg keys: String) = keys.firstNotNullOfOrNull { key -> about?.getText(key)?.toString()?.takeIf { it.isNotBlank() } }
        return NowPlaying(
            controller.isPlaying,
            words(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE),
            words(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
            about?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON) ?: about?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: about?.getBitmap(MediaMetadata.METADATA_KEY_ART),
            open = true,
        ).also { if (it.playing) remember(controller.packageName, it) }
    }

    private fun remember(app: String, what: NowPlaying) {
        if (last.getString("app", null) == app && last.getString("title", null) == what.title) return
        last.edit().putString("app", app).putString("title", what.title).putString("by", what.by).apply()
    }

    /**
     * Carries on with whatever was playing last. Android passes the press to that app, but one that has been closed may
     * take no notice, so then it is opened, which is the nearest thing. Returns whether anything is playing.
     */
    suspend fun carryOn(): Boolean {
        press(KeyEvent.KEYCODE_MEDIA_PLAY)
        if (startsPlaying()) return true
        val app = last.getString("app", null)?.let(context.packageManager::getLaunchIntentForPackage) ?: return false
        runCatching { context.startActivity(app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { return false }
        delay(OPENS_MS)
        press(KeyEvent.KEYCODE_MEDIA_PLAY)
        return startsPlaying()
    }

    private suspend fun startsPlaying(): Boolean {
        repeat(STARTS_MS / 250) { if (now().playing) return true else delay(250) }
        return false
    }

    fun playOrPause(playing: Boolean) = press(if (playing) KeyEvent.KEYCODE_MEDIA_PAUSE else KeyEvent.KEYCODE_MEDIA_PLAY)
    fun next() = press(KeyEvent.KEYCODE_MEDIA_NEXT)
    fun previous() = press(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    fun fromTheStart() = controller()?.transportControls?.seekTo(0)

    /** As the buttons on a pair of headphones do. Android passes it to whichever app is playing, or played last. */
    private fun press(key: Int) {
        val to = controller()
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            val event = KeyEvent(action, key)
            if (to != null) to.dispatchMediaButtonEvent(event) else audio?.dispatchMediaKeyEvent(event)
        }
    }

    private companion object {
        /** How long an app may take to start playing, and to open. */
        const val STARTS_MS = 3000
        const val OPENS_MS = 2500L
    }
}

/**
 * Only here because Android ties seeing what is playing to being allowed to see notifications. It does nothing with
 * them, and from Android 12 the manifest asks not to be sent any.
 */
class NowPlayingAccess : NotificationListenerService()
