package com.oldlauncher.app.ui

import android.app.Activity
import android.appwidget.AppWidgetProviderInfo
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.oldlauncher.app.AllApps
import com.oldlauncher.app.AppEntry
import com.oldlauncher.app.AppLink
import com.oldlauncher.app.Brightness
import com.oldlauncher.app.Config
import com.oldlauncher.app.Controls
import com.oldlauncher.app.Corner
import com.oldlauncher.app.ControlsPlace
import com.oldlauncher.app.HomeItem
import com.oldlauncher.app.Media
import com.oldlauncher.app.MediaButtons
import com.oldlauncher.app.Method
import com.oldlauncher.app.Person
import com.oldlauncher.app.Reach
import com.oldlauncher.app.Sized
import com.oldlauncher.app.Volume
import com.oldlauncher.app.WebLink
import com.oldlauncher.app.Widget
import com.oldlauncher.app.WidgetButton
import com.oldlauncher.app.WidgetChoice
import com.oldlauncher.app.app
import com.oldlauncher.app.cleanNumber
import com.oldlauncher.app.cleanUrl
import com.oldlauncher.app.deviceName
import com.oldlauncher.app.findSaved
import com.oldlauncher.app.openWebPage
import com.oldlauncher.app.quietest
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What can be added to the home page. Each one goes on to its own page, and then back to editing the page. */
@Composable
fun AddMenuScreen(config: Config, open: (Page) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val store = context.app.store
    fun newId() = UUID.randomUUID().toString()
    ScrollScreen("Add to the home page", onBack) {
        Note("It goes at the end of the page. Use the arrows to move it after.")
        SettingRow("A person", "Calls or messages them at a touch", onClick = {
            val method = if (Reach.canPhone(context)) Method.PHONE else Method.WHATSAPP_VIDEO
            open(Page.Edit(Person(newId(), name = "", number = "", method = method)))
        })
        SettingRow("An app", onClick = { open(Page.AddApp) })
        SettingRow("A web page", onClick = { open(Page.Edit(WebLink(newId(), name = "", url = ""))) })
        SettingRow("A widget", "Shows something from an app, such as the weather or messages", onClick = {
            open(Page.AddWidget())
        })
        SettingRow("A button from a widget", "Presses one button in a widget, such as one that starts a voice chat", onClick = {
            open(Page.AddWidget(forButton = true))
        })
        if (!config.showAllApps) {
            SettingRow("All apps button", "Opens a list of every app on the ${context.deviceName}", onClick = {
                store.update { it.with(AllApps) }
                open(Page.Edit(AllApps))
            })
        }
        if (config.items.none { it is MediaButtons }) {
            SettingRow("Play and pause buttons", "Big Previous, Play and Next buttons for music, the radio or a podcast", onClick = {
                val media = MediaButtons()
                store.update { it.with(media) }
                open(Page.Edit(media))
            })
        }
        if (config.items.none { it is Controls }) {
            SettingRow("Volume and brightness buttons", "Big buttons for louder, quieter, brighter and darker", onClick = {
                val controls = Controls(place = ControlsPlace.TILE)
                store.update { it.with(controls) }
                // Where they go, and permission for the brightness buttons if that's still needed.
                open(Page.Edit(controls))
            })
        }
    }
}

fun HomeItem.title(context: Context, apps: List<AppEntry>): String = when (this) {
    is Person -> name
    is WebLink -> name
    is AppLink -> apps.findSaved(id)?.label ?: "Removed app"
    is Widget -> context.app.widgets.label(widgetId) ?: "Removed widget"
    is Controls -> "Volume and brightness"
    is MediaButtons -> "Play and pause"
    is WidgetButton -> name
    AllApps -> "All apps"
}

@Composable
fun AddAppScreen(config: Config, apps: List<AppEntry>, onBack: () -> Unit) {
    val store = LocalContext.current.app.store
    val used = config.items.filterIsInstance<AppLink>().mapNotNull { apps.findSaved(it.id)?.component }.toSet()
    ScrollScreen("Add an app", onBack) {
        apps.filter { it.component !in used }.forEach { app ->
            SettingRow(
                app.label,
                onClick = {
                    store.update { it.with(AppLink(app.component)) }
                    onBack()
                },
                leading = { AppIcon(app.icon, Modifier.size(40.dp)) },
            )
        }
    }
}

@Composable
fun AddWidgetScreen(forButton: Boolean, onPick: (AppWidgetProviderInfo) -> Unit, onBack: () -> Unit) {
    val widgets = LocalContext.current.app.widgets
    val choices by produceState<List<WidgetChoice>?>(null) { value = widgets.choices() }
    ScrollScreen(if (forButton) "Which widget has the button?" else "Add a widget", onBack) {
        if (forButton) {
            Note(
                "Choose the widget, then the button in it. The tile presses that button, such as one that starts " +
                    "a voice chat. The widget itself stays out of sight.",
            )
        }
        val list = choices
        if (list == null) Note("Looking for widgets...")
        if (list != null && list.isEmpty()) Note("None of the installed apps have widgets.")
        list?.forEach { choice ->
            SettingRow(
                choice.label, choice.appLabel,
                onClick = { onPick(choice.info) },
                leading = {
                    Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
                        choice.preview?.let {
                            Image(remember(it) { it.asImageBitmap() }, contentDescription = null)
                        }
                    }
                },
            )
        }
    }
}

@Composable
fun EditItemScreen(
    config: Config,
    item: HomeItem,
    isNew: Boolean,
    apps: List<AppEntry>,
    onResize: (Sized) -> Unit,
    onPickButton: (WidgetButton) -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    when (item) {
        is Person -> EditPerson(item, isNew, onDone)
        is WebLink -> EditLink(item, isNew, onDone)
        is AppLink -> ScrollScreen(item.title(context, apps), onDone) {
            PinChoice(item)
            RemoveButton(item, "this app", onDone)
        }
        AllApps -> ScrollScreen("All apps", onDone) {
            Note("Choose which apps are in the list in Carer settings, All apps list.")
            PinChoice(item)
            RemoveButton(item, "the All apps button", onDone)
        }
        is Widget -> EditWidget(item, onResize, onDone)
        is MediaButtons -> EditMedia(config.items.find { it.id == item.id } as? MediaButtons ?: item, onResize, onDone)
        is WidgetButton -> EditWidgetButton(item, { onPickButton(item) }, onDone)
        // As it is now, as its place and size change on this page.
        is Controls -> EditControls(config.items.find { it.id == item.id } as? Controls ?: item, config, onResize, onDone)
    }
}

@Composable
private fun EditMedia(item: MediaButtons, onResize: (Sized) -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val media = remember { Media(context) }
    var checks by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { checks++ }
    val allowed = remember(checks) { media.canSeeWhat }
    ScrollScreen("Play and pause", onDone) {
        Note(
            "These work whatever is playing, or was playing last. Play may do nothing if nothing has been played for a " +
                "while, so put the app for it on the page too. YouTube stops when it is left, unless it is paid for.",
        )
        BigButton("Change size", { onResize(item) })
        Heading("What is playing")
        if (allowed) Note("Its name and picture show on the tile, when there is room.")
        else {
            Note(
                "The tile can show the name of what is playing. Android only allows that along with seeing every " +
                    "notification. This app doesn't read them, and the buttons work without it.",
            )
            BigButton("Show what is playing", { context.openSettings(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) })
            Note("On the next screen, turn on \"OldLauncher, what is playing\", then press Back until you are here again.")
        }
        PinChoice(item)
        RemoveButton(item, "the play and pause buttons", onDone)
    }
}

@Composable
private fun EditControls(controls: Controls, config: Config, onResize: (Sized) -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val store = context.app.store
    val scope = rememberCoroutineScope()
    val volume = remember { Volume(context) }
    val brightness = remember { Brightness(context) }
    var checks by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { checks++ }
    val allowed = remember(checks) { brightness.allowed }
    ScrollScreen("Volume and brightness", onDone) {
        Heading("Where they go")
        ControlsPlace.entries.forEach { place ->
            RadioRow(place.label, controls.place == place, place.detail) {
                store.update { it.with(controls.copy(place = place)) }
            }
        }
        if (controls.canResize) BigButton("Change size", { onResize(controls) })

        Heading("Limits")
        Note(
            "So the sound and the screen can't be turned down too far by mistake. These limits are for the big " +
                "buttons. The ${context.deviceName}'s own volume keys and pull-down panel can still go lower.",
        )
        Choice(
            "Quietest the Quieter button goes",
            listOf(0 to "Just above silent", 20 to "Quiet", 35 to "Medium", 50 to "Halfway"),
            config.lowestVolume,
        ) { percent ->
            store.update { it.copy(lowestVolume = percent) }
            volume.set(quietest(volume.max, percent))
            beep(scope) // So you can hear how quiet that is.
        }
        Note("A beep plays at that volume. Use Louder to go back up.")
        if (allowed) {
            Choice(
                "Darkest the Darker button goes",
                listOf(1 to "As dark as it goes", 2 to "Very dim", 3 to "Dim", 4 to "Medium", 5 to "Halfway"),
                config.lowestBrightness,
            ) { level ->
                store.update { it.copy(lowestBrightness = level) }
                brightness.set(level) // So you can see how dark that is.
            }
            Note("The screen changes to show how dark that is. Use Brighter to go back up.")
        }

        Heading("Volume")
        Note("Quieter and Louder change every volume together: videos, music, calls, ringing, notifications and alarms.")
        Heading("Brightness")
        if (allowed) {
            Note("Brightness changes the whole screen, in other apps too. It turns off automatic brightness.")
        } else {
            Note("Android needs your OK before the brightness buttons can work. Until then, only volume is shown.")
            BigButton("Allow brightness buttons", { context.openSettings(brightness.askIntent()) })
            Note("On the next screen, turn on \"Allow modifying system settings\", then press Back.")
        }
        if (controls.place != ControlsPlace.TOP) PinChoice(controls)
        RemoveButton(controls, "the volume and brightness buttons", onDone)
    }
}

/** Takes something off the page, after checking. */
@Composable
fun RemoveButton(item: HomeItem, name: String, onDone: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    val red = MaterialTheme.colorScheme.error
    OutlinedButton(
        { asking = true }, Modifier.fillMaxWidth().heightIn(min = 56.dp),
        border = BorderStroke(2.dp, red),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = red),
    ) {
        Icon(Icons.Default.Delete, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text("Remove from the home page", fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
    if (asking) RemoveDialog(item, name, onRemoved = { asking = false; onDone() }, onKeep = { asking = false })
}

/** Asks before taking [item] off the page, and tidies up after it. */
@Composable
fun RemoveDialog(item: HomeItem, name: String, onRemoved: () -> Unit, onKeep: () -> Unit) {
    val context = LocalContext.current
    val store = context.app.store
    val isSos = remember(item.id) { store.config.value.sosPersonId == item.id }
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text("Remove $name?") },
        text = {
            Text(
                when {
                    isSos -> "The SOS button contacts them, so it will be hidden until you choose someone else."
                    item is AppLink -> "The app stays installed."
                    else -> "You can add it again later."
                },
            )
        },
        confirmButton = {
            TextButton({
                store.update { it.without(item.id) }
                context.app.photos.prune(store.config.value)
                if (item is Widget) context.app.widgets.delete(item.widgetId)
                if (item is WidgetButton) context.app.widgets.delete(item.widgetId)
                onRemoved()
            }) { Text("Remove", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onKeep) { Text("Keep") } },
    )
}

@Composable
private fun PhotoChooser(photo: String?, name: String?, icon: String? = null, onChange: (String?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val saved = context.app.photos.import(uri)
            if (saved != null) onChange(saved)
            else Toast.makeText(context, "That photo couldn't be opened", Toast.LENGTH_LONG).show()
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Picture(photo, name, Modifier.size(110.dp), icon)
        Column {
            OutlinedButton({
                pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) { Text("Choose photo", fontSize = 17.sp) }
            if (photo != null) TextButton({ onChange(null) }) { Text("Remove photo", fontSize = 17.sp) }
        }
    }
}

@Composable
private fun EditPerson(original: Person, isNew: Boolean, onDone: () -> Unit) {
    val context = LocalContext.current
    val store = context.app.store
    var person by remember { mutableStateOf(original) }

    // The picker shares just the chosen entry, so this works without access to every contact.
    val pickContact = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null) {
            context.readContact(uri)?.let { (name, number) -> person = person.copy(name = name, number = number) }
        }
    }

    ScrollScreen(if (isNew) "Add a person" else "Edit ${original.name}", onDone) {
        PhotoChooser(person.photo, person.name) { person = person.copy(photo = it) }
        OutlinedButton(
            {
                try {
                    pickContact.launch(Intent(Intent.ACTION_PICK).setType(Phone.CONTENT_TYPE))
                } catch (e: ActivityNotFoundException) {
                    Toast.makeText(context, "There is no contacts app to choose from", Toast.LENGTH_LONG).show()
                }
            },
            Modifier.fillMaxWidth(),
        ) { Text("Fill in from contacts", fontSize = 17.sp) }
        OutlinedTextField(
            person.name, { person = person.copy(name = it) },
            Modifier.fillMaxWidth(),
            label = { Text("Name") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
        )
        OutlinedTextField(
            person.number, { person = person.copy(number = it) },
            Modifier.fillMaxWidth(),
            label = { Text("Phone number, with country code for WhatsApp") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        )
        Heading("When their photo is tapped")
        Method.entries.forEach { method ->
            RadioRow(method.label, person.method == method) { person = person.copy(method = method) }
        }
        MethodProblem(person.number, person.method)
        BigButton(
            "Save",
            {
                val saved = person.copy(name = person.name.trim(), number = cleanNumber(person.number))
                store.update { it.with(saved) }
                context.app.photos.prune(store.config.value)
                onDone()
            },
            enabled = person.name.isNotBlank() && cleanNumber(person.number).any { it.isDigit() },
        )
        if (!isNew) PinChoice(original)
        if (!isNew) RemoveButton(original, original.name, onDone)
    }
}

/** Warns the carer now about anything that would stop a call later. */
@Composable
fun MethodProblem(number: String, method: Method) {
    val context = LocalContext.current
    val cleaned = cleanNumber(number)
    val problem by produceState<String?>(null, cleaned, method) {
        delay(400) // Waits for a pause in typing.
        value = if (cleaned.isEmpty()) null else Reach.problem(context, cleaned, method)
    }
    problem?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 17.sp, lineHeight = 23.sp) }
}

private fun Context.readContact(uri: Uri): Pair<String, String>? =
    contentResolver.query(uri, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0).orEmpty() to it.getString(1).orEmpty() else null
    }

@Composable
private fun EditLink(original: WebLink, isNew: Boolean, onDone: () -> Unit) {
    val context = LocalContext.current
    val store = context.app.store
    var link by remember { mutableStateOf(original) }
    val url = cleanUrl(link.url)

    ScrollScreen(if (isNew) "Add a web page" else "Edit ${original.name}", onDone) {
        if (isNew && original.url.isEmpty()) {
            Note("You can also open the page in Chrome, tap Share and choose Add to home page.")
        }
        PhotoChooser(link.photo, null, link.icon.takeIf { link.url == original.url }) { link = link.copy(photo = it) }
        if (link.photo == null) Note("Without a photo, the web site's own icon is used if it has one.")
        OutlinedTextField(
            link.name, { link = link.copy(name = it) },
            Modifier.fillMaxWidth(),
            label = { Text("Name") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
        )
        OutlinedTextField(
            link.url, { link = link.copy(url = it) },
            Modifier.fillMaxWidth(),
            label = { Text("Web address, such as bbc.co.uk/news") },
            isError = link.url.isNotBlank() && url == null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        OutlinedButton(
            { url?.let { openWebPage(context, it) } }, Modifier.fillMaxWidth(), enabled = url != null,
        ) { Text("Try it in Chrome", fontSize = 17.sp) }
        BigButton(
            "Save",
            {
                // A different address needs that site's icon instead.
                val icon = link.icon.takeIf { url == original.url }
                store.update { it.with(link.copy(name = link.name.trim(), url = checkNotNull(url), icon = icon)) }
                context.app.photos.prune(store.config.value)
                onDone()
            },
            enabled = link.name.isNotBlank() && url != null,
        )
        if (!isNew) PinChoice(original)
        if (!isNew) RemoveButton(original, original.name, onDone)
    }
}

@Composable
private fun EditWidget(widget: Widget, onResize: (Sized) -> Unit, onDone: () -> Unit) {
    val label = LocalContext.current.app.widgets.label(widget.widgetId)
    ScrollScreen(label ?: "Removed widget", onDone) {
        if (label != null) {
            BigButton("Change size", { onResize(widget) })
            Note("You can also do this from Edit the home screen.")
        }
        PinChoice(widget)
        RemoveButton(widget, "this widget", onDone)
    }
}

/** Keeps [item] in a top corner of the page, where it stays whatever else is added or moved. */
@Composable
fun PinChoice(item: HomeItem) {
    val store = LocalContext.current.app.store
    val pins = store.config.collectAsState().value.pins
    Choice(
        "Pin to a corner",
        listOf<Pair<Corner?, String>>(null to "Not pinned") + Corner.entries.map { it to it.label },
        pins[item.id],
    ) { corner -> store.update { it.pinned(item.id, corner) } }
    Note("Pinned, it stays in that corner of the home page, and everything else goes around it.")
}
