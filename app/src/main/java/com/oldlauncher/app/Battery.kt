package com.oldlauncher.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

data class BatteryInfo(val percent: Int, val charging: Boolean)

enum class BatteryAlert { NONE, LOW, CRITICAL }

const val CRITICAL_BATTERY = 10

fun batteryAlert(battery: BatteryInfo, threshold: Int): BatteryAlert = when {
    battery.charging -> BatteryAlert.NONE
    battery.percent <= CRITICAL_BATTERY -> BatteryAlert.CRITICAL
    battery.percent <= threshold -> BatteryAlert.LOW
    else -> BatteryAlert.NONE
}

/** Watches the battery, and notifies when it runs low in case another app is on screen. */
class Battery(private val context: Context, store: Store, scope: CoroutineScope) {
    private val _info = MutableStateFlow<BatteryInfo?>(null)
    val info: StateFlow<BatteryInfo?> = _info.asStateFlow()

    /** The home screen has its own large warning, so a pop-up over the top would only get in the way. */
    var launcherVisible = false
        set(value) {
            field = value
            if (value) notifications.cancel(NOTIFICATION_ID)
        }

    private val notifications = context.getSystemService(NotificationManager::class.java)

    init {
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Battery warnings", NotificationManager.IMPORTANCE_HIGH),
        )
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = read(intent)
        }
        // This broadcast is sticky, so the current level arrives straight away.
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let(::read)
        scope.launch {
            combine(_info.filterNotNull(), store.config) { b, c -> batteryAlert(b, c.batteryThreshold) }
                .distinctUntilChanged()
                .collectLatest { alert ->
                    delay(1500) // Gives the launcher time to appear if it is just starting.
                    if (alert == BatteryAlert.NONE) notifications.cancel(NOTIFICATION_ID)
                    else if (!launcherVisible) notify(alert)
                }
        }
    }

    private fun read(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return
        _info.value = BatteryInfo(
            percent = level * 100 / scale,
            charging = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
        )
    }

    private fun notify(alert: BatteryAlert) {
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        notifications.notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_alert)
                .setContentTitle("Please charge your ${context.deviceName}")
                .setContentText(if (alert == BatteryAlert.CRITICAL) "It will turn off soon." else "The battery is low.")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(open)
                .build(),
        )
    }

    private companion object {
        const val CHANNEL = "battery"
        const val NOTIFICATION_ID = 1
    }
}
