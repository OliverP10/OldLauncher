package com.oldlauncher.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import com.oldlauncher.app.Config
import com.oldlauncher.app.DEFAULT_SOS_MESSAGE
import com.oldlauncher.app.Method
import com.oldlauncher.app.app

@Composable
fun SosSettings(config: Config, onBack: () -> Unit) {
    val context = LocalContext.current
    val store = context.app.store
    var message by remember { mutableStateOf(config.sosMessage) }

    ScrollScreen("SOS button", onBack) {
        Note("Holding the button for a moment starts a 5 second countdown, which can be cancelled.")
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
            val detail = if (method != Method.WHATSAPP_MESSAGE) null else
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
        OutlinedButton({ context.app.sos.start() }, Modifier.fillMaxWidth()) {
            Text("Try the SOS now", fontSize = 17.sp)
        }
        Note("This really contacts ${person.name}, so let them know first.")
        Note("For family, friends or a care line only. Apps can't ring 999, 112 or 911 by themselves, and nor can WhatsApp.")
    }
}
