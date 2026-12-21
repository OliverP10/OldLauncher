package com.oldlauncher.app.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.oldlauncher.app.BRIGHTNESS_LEVELS
import com.oldlauncher.app.Brightness
import com.oldlauncher.app.R
import com.oldlauncher.app.Volume
import com.oldlauncher.app.deviceName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Sent by Android when the volume changes, such as from the buttons on the side. */
private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"

private class Control(
    val name: String,
    @param:DrawableRes val icon: Int,
    val fraction: Float,
    val less: String,
    val more: String,
    /** Null when it can't go any further that way. */
    val onLess: (() -> Unit)?,
    val onMore: (() -> Unit)?,
)

/**
 * Volume and brightness buttons, big enough to use without the fiddly pull-down panel. The volume buttons change
 * every volume together. Quieter stops at [lowestVolume] percent and Darker at the [lowestBrightness] step. They go
 * side by side when the space is wide and short, unless [stacked].
 */
@Composable
fun ControlsTile(lowestVolume: Int, lowestBrightness: Int, modifier: Modifier = Modifier, stacked: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val volume = remember { Volume(context) }
    val brightness = remember { Brightness(context) }
    // Goes up whenever something may have changed, to read the levels again.
    var changes by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { changes++ }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                changes++
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(VOLUME_CHANGED), ContextCompat.RECEIVER_EXPORTED)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                changes++
            }
        }
        context.contentResolver.registerContentObserver(
            Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS), false, observer,
        )
        onDispose {
            context.unregisterReceiver(receiver)
            context.contentResolver.unregisterContentObserver(observer)
        }
    }

    val controls = remember(changes, lowestVolume, lowestBrightness) {
        buildList {
            if (volume.canChange) {
                val (now, max) = volume.current to volume.max
                fun to(level: Int?, go: (Int) -> Unit): (() -> Unit)? =
                    level?.let { { go(it); changes++; beep(scope) } }
                add(
                    Control(
                        "Volume", R.drawable.ic_volume, now / max.toFloat(),
                        "Quieter", "Louder",
                        to(volume.quieterLevel(lowestVolume), volume::turnDownTo),
                        to(volume.louderLevel(lowestVolume), volume::turnUpTo),
                    ),
                )
            }
            // Until the carer allows it, there is no point showing buttons that do nothing.
            if (brightness.allowed) {
                val now = brightness.level
                fun to(level: Int): (() -> Unit)? =
                    level.takeIf { it in lowestBrightness..BRIGHTNESS_LEVELS && it != now }
                        ?.let { { brightness.set(it); changes++ } }
                add(
                    Control(
                        "Brightness", R.drawable.ic_brightness, now / BRIGHTNESS_LEVELS.toFloat(),
                        "Darker", "Brighter", to(now - 1), to((now + 1).coerceAtLeast(lowestBrightness)),
                    ),
                )
            }
        }
    }

    Surface(
        modifier,
        shape = TileShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.Center) {
            if (controls.isEmpty()) {
                Text("The volume can't be changed on this ${context.deviceName}", fontSize = 18.sp)
            } else if (maxWidth >= 640.dp && maxHeight < 220.dp && !stacked) {
                // Side by side on a tablet.
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    controls.forEachIndexed { i, control ->
                        // So Louder and Darker don't look like a pair.
                        if (i > 0) VerticalDivider(Modifier.padding(vertical = 8.dp), 2.dp, MaterialTheme.colorScheme.outline)
                        ControlRow(control, 96.dp, Modifier.weight(1f).fillMaxHeight())
                    }
                }
            } else {
                // One above the other when narrow, or tall enough for bigger buttons.
                Column(verticalArrangement = Arrangement.spacedBy(if (stacked) 24.dp else 8.dp)) {
                    controls.forEach { ControlRow(it, 160.dp, Modifier.weight(1f).fillMaxWidth()) }
                }
            }
        }
    }
}

@Composable
private fun ControlRow(control: Control, buttonHeight: Dp, modifier: Modifier) = Row(
    modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    val button = Modifier.weight(1f).heightIn(max = buttonHeight).fillMaxHeight()
    StepButton(control.less, control.onLess, button)
    Column(
        Modifier.weight(1.1f).clearAndSetSemantics {
            contentDescription = control.name
            progressBarRangeInfo = ProgressBarRangeInfo(control.fraction, 0f..1f)
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(control.icon), contentDescription = null, modifier = Modifier.size(28.dp))
            Fitted(control.name, TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold))
        }
        Box(
            Modifier.fillMaxWidth().height(14.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Box(
                Modifier.fillMaxHeight().fillMaxWidth(control.fraction.coerceIn(0f, 1f))
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
    StepButton(control.more, control.onMore, button)
}

@Composable
private fun StepButton(text: String, onClick: (() -> Unit)?, modifier: Modifier) = Button(
    onClick = { onClick?.invoke() },
    modifier = modifier,
    enabled = onClick != null,
    shape = TileShape,
    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
) {
    Fitted(text, TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center))
}

/** Shrinks to fit, so the words stay whole with large text on a narrow screen. */
@Composable
private fun Fitted(text: String, style: TextStyle) = BasicText(
    text,
    style = style.copy(color = LocalContentColor.current),
    maxLines = 1,
    autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = style.fontSize),
)

/** Lets them hear how loud it is now. */
fun beep(scope: CoroutineScope) {
    val tone = runCatching { ToneGenerator(Volume.STREAM, ToneGenerator.MAX_VOLUME) }.getOrNull() ?: return
    tone.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
    scope.launch {
        delay(400)
        tone.release()
    }
}
