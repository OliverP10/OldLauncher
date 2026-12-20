package com.oldlauncher.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oldlauncher.app.Config
import com.oldlauncher.app.Method
import com.oldlauncher.app.WhatsAppHelper
import com.oldlauncher.app.SosState

/** Shown in place of everything else during an SOS. */
@Composable
fun SosScreen(state: SosState, config: Config, onRetry: () -> Unit, onClose: () -> Unit) {
    val name = config.sosPerson?.name.orEmpty()
    Column(
        Modifier.fillMaxSize().background(SosRed).safeDrawingPadding().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val width = Modifier.widthIn(max = 640.dp)
        Spacer(Modifier.weight(1f))
        when (state) {
            is SosState.Countdown -> {
                val message = config.sosMethod == Method.WHATSAPP_MESSAGE
                val autoSend = config.sosAutoSend && WhatsAppHelper.isRunning
                Line(
                    when {
                        message -> "Messaging $name in"
                        autoSend -> "Messaging and calling $name in"
                        else -> "Calling $name in"
                    },
                    34.sp, bold = true,
                )
                Line("${state.seconds}", 120.sp, bold = true)
                if (message && !autoSend) Line("When WhatsApp opens, press the green arrow to send", 24.sp)
                Spacer(Modifier.weight(1f))
                BigButton("Cancel", onClose, width, container = Color.White, content = Ink, minHeight = 130.dp)
            }
            is SosState.Done -> {
                Line("SOS", 56.sp, bold = true)
                Line(
                    when {
                        state.messageSent -> when (state.used) {
                            null -> "Sent a WhatsApp message to $name, but could not call them"
                            Method.WHATSAPP_MESSAGE -> "Sent a WhatsApp message to $name"
                            else -> "Sent a WhatsApp message to $name, and tried to call them"
                        }
                        else -> when (state.used) {
                            null -> "Could not contact $name"
                            Method.WHATSAPP_MESSAGE -> "WhatsApp opened with a message to $name. Did you press send?"
                            Method.PHONE, Method.WHATSAPP_CALL, Method.WHATSAPP_VIDEO -> "Tried to call $name"
                        }
                    },
                    28.sp,
                )
                Spacer(Modifier.weight(1f))
                BigButton("Try again", onRetry, width, container = Color.White, content = Ink, minHeight = 110.dp)
                BigButton("Close", onClose, width, container = DarkRed, content = Color.White)
            }
            SosState.Idle -> Unit
        }
    }
}

@Composable
private fun Line(text: String, size: TextUnit, bold: Boolean = false) = Text(
    text,
    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    color = Color.White,
    fontSize = size,
    lineHeight = size * 1.2f,
    fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
    textAlign = TextAlign.Center,
)
