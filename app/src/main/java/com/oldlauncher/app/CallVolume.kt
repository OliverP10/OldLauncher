package com.oldlauncher.app

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Whether to put the ringer back once a call stops ringing: not if someone changed it while it rang. */
fun ringerGoesBack(before: Int?, current: Int, max: Int): Boolean = before != null && before < max && current == max

/**
 * Makes phone and WhatsApp calls as loud as they go, unless the carer switches it off.
 *
 * As a call starts ringing, the ringer and the call itself go right up, whatever the volume buttons were left at. The
 * call can be turned down while talking, and the ringer goes back once it stops. A ringtone playing is how any app's
 * call is noticed, which needs no permission. On a tablet left silent none plays, so the ringer is never left silent.
 */
class CallVolume(private val context: Context, store: Store, scope: CoroutineScope) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private var on = false
    private var ringing = false

    /** The ringer before a call turned it up. */
    private var ringerBefore: Int? = null

    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = keepOffSilent()
    }

    private val playing = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
            val now = configs.any { it.audioAttributes.usage == AudioAttributes.USAGE_NOTIFICATION_RINGTONE }
            if (now == ringing) return
            ringing = now
            if (now) callComing() else callStoppedRinging()
        }
    }

    init {
        scope.launch { store.config.map { it.loudCalls }.distinctUntilChanged().collect(::switch) }
    }

    /** Android only lets an app take the tablet off silent once the carer has allowed it on a page of its settings. */
    val canUnsilence: Boolean get() = notifications.isNotificationPolicyAccessGranted

    fun askIntent() = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)

    private fun switch(to: Boolean) {
        if (to == on || audio.isVolumeFixed) return
        on = to
        if (to) {
            val filter = IntentFilter().apply {
                addAction(VOLUME_CHANGED)
                addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
                addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
                addAction(NotificationManager.ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED)
            }
            ContextCompat.registerReceiver(context, changes, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            audio.registerAudioPlaybackCallback(playing, Handler(Looper.getMainLooper()))
            keepOffSilent()
        } else {
            context.unregisterReceiver(changes)
            audio.unregisterAudioPlaybackCallback(playing)
            if (ringing) callStoppedRinging()
            ringing = false
        }
    }

    /** Do Not Disturb was switched on for a reason, so it is left alone. */
    private val doNotDisturb: Boolean
        get() = notifications.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
    private val ringer: Int get() = audio.getStreamVolume(AudioManager.STREAM_RING)

    /** Takes the ringer off silent, to match the other volumes, so that the next call plays a ringtone. */
    private fun keepOffSilent() {
        if (ringing || doNotDisturb || ringer > 0) return
        set(AudioManager.STREAM_RING, Volume(context).levelFor(AudioManager.STREAM_RING))
    }

    private fun callComing() {
        if (!doNotDisturb) {
            ringerBefore = ringer
            raise(AudioManager.STREAM_RING)
        }
        // Right up could hurt through headphones or hearing aids.
        if (audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in IN_EAR }) return
        raise(AudioManager.STREAM_VOICE_CALL)
    }

    private fun callStoppedRinging() {
        val before = ringerBefore
        ringerBefore = null
        if (before != null && ringerGoesBack(before, ringer, audio.getStreamMaxVolume(AudioManager.STREAM_RING))) {
            set(AudioManager.STREAM_RING, before)
        }
    }

    private fun raise(stream: Int) = set(stream, audio.getStreamMaxVolume(stream))

    private fun set(stream: Int, level: Int) {
        val name = if (stream == AudioManager.STREAM_RING) "ringer" else "call"
        runCatching { audio.setStreamVolume(stream, level, 0) }
            .onSuccess { Log.i(TAG, "Set the $name to $level") }
            .onFailure { Log.w(TAG, "Could not set the $name to $level", it) }
    }

    private companion object {
        const val TAG = "CallVolume"

        /** Sent by Android whenever any volume changes. */
        const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"

        val IN_EAR = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            23, // TYPE_HEARING_AID, named from Android 9.
            26, // TYPE_BLE_HEADSET, named from Android 12.
        )
    }
}
