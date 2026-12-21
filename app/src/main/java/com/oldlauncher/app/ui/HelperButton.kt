package com.oldlauncher.app.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oldlauncher.app.R
import com.oldlauncher.app.helper.Helper
import com.oldlauncher.app.helper.HelperState

val HelperViolet = Color(0xFF5B3FD9)
private val HelperBright = Color(0xFF8E6CFF)

/**
 * Starts the voice helper, and stops it. While it is on it glows and pulses, and says Stop, so it is plain that it
 * is listening and how to end it.
 */
@Composable
fun HelperButton(onPress: () -> Unit, width: Dp) {
    val state by Helper.state.collectAsStateWithLifecycle()
    val on = state != HelperState.OFF
    val pulse by rememberInfiniteTransition(label = "helper").animateFloat(
        0f, 1f, infiniteRepeatable(tween(if (state == HelperState.SPEAKING) 500 else 1100), RepeatMode.Reverse), label = "pulse",
    )
    val glow = if (on) pulse else 0f
    Box(
        Modifier
            .size(width = width, height = 68.dp)
            .scale(if (on) 1f + 0.04f * glow else 1f)
            .clip(TileShape)
            .background(if (on) lerp(HelperViolet, HelperBright, glow) else HelperViolet)
            .border(if (on) 4.dp else 0.dp, if (on) Color.White else Color.Transparent, TileShape)
            .clickable(onClick = onPress)
            .clearAndSetSemantics {
                contentDescription = if (on) "Stop the helper" else "Helper. Talk to Gemini for help."
                role = Role.Button
                onClick { onPress(); true }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (on) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(16.dp).background(Color.White))
                    Text("Stop", color = Color.White, fontSize = 24.sp, lineHeight = 26.sp, fontWeight = FontWeight.Black)
                }
                Text(
                    when (state) {
                        HelperState.STARTING -> "Starting…"
                        HelperState.SPEAKING -> "Speaking"
                        HelperState.RECONNECTING -> "Reconnecting"
                        else -> "Listening"
                    },
                    color = Color.White, fontSize = 14.sp, lineHeight = 16.sp,
                )
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(painterResource(R.drawable.ic_helper), contentDescription = null, tint = Color.White, modifier = Modifier.size(30.dp))
                Text("Help", color = Color.White, fontSize = 24.sp, lineHeight = 26.sp, fontWeight = FontWeight.Black)
            }
        }
    }
}
