package com.oldlauncher.app.ui

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key as keyed
import android.text.format.DateFormat
import com.oldlauncher.app.HelperJob
import android.Manifest
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.oldlauncher.app.Config
import com.oldlauncher.app.HELPER_VOICES
import com.oldlauncher.app.R
import com.oldlauncher.app.app
import com.oldlauncher.app.deviceName
import com.oldlauncher.app.has
import com.oldlauncher.app.helper.ScreenHelper
import com.oldlauncher.app.WhatsAppHelper

@Composable
fun HelperSettings(config: Config, onTry: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val store = context.app.store
    val device = context.deviceName
    var key by remember { mutableStateOf(store.geminiKey) }
    var showKey by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(config.helperName) }
    var notes by remember { mutableStateOf(config.helperNotes) }
    var checks by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { checks++ }
    val canSee = remember(checks) { ScreenHelper.isTurnedOn(context) }
    val canHear = remember(checks) { context.has(Manifest.permission.RECORD_AUDIO) }

    ScrollScreen("Voice helper", onBack) {
        Note(
            "A Help button by the clock. Pressing it starts Gemini, Google's assistant, which listens and talks back. " +
                "It can see the screen, point at what to press, or press it, and helps with things like email and " +
                "messages. It keeps going in other apps until it is stopped: by pressing the button again, the Stop " +
                "helper button, saying so, turning the screen off, or a call. After 3 quiet minutes it says goodbye.",
        )
        SwitchRow("Show the Help button", config.helperOn, "By the clock, at the top of the home screen") { on ->
            store.update { it.copy(helperOn = on) }
        }
        if (!config.helperOn) return@ScrollScreen

        Heading("Gemini key")
        OutlinedTextField(
            key,
            { new ->
                key = new
                store.geminiKey = new
            },
            Modifier.fillMaxWidth(),
            label = { Text("API key") },
            singleLine = true,
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            trailingIcon = { TextButton({ showKey = !showKey }) { Text(if (showKey) "Hide" else "Show") } },
        )
        Note(
            "Make a free key at aistudio.google.com/apikey, signed in with a Google account, and paste it here. It is " +
                "kept on this $device only. On the free plan Google may use what is said and shown on screen, " +
                "while the helper is on, to improve its products. Google says it doesn't with a key that has billing set up.",
        )
        TextButton({ context.openSettings(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))) }) {
            Text("Open Google AI Studio", fontSize = 17.sp)
        }

        Heading("What should it call her?")
        OutlinedTextField(
            name,
            { new ->
                name = new
                store.update { it.copy(helperName = new.trim()) }
            },
            Modifier.fillMaxWidth(),
            label = { Text("Name, such as Nan or Mary") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
        )

        Choice("Voice", HELPER_VOICES.map { (voice, sound) -> voice to sound }, config.helperVoice) { voice ->
            store.update { it.copy(helperVoice = voice) }
        }
        Note("All are women's voices, speaking British English. Try the helper to hear the chosen one. The SOS countdown uses it too.")

        Choice("When should it answer?", HELPER_WAITS, config.helperWait) { wait -> store.update { it.copy(helperWait = wait) } }
        Note("Choose the long pause if it starts talking before she has finished.")
        SwitchRow("The television or radio is often on", config.helperNoisy, "It takes less notice of quiet sounds, so she needs to speak up and be near") { on ->
            store.update { it.copy(helperNoisy = on) }
        }

        Heading("Notes for the helper")
        OutlinedTextField(
            notes,
            { new ->
                notes = new
                store.update { it.copy(helperNotes = new) }
            },
            Modifier.fillMaxWidth().heightIn(min = 120.dp),
            label = { Text("Anything it should know") },
            placeholder = { Text("Such as: Sue is her daughter. Her emails are mostly from the doctor's surgery.") },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )

        Heading("Jobs to follow")
        Note("Things she asks for, and how they are done on this $device. The helper goes by these instead of working it out.")
        config.helperJobs.forEachIndexed { i, job ->
            fun change(to: HelperJob?) = store.update { c ->
                c.copy(helperJobs = c.helperJobs.toMutableList().apply { if (to == null) removeAt(i) else set(i, to) })
            }
            // Kept here as it is typed, so the cursor stays put.
            keyed(i, config.helperJobs.size) {
                var called by remember { mutableStateOf(job.name) }
                var steps by remember { mutableStateOf(job.steps) }
                OutlinedTextField(
                    called, { called = it; change(HelperJob(it, steps)) }, Modifier.fillMaxWidth(),
                    label = { Text("What she wants") }, placeholder = { Text("See the grandchildren's photos") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                OutlinedTextField(
                    steps, { steps = it; change(HelperJob(called, it)) }, Modifier.fillMaxWidth().heightIn(min = 110.dp),
                    label = { Text("How to do it, one step to a line") }, placeholder = { Text("Open WhatsApp\nPress Family") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                TextButton({ change(null) }) { Text("Remove this job", fontSize = 17.sp) }
            }
        }
        BigButton("Add a job", { store.update { it.copy(helperJobs = it.helperJobs + HelperJob("", "")) } })

        val troubles by store.troubles.collectAsState()
        Heading("What has gone wrong lately")
        if (troubles.isEmpty()) Note("Nothing yet. Anything that does is listed here, without what was said or written.")
        else {
            Note("Without what was said or written. If one thing keeps coming up, a note or a job above may help.")
            troubles.asReversed().take(SHOWN_TROUBLES).forEach {
                SettingRow(it.says, DateFormat.format("EEEE d MMMM, h:mm a", it.at).toString())
            }
            TextButton({ store.clearTroubles() }) { Text("Clear the list", fontSize = 17.sp) }
        }

        Heading("Allowed")
        SettingRow(
            "Microphone", if (canHear) "Allowed" else "Needed, so it can hear her. Android asks the first time the helper starts",
        )
        SettingRow(
            "Screen helper",
            if (canSee) "On: it can see the screen, point at buttons and press them"
            else "Off: it can only talk. Turn on ${context.getString(R.string.screen_helper)}",
            trailing = if (canSee) null else ({
                TextButton({ context.openSettings(WhatsAppHelper.settingsIntent()) }) { Text("Fix", fontSize = 17.sp) }
            }),
        )
        if (!canSee) RestrictedNote()

        BigButton("Try the helper", onTry, enabled = key.isNotBlank())
        if (key.isBlank()) Note("Add a Gemini key first.")
    }
}

private const val SHOWN_TROUBLES = 15
private val HELPER_WAITS = listOf(800 to "Quickly", 1200 to "After a short pause", 2200 to "After a long pause")
