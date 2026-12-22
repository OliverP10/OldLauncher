package com.oldlauncher.app.ui

import android.appwidget.AppWidgetProviderInfo
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableIntStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.oldlauncher.app.AllApps
import com.oldlauncher.app.R
import com.oldlauncher.app.WhatsAppHelper
import com.oldlauncher.app.helper.BigNavBar
import com.oldlauncher.app.helper.ScreenHelper
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oldlauncher.app.AppEntry
import com.oldlauncher.app.CRITICAL_BATTERY
import com.oldlauncher.app.Config
import com.oldlauncher.app.HomeItem
import com.oldlauncher.app.Sized
import com.oldlauncher.app.WidgetButton
import com.oldlauncher.app.app
import com.oldlauncher.app.deviceName

/** A page of settings. Each names the page its Back button leads to. */
sealed class Page(val parent: Page?) {
    data object Menu : Page(null)
    /** Editing the home screen itself, where the pages below it lead back to. It isn't a page of settings. */
    data object EditMode : Page(null)
    data object AddMenu : Page(EditMode)
    data object AddApp : Page(EditMode)
    /** [forButton] when the widget is wanted for one of its buttons, rather than to show on the page. */
    data class AddWidget(val forButton: Boolean = false) : Page(EditMode)

    /** Choosing a button in a widget. [existing] is the tile being changed, or null for a new one. */
    data class PickButton(val widgetId: Int, val existing: WidgetButton?) : Page(EditMode)
    data class Edit(val item: HomeItem) : Page(EditMode)
    data object Sos : Page(Menu)
    data object AllApps : Page(Menu)
    data object Display : Page(Menu)
    data object Helper : Page(Menu)
}

@Composable
fun SettingsScreen(
    config: Config,
    apps: List<AppEntry>,
    /** The page to open on, or null for the menu. */
    start: Page?,
    onAddWidget: (AppWidgetProviderInfo, Boolean) -> Unit,
    onResize: (Sized) -> Unit,
    onArrange: () -> Unit,
    onTryHelper: () -> Unit,
    onBack: () -> Unit,
) {
    var page by remember(start) { mutableStateOf(start ?: Page.Menu) }
    val back = {
        when (val parent = page.parent) {
            Page.EditMode -> onArrange()
            null -> onBack()
            else -> page = parent
        }
    }
    BackHandler { back() }
    when (val current = page) {
        Page.Menu -> Menu(config, { page = it }, onArrange, back)
        Page.EditMode -> LaunchedEffect(Unit) { onArrange() }
        Page.AddMenu -> AddMenuScreen(config, { page = it }, back)
        Page.AddApp -> AddAppScreen(config, apps, back)
        is Page.AddWidget -> AddWidgetScreen(current.forButton, { back(); onAddWidget(it, current.forButton) }, back)
        is Page.Edit -> {
            val isNew = config.items.none { it.id == current.item.id }
            EditItemScreen(config, current.item, isNew, apps, onResize, { page = Page.PickButton(it.widgetId, it) }, back)
        }
        is Page.PickButton -> {
            val context = LocalContext.current
            PickButtonScreen(
                current.widgetId, current.existing,
                onDone = back,
                onBack = {
                    // A widget added only for this, and then not used.
                    if (current.existing == null) context.app.widgets.delete(current.widgetId)
                    back()
                },
            )
        }
        Page.Sos -> SosSettings(config, back)
        Page.AllApps -> AllAppsSettings(config, apps, back)
        Page.Display -> DisplaySettings(config, back)
        Page.Helper -> HelperSettings(config, onTryHelper, back)
    }
}

@Composable
private fun Menu(config: Config, open: (Page) -> Unit, onEditPage: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    ScrollScreen("Carer settings", onBack) {
        SetupChecklist(config)
        Heading("Layout")
        BigButton("Edit the home screen", onEditPage)
        Note("Add, move, change and remove people, apps, web pages and widgets, on the home screen itself.")
        SettingRow(
            "SOS button",
            config.sosPerson?.let { "${it.name}, ${config.sosMethod.label}" } ?: "Not set up, so the button is hidden",
            onClick = { open(Page.Sos) },
        )
        SettingRow(
            "All apps list", if (config.showAllApps) "Choose which apps appear" else "Turned off",
            onClick = { open(Page.AllApps) },
        )
        SettingRow("Display and battery", "Icon size, text size, colours, low battery warning", onClick = { open(Page.Display) })
        SettingRow(
            "Voice helper", if (config.helperOn) "On: a Help button by the clock starts Gemini" else "Turned off",
            onClick = { open(Page.Helper) },
        )
        CallSettings(config)
        Heading("This ${context.deviceName}")
        SettingRow(
            "Android settings", "Wi-Fi, sound, updates and more",
            onClick = { context.openSettings(Intent(Settings.ACTION_SETTINGS)) },
        )
        SettingRow(
            "Change home app", "Go back to the usual home screen",
            onClick = { context.openSettings(Intent(Settings.ACTION_HOME_SETTINGS)) },
        )
    }
}

/** The switch for loud calls, and the one thing Android asks the carer to allow for it. */
@Composable
private fun CallSettings(config: Config) {
    val context = LocalContext.current
    var checks by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { checks++ }
    val canUnsilence = remember(checks) { context.app.callVolume.canUnsilence }
    Heading("Calls")
    SwitchRow(
        "Full volume for calls", config.loudCalls,
        "When a phone or WhatsApp call comes in, ringing and the call go right up, whatever the volume was",
    ) { on -> context.app.store.update { it.copy(loudCalls = on) } }
    if (!config.loudCalls) return
    if (!canUnsilence) {
        SettingRow(
            "Ring even if left on silent",
            "Android needs you to allow this: choose OldLauncher under Do Not Disturb access",
            trailing = {
                TextButton({ context.openSettings(context.app.callVolume.askIntent()) }) { Text("Fix", fontSize = 17.sp) }
            },
        )
    }
    Note("While Do Not Disturb is on, the ringer is left as it is.")
}

fun Context.openSettings(intent: Intent) {
    try {
        startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(this, "This $deviceName doesn't have that screen", Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun AllAppsSettings(config: Config, apps: List<AppEntry>, onBack: () -> Unit) {
    val store = LocalContext.current.app.store
    ScrollScreen("All apps list", onBack) {
        SwitchRow(
            "Show an All apps button", config.showAllApps, "It starts at the end of the home page. Edit the home page to move it",
        ) { on -> store.update { if (on) it.with(AllApps) else it.without(AllApps.id) } }
        if (config.showAllApps) {
            Heading("Apps in the list")
            apps.distinctBy { it.packageName }.forEach { app ->
                SwitchRow(
                    app.label, app.packageName !in config.hiddenPackages,
                    leading = { AppIcon(app.icon, Modifier.size(40.dp)) },
                ) { on ->
                    store.update {
                        it.copy(
                            hiddenPackages =
                                if (on) it.hiddenPackages - app.packageName else it.hiddenPackages + app.packageName,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DisplaySettings(config: Config, onBack: () -> Unit) {
    val context = LocalContext.current
    val store = context.app.store
    ScrollScreen("Display and battery", onBack) {
        Choice(
            "Icon size",
            listOf(0.6f to "Smallest", 0.7f to "Smaller", 0.8f to "Normal", 1f to "Bigger", 1.25f to "Biggest"),
            config.iconScale,
        ) { size -> store.update { it.copy(iconScale = size) } }
        Note("Photos and widgets on the home page change size too.")
        Choice(
            "Text size", listOf(1f to "Large", 1.2f to "Larger", 1.4f to "Largest"), config.textScale,
        ) { size -> store.update { it.copy(textScale = size) } }
        Choice(
            "Colours", listOf(false to "Dark on light", true to "Light on dark"), config.dark,
        ) { dark -> store.update { it.copy(dark = dark) } }
        BigNavBarSettings(config)
        Choice(
            "Ask to charge the ${context.deviceName} at",
            listOf(15, 20, 30, 40).map { it to "$it%" }, config.batteryThreshold,
        ) { level -> store.update { it.copy(batteryThreshold = level) } }
        Note("The warning turns red at $CRITICAL_BATTERY%. It goes away when the charger is plugged in.")
    }
}

/** The switch for the big Back and Home buttons, and what else they need. */
@Composable
private fun BigNavBarSettings(config: Config) {
    val context = LocalContext.current
    var checks by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { checks++ }
    val screenHelper = remember(checks) { ScreenHelper.isTurnedOn(context) }
    val threeButtons = remember(checks) { BigNavBar.isThreeButton(context) }
    Heading("Back and Home buttons")
    SwitchRow(
        "Big Back and Home buttons", config.bigNavBar,
        "Covers Android's small buttons along the bottom with two big ones, Back and Home, which are always there",
    ) { on -> context.app.store.update { it.copy(bigNavBar = on) } }
    if (!config.bigNavBar) return
    if (!screenHelper) {
        SettingRow(
            "Needs the screen helper",
            "Turn on ${context.getString(R.string.screen_helper)} in Android's accessibility settings",
            trailing = { TextButton({ context.openSettings(WhatsAppHelper.settingsIntent()) }) { Text("Fix", fontSize = 17.sp) } },
        )
        RestrictedNote()
    }
    if (!threeButtons) {
        SettingRow(
            "Needs 3-button navigation",
            "The ${context.deviceName} uses swipes instead of buttons. In Android's settings, search for " +
                "\"navigation mode\" and choose 3-button navigation",
            trailing = { TextButton({ context.openSettings(Intent(Settings.ACTION_SETTINGS)) }) { Text("Open", fontSize = 17.sp) } },
        )
    }
    Note("They stay on every screen. When an app such as a video fills the whole screen, they cover the bottom of it.")
}

// Shared pieces of the settings screens.

@Composable
fun Heading(text: String) = Text(
    text,
    Modifier.padding(top = 12.dp).semantics { heading() },
    fontSize = 19.sp, fontWeight = FontWeight.Bold,
)

@Composable
fun Note(text: String) =
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp, lineHeight = 22.sp)

@Composable
fun SettingRow(
    title: String,
    detail: String? = null,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val content = @Composable {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            leading?.invoke()
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold)
                if (detail != null) Note(detail)
            }
            if (trailing != null) {
                Row(verticalAlignment = Alignment.CenterVertically) { trailing() }
            } else if (onClick != null) {
                // Shows it leads somewhere, like a button.
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                    modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant)
    val color = MaterialTheme.colorScheme.surface
    if (onClick != null) {
        // A clear edge and a shadow, so it stands out from the white around it as something to press.
        Surface(
            onClick, modifier, shape = MaterialTheme.shapes.large, color = color,
            border = BorderStroke(2.dp, MaterialTheme.colorScheme.outline), shadowElevation = 3.dp,
        ) { content() }
    } else {
        Surface(modifier, shape = MaterialTheme.shapes.large, color = color, border = border) { content() }
    }
}

@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    detail: String? = null,
    leading: (@Composable () -> Unit)? = null,
    onChange: (Boolean) -> Unit,
) = SettingRow(
    title, detail,
    Modifier.toggleable(checked, role = Role.Switch, onValueChange = onChange),
    leading = leading,
) { Switch(checked, onCheckedChange = null) }

@Composable
fun RadioRow(title: String, selected: Boolean, detail: String? = null, onSelect: () -> Unit) = SettingRow(
    title, detail,
    Modifier.selectable(selected, role = Role.RadioButton, onClick = onSelect),
) { RadioButton(selected, onClick = null) }

@Composable
fun <T> Choice(title: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Heading(title)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            FilterChip(
                selected = value == selected,
                onClick = { onSelect(value) },
                label = { Text(label, Modifier.padding(vertical = 12.dp), fontSize = 16.sp) },
            )
        }
    }
}
