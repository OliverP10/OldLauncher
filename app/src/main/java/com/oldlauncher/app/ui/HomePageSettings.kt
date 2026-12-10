package com.oldlauncher.app.ui

import android.app.Activity
import android.appwidget.AppWidgetProviderInfo
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.oldlauncher.app.AppEntry
import com.oldlauncher.app.AppLink
import com.oldlauncher.app.Brightness
import com.oldlauncher.app.Controls
import com.oldlauncher.app.ControlsPlace
import com.oldlauncher.app.FULL_WIDTH
import com.oldlauncher.app.Sized
import com.oldlauncher.app.Volume
import com.oldlauncher.app.deviceName
import com.oldlauncher.app.quietest
import com.oldlauncher.app.R
import com.oldlauncher.app.Config
import com.oldlauncher.app.HomeItem
import com.oldlauncher.app.Method
import com.oldlauncher.app.Person
import com.oldlauncher.app.Reach
import com.oldlauncher.app.WebLink
import com.oldlauncher.app.Widget
import com.oldlauncher.app.WidgetChoice
import com.oldlauncher.app.app
import com.oldlauncher.app.cleanNumber
import com.oldlauncher.app.cleanUrl
import com.oldlauncher.app.findSaved
import com.oldlauncher.app.moved
import com.oldlauncher.app.openWebPage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/** Everything on the home page, in order. */
@Composable
fun HomePageSettings(
    config: Config,
    apps: List<AppEntry>,
    open: (Page) -> Unit,
    onArrange: () -> Unit,
    onResize: (Sized) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val store = context.app.store
    fun newId() = UUID.randomUUID().toString()
    ScrollScreen("Home page", onBack) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AddButton("Add person", Modifier.weight(1f)) {
                val method = if (Reach.canPhone(context)) Method.PHONE else Method.WHATSAPP_VIDEO
                open(Page.Edit(Person(newId(), name = "", number = "", method = method)))
            }
            AddButton("Add app", Modifier.weight(1f)) { open(Page.AddApp) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AddButton("Add web page", Modifier.weight(1f)) { open(Page.Edit(WebLink(newId(), name = "", url = ""))) }
            AddButton("Add widget", Modifier.weight(1f)) { open(Page.AddWidget) }
        }
        if (config.items.none { it is Controls }) {
            AddButton("Add volume and brightness buttons", Modifier.fillMaxWidth()) {
                val controls = Controls(place = ControlsPlace.TILE)
                store.update { it.with(controls) }
                // Where they go, and permission for the brightness buttons if that's still needed.
                open(Page.Edit(controls))
            }
        }
        if (config.items.isNotEmpty()) BigButton("Edit the home screen", onArrange)
        Heading("On the page, in order")
        if (config.items.isEmpty()) Note("Nothing yet. Use the buttons above to add something.")
        config.items.forEachIndexed { index, item ->
            val title = item.title(context, apps)
            SettingRow(
                title, item.kind(),
                onClick = { open(Page.Edit(item)) },
                leading = { ItemPicture(item, apps) },
            ) {
                if (item is Sized && item.canResize) {
                    OutlinedButton({ onResize(item) }) { Text("Size", fontSize = 16.sp) }
                }
                MoveButtons(title, index, config.items.size) { by ->
                    store.update { it.copy(items = it.items.moved(index, by)) }
                }
            }
        }
    }
}

@Composable
private fun AddButton(text: String, modifier: Modifier, onClick: () -> Unit) =
    OutlinedButton(onClick, modifier) { Text(text, fontSize = 17.sp) }

fun HomeItem.title(context: Context, apps: List<AppEntry>): String = when (this) {
    is Person -> name
    is WebLink -> name
    is AppLink -> apps.findSaved(id)?.label ?: "Removed app"
    is Widget -> context.app.widgets.label(widgetId) ?: "Removed widget"
    is Controls -> "Volume and brightness"
}

private fun HomeItem.kind(): String = when (this) {
    is Person -> method.label
    is WebLink -> "Web page"
    is AppLink -> "App"
    is Widget -> "Widget, ${sizeText()}"
    is Controls -> when (place) {
        ControlsPlace.PAGE -> "On the page, ${sizeText()}"
        ControlsPlace.TOP -> "Fixed at the top"
        ControlsPlace.TILE -> "A tile that opens them"
    }
}

private fun Sized.sizeText(): String =
    if (columns >= FULL_WIDTH) "the full width and $rows tall" else "$columns wide and $rows tall"

@Composable
private fun ItemPicture(item: HomeItem, apps: List<AppEntry>) {
    val size = Modifier.size(48.dp)
    when (item) {
        is Person -> Picture(item.photo, item.name, size)
        is WebLink -> Picture(item.photo, null, size, item.icon)
        is AppLink -> apps.findSaved(item.id)?.let { AppIcon(it.icon, size) } ?: Box(size)
        is Widget -> Box(size)
        is Controls -> Icon(painterResource(R.drawable.ic_volume), contentDescription = null, modifier = size)
    }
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
fun AddWidgetScreen(onPick: (AppWidgetProviderInfo) -> Unit, onBack: () -> Unit) {
    val widgets = LocalContext.current.app.widgets
    val choices by produceState<List<WidgetChoice>?>(null) { value = widgets.choices() }
    ScrollScreen("Add a widget", onBack) {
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
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    when (item) {
        is Person -> EditPerson(item, isNew, onDone)
        is WebLink -> EditLink(item, isNew, onDone)
        is AppLink -> ScrollScreen(item.title(context, apps), onDone) { RemoveButton(item, "this app", onDone) }
        is Widget -> EditWidget(item, onResize, onDone)
        // As it is now, as its place and size change on this page.
        is Controls -> EditControls(config.items.find { it.id == item.id } as? Controls ?: item, config, onResize, onDone)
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
        Note("Volume is for videos, music and the radio. Ringing, alarms and calls keep their own volume.")
        Heading("Brightness")
        if (allowed) {
            Note("Brightness changes the whole screen, in other apps too. It turns off automatic brightness.")
        } else {
            Note("Android needs your OK before the brightness buttons can work. Until then, only volume is shown.")
            BigButton("Allow brightness buttons", { context.openSettings(brightness.askIntent()) })
            Note("On the next screen, turn on \"Allow modifying system settings\", then press Back.")
        }
        RemoveButton(controls, "the volume and brightness buttons", onDone)
    }
}

/** Takes something off the page, after checking. */
@Composable
private fun RemoveButton(item: HomeItem, name: String, onDone: () -> Unit) {
    val context = LocalContext.current
    val store = context.app.store
    var asking by remember { mutableStateOf(false) }
    TextButton({ asking = true }, Modifier.fillMaxWidth()) {
        Text("Remove from the home page", color = MaterialTheme.colorScheme.error, fontSize = 17.sp)
    }
    if (!asking) return
    val isSos = remember { store.config.value.sosPersonId == item.id }
    AlertDialog(
        onDismissRequest = { asking = false },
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
                onDone()
            }) { Text("Remove") }
        },
        dismissButton = { TextButton({ asking = false }) { Text("Keep") } },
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
        RemoveButton(widget, "this widget", onDone)
    }
}
