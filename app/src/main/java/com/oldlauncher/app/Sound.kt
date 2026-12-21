package com.oldlauncher.app

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Every volume the tablet has, moved together: videos and music, calls, ringing, notifications, alarms and the
 * tablet's own sounds. Levels are counted as for videos and music, and the others go to the same share of their loudest.
 */
class Volume(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)

    /** Some tablets, such as those that only play through a speaker dock, have no volume of their own. */
    val canChange: Boolean get() = !audio.isVolumeFixed
    val max: Int get() = audio.getStreamMaxVolume(STREAM)
    val current: Int get() = audio.getStreamVolume(STREAM)

    /** Where one press of Quieter goes, or null once every volume is at the quietest allowed. */
    fun quieterLevel(lowestPercent: Int): Int? {
        val floor = quietest(max, lowestPercent)
        return quieter(current, max, lowestPercent)
            ?: floor.takeIf { movable().any { audio.getStreamVolume(it) > levelFor(it, floor) } }
    }

    /** Where one press of Louder goes, or null once every volume is at its loudest. */
    fun louderLevel(lowestPercent: Int): Int? = louder(current, max, lowestPercent)
        ?: max.takeIf { movable().any { audio.getStreamVolume(it) < audio.getStreamMaxVolume(it) } }

    /** Turns down whatever is louder than [level]. Anything already quieter stays as it is. */
    fun turnDownTo(level: Int) = change(level) { now, wanted -> minOf(now, wanted) }

    /** Turns up whatever is quieter than [level]. Anything already louder stays as it is. */
    fun turnUpTo(level: Int) = change(level) { now, wanted -> maxOf(now, wanted) }

    /** Puts every volume at [level]. */
    fun set(level: Int) = change(level) { _, wanted -> wanted }

    /** [level] as this [stream] counts it. */
    fun levelFor(stream: Int, level: Int = current): Int = sameShare(level, max, audio.getStreamMaxVolume(stream))

    private fun change(level: Int, pick: (now: Int, wanted: Int) -> Int) {
        val wanted = STREAMS.associateWith { levelFor(it, level) }
        for ((stream, to) in wanted) {
            val now = audio.getStreamVolume(stream)
            // Android refuses some while Do Not Disturb is on, which leaves the rest.
            runCatching { pick(now, to).let { if (it != now) audio.setStreamVolume(stream, it, 0) } }
                .onFailure { Log.w("Volume", "Could not change stream $stream", it) }
        }
    }

    /** Leaves out ringing when Android won't let it change, or the buttons would never reach the end. */
    private fun movable(): List<Int> {
        val silenced = audio.getStreamVolume(AudioManager.STREAM_RING) == 0 && !notifications.isNotificationPolicyAccessGranted
        val stuck = silenced || notifications.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
        return if (stuck) STREAMS - RINGER_STREAMS else STREAMS
    }

    companion object {
        /** The one shown on the bar, and that the beeps play at. */
        const val STREAM = AudioManager.STREAM_MUSIC

        /** These follow the ringer, including when it is silenced. */
        private val RINGER_STREAMS =
            setOf(AudioManager.STREAM_RING, AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM)

        val STREAMS = listOf(STREAM, AudioManager.STREAM_VOICE_CALL, AudioManager.STREAM_ALARM) + RINGER_STREAMS
    }
}

/** The same share of [otherMax] as [level] is of [max], but never silent. */
fun sameShare(level: Int, max: Int, otherMax: Int): Int =
    if (max <= 0) otherMax else (level * otherMax / max.toFloat()).roundToInt().coerceIn(1, otherMax.coerceAtLeast(1))

/** Takes about eight presses from quietest to loudest, whatever the tablet counts the volume in. */
fun volumeStep(max: Int): Int = ceil(max / 8f).toInt().coerceAtLeast(1)

/**
 * The quietest the buttons go: [lowestPercent] of the loudest, and never silent, as being stuck with no sound is
 * hard to sort out.
 */
fun quietest(max: Int, lowestPercent: Int): Int =
    maxOf(volumeStep(max), ceil(max * lowestPercent / 100f).toInt()).coerceAtMost(max)

/** One press quieter, or null at the quietest allowed. */
fun quieter(current: Int, max: Int, lowestPercent: Int = 0): Int? {
    val floor = quietest(max, lowestPercent)
    return if (current <= floor) null else (current - volumeStep(max)).coerceAtLeast(floor)
}

/** One press louder, or null at the loudest. From below the quietest allowed, it goes straight there. */
fun louder(current: Int, max: Int, lowestPercent: Int = 0): Int? =
    if (current >= max) null
    else (current + volumeStep(max)).coerceAtMost(max).coerceAtLeast(quietest(max, lowestPercent))

/** Brightness goes in this many steps. The lowest, 1, is still enough to see by. */
const val BRIGHTNESS_LEVELS = 10
private const val DIMMEST = 10
private const val BRIGHTEST = 255

/** Android's brightness value for a step. Eyes notice changes at the dim end more, so those steps are smaller. */
fun brightnessValue(level: Int): Int =
    (DIMMEST + (BRIGHTEST - DIMMEST) * (level.toFloat() / BRIGHTNESS_LEVELS).pow(2)).roundToInt()

/** The step nearest to one of Android's brightness values. */
fun brightnessLevel(value: Int): Int =
    (BRIGHTNESS_LEVELS * sqrt((value - DIMMEST).coerceAtLeast(0) / (BRIGHTEST - DIMMEST).toFloat()))
        .roundToInt().coerceIn(0, BRIGHTNESS_LEVELS)

/** The whole screen's brightness, which stays as set in other apps too. */
class Brightness(private val context: Context) {
    private val resolver = context.contentResolver

    /** Android asks the carer once before an app may change it. */
    val allowed: Boolean get() = Settings.System.canWrite(context)

    val level: Int get() = brightnessLevel(Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, 128))

    fun set(level: Int) {
        runCatching {
            // Automatic brightness would soon undo the change.
            Settings.System.putInt(
                resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
            )
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, brightnessValue(level))
        }.onFailure { Log.w("Brightness", "Could not change", it) }
    }

    /** Android's page for allowing it. */
    fun askIntent() = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.fromParts("package", context.packageName, null))
}
