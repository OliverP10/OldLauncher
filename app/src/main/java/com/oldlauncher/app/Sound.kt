package com.oldlauncher.app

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

/** The volume of videos, music and the radio. Ringing and alarms keep their own. */
class Volume(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)

    /** Some tablets, such as those that only play through a speaker dock, have no volume of their own. */
    val canChange: Boolean get() = !audio.isVolumeFixed
    val max: Int get() = audio.getStreamMaxVolume(STREAM)
    val current: Int get() = audio.getStreamVolume(STREAM)

    fun set(level: Int) {
        runCatching { audio.setStreamVolume(STREAM, level, 0) }.onFailure { Log.w("Volume", "Could not change", it) }
    }

    companion object {
        const val STREAM = AudioManager.STREAM_MUSIC
    }
}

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
