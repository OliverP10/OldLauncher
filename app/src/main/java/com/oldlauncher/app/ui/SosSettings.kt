package com.oldlauncher.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import com.oldlauncher.app.Config
import com.oldlauncher.app.DEFAULT_SOS_MESSAGE
import com.oldlauncher.app.Method
import com.oldlauncher.app.R
import com.oldlauncher.app.WhatsAppHelper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.oldlauncher.app.app

@Composable
fun SosSettings(config: Config, onBack: () -> Unit) {
    val context = LocalContext.current
    val store = context.app.store
    var message by remember { mutableStateOf(config.sosMessage) }

    ScrollScreen("SOS button", onBack) {
        Note("Holding the button for a moment starts a 10 second countdown, which can be cancelled.")
        if (config.people.isEmpty()) {
            Text("Add someone to the home page first.", fontSize = 18.sp)
            return@ScrollScreen
        }

        Heading("Who to contact")
        config.people.forEach { person ->
            RadioRow(person.name, config.sosPersonId == person.id, person.number) {
                store.update { it.copy(sosPersonId = person.id) }
            }
        }
        RadioRow("Nobody", config.sosPerson == null, "Hides the SOS button") {
            store.update { it.copy(sosPersonId = null) }
        }

        val person = config.sosPerson ?: return@ScrollScreen
        Heading("How")
        Method.entries.forEach { method ->
            val detail = if (method != Method.WHATSAPP_MESSAGE) null else if (config.sosAutoSend) "Sends the message below" else
                "Opens the chat with the message typed in. WhatsApp makes them press send themselves, so a call is safer."
            RadioRow(method.label, config.sosMethod == method, detail) { store.update { it.copy(sosMethod = method) } }
        }
        MethodProblem(person.number, config.sosMethod)
        Note("If the chosen way can't start, the others are tried. It can't tell whether anyone answers.")

        Heading("WhatsApp message")
        OutlinedTextField(
            message,
            { new ->
                message = new
                store.update { it.copy(sosMessage = new.trim().ifEmpty { DEFAULT_SOS_MESSAGE }) }
            },
            Modifier.fillMaxWidth(),
        )
        AutoSend(config)
        OutlinedButton({ context.app.sos.start() }, Modifier.fillMaxWidth()) {
            Text("Try the SOS now", fontSize = 17.sp)
        }
        Note("This really contacts ${person.name}, so let them know first.")
        Note("For family, friends or a care line only. Apps can't ring 999, 112 or 911 by themselves, and nor can WhatsApp.")
    }
}

/** Whether the message is sent by itself, before the call, and the way to let it press send in WhatsApp. */
@Composable
private fun AutoSend(config: Config) {
    val context = LocalContext.current
    val store = context.app.store
    var checks by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { checks++ }
    val turnedOn = remember(checks) { WhatsAppHelper.isTurnedOn(context) }

    Choice("Send it by itself", listOf(false to "No", true to "Yes"), config.sosAutoSend) { on ->
        store.update { it.copy(sosAutoSend = on) }
    }
    Note(
        if (config.sosMethod == Method.WHATSAPP_MESSAGE) "Yes sends the message without anyone pressing send."
        else "Yes sends the message first, then calls. WhatsApp only allows one at a time, so the call starts a " +
            "moment later.",
    )
    if (!config.sosAutoSend) return
    if (turnedOn) {
        Note("Ready. If WhatsApp changes and the message can't be sent, the call still goes ahead.")
        return
    }
    Text(
        "To press send in WhatsApp, Android needs this allowed: open Accessibility, then ${context.getString(R.string.whatsapp_helper)}, and turn it on.",
        color = MaterialTheme.colorScheme.error, fontSize = 17.sp, lineHeight = 23.sp,
    )
    Button({ context.openSettings(WhatsAppHelper.settingsIntent()) }, Modifier.fillMaxWidth()) {
        Text("Open Accessibility", fontSize = 17.sp)
    }
    RestrictedNote()
}

/** Android blocks this setting for apps from outside the Play Store until it is allowed on the app's own page. */
@Composable
fun RestrictedNote() = Note(
    "If Android says it's a restricted setting: open Settings, then Apps, then " +
        "${LocalContext.current.getString(R.string.app_name)}. Tap the three dots at the top, choose Allow restricted " +
        "settings, then try again.",
)
