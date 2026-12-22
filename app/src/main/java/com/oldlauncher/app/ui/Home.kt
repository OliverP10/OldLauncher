package com.oldlauncher.app.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.SystemClock
import android.text.format.DateFormat
import android.view.View
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.oldlauncher.app.AppEntry
import com.oldlauncher.app.AppLink
import com.oldlauncher.app.BatteryAlert
import com.oldlauncher.app.BatteryInfo
import com.oldlauncher.app.Config
import com.oldlauncher.app.Controls
import com.oldlauncher.app.ControlsPlace
import com.oldlauncher.app.HomeItem
import com.oldlauncher.app.MediaButtons
import com.oldlauncher.app.Method
import com.oldlauncher.app.Person
import com.oldlauncher.app.R
import com.oldlauncher.app.Sized
import com.oldlauncher.app.SosSound
import com.oldlauncher.app.TILE_DP
import com.oldlauncher.app.WebLink
import com.oldlauncher.app.Widget
import com.oldlauncher.app.WidgetButton
import com.oldlauncher.app.WidgetButtons
import com.oldlauncher.app.app
import com.oldlauncher.app.batteryAlert
import com.oldlauncher.app.deviceName
import com.oldlauncher.app.findSaved
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SOS_HOLD_MS = 1500L
val TileGap = 12.dp

/** Lets the last row scroll clear of the bottom of the screen. */
private val BottomSpace = 48.dp

/**
 * One page that scrolls, holding everything the carer has chosen. The clock and SOS button stay put above it.
 * [homePresses] goes up each time the Home button is pressed, which returns the page to the top.
 * [resizing] is the id of the widget whose size is being changed, if any. While [arranging], tiles move instead of
 * opening, and [onMove] puts the first item where the second one is.
 */
@Composable
fun HomeScreen(
    config: Config,
    apps: List<AppEntry>,
    battery: BatteryInfo?,
    needsSetup: Boolean,
    resizing: String?,
    arranging: Boolean,
    homePresses: Int,
    onPerson: (Person) -> Unit,
    onApp: (AppEntry) -> Unit,
    onLink: (WebLink) -> Unit,
    onAllApps: () -> Unit,
    onSettings: () -> Unit,
    onControls: () -> Unit,
    onResize: (Sized) -> Unit,
    onResized: (Sized) -> Unit,
    onMove: (HomeItem, HomeItem) -> Unit,
    onResizeDone: () -> Unit,
    onSave: () -> Unit,
    /** While editing: opens an item's settings, or the list of things to add. */
    onEditItem: (HomeItem) -> Unit,
    onAdd: () -> Unit,
    /** While editing, the item to show outlined to begin with, such as the one just added or changed. */
    focus: String?,
    onSos: () -> Unit,
    onHelper: () -> Unit,
) {
    val context = LocalContext.current
    val device = context.deviceName
    val homeRole = rememberHomeRole()
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(homePresses) { scroll.scrollTo(0) }
    // The last thing moved, which is outlined so it can be followed around the page.
    var moved by remember(arranging, focus) { mutableStateOf(focus) }
    var removing by remember { mutableStateOf<HomeItem?>(null) }
    removing?.let { item ->
        RemoveDialog(item, item.title(context, apps), onRemoved = { removing = null }, onKeep = { removing = null })
    }
    // Apps that have been uninstalled are left out, so there is never a button that does nothing. While editing they
    // show, so they can be removed.
    val shown = config.items.filter { arranging || it !is AppLink || apps.findSaved(it.id) != null }
        .filterNot { it is Controls && it.place == ControlsPlace.TOP }
    val topControls = config.items.any { it is Controls && it.place == ControlsPlace.TOP }

    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        // Normal tiles go at least two across, even on a narrow phone. Bigger ones may need the full width.
        val fewest = if (config.iconScale > 1f) 1 else 2
        val pageWidth = maxWidth
        val columns = ((maxWidth + TileGap) / (TILE_DP * config.iconScale).dp).toInt().coerceAtLeast(fewest)
        val sized = config.items.find { it.id == resizing } as? Sized
        Column {
            Header(battery, showSos = config.sosPerson != null, showHelper = config.helperOn, onSettings, onSos, onHelper)
            // At the top, as some tablets draw their Back and Home buttons over the bottom of the page.
            if (sized != null) ResizeBar(sized, sized.title(context, apps), columns, onResized, onResizeDone)
            if (arranging) {
                PageBar(
                    "Tap the cog on anything, or anywhere on it, for its settings. Use the arrows to move it, or the " +
                        "red cross to remove it.",
                    onSave, "Save and finish",
                ) {
                    Button(onAdd, Modifier.heightIn(min = 56.dp)) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Add something", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                }
                config.items.find { it is Controls && it.place == ControlsPlace.TOP }?.let { top ->
                    OutlinedButton(
                        { onEditItem(top) }, Modifier.fillMaxWidth().padding(top = TileGap).heightIn(min = 64.dp),
                    ) { Text("Volume and brightness, fixed at the top. Tap to change.", fontSize = 18.sp) }
                }
            }
            if (topControls && sized == null && !arranging) {
                // Side by side on a tablet, one above the other on a phone.
                ControlsTile(
                    config.lowestVolume, config.lowestBrightness,
                    Modifier.fillMaxWidth().padding(top = TileGap).height(if (pageWidth >= 640.dp) 120.dp else 210.dp),
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(scroll).padding(vertical = TileGap),
                    verticalArrangement = Arrangement.spacedBy(TileGap),
                ) {
                    if (battery != null) BatteryWarning(battery, config.batteryThreshold)
                    if (needsSetup) {
                        BigButton("Set up this $device", onSettings, icon = Icons.Default.Settings)
                    } else if (!homeRole.held) {
                        // Until this is done, the Home button leaves for another launcher, as if this one had closed.
                        BigButton("Make this the home screen", homeRole.ask, icon = Icons.Default.Home)
                    }

                    if (arranging && shown.isEmpty()) {
                        Text(
                            "Nothing here yet. Tap Add something to put people, apps and more on the page.",
                            fontSize = 20.sp, lineHeight = 26.sp,
                        )
                    }
                    TileGrid(
                        shown, columns, config.iconScale,
                        pins = config.pins,
                        outlined = resizing ?: moved,
                        arranging = if (!arranging) null else Arranging(
                            nameOf = { it.title(context, apps) },
                            onMove = { item, to -> moved = item.id; onMove(item, to) },
                            onResize = onResize,
                            onOpen = onEditItem,
                            onRemove = { removing = it },
                        ),
                        last = if (!config.showAllApps || arranging) null else ({
                            Tile(onAllApps, "All apps", config.iconScale) {
                                Icon(
                                    painterResource(R.drawable.ic_apps), contentDescription = null,
                                    modifier = Modifier.fillMaxHeight(0.8f).aspectRatio(1f),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }),
                    ) { item ->
                        when (item) {
                            is Person -> Tile({ onPerson(item) }, item.name, config.iconScale) {
                                Box(Modifier.fillMaxHeight().aspectRatio(1f)) {
                                    Picture(item.photo, item.name, Modifier.fillMaxSize())
                                    MethodBadge(item.method, Modifier.align(Alignment.BottomEnd).fillMaxSize(0.36f))
                                }
                            }
                            is AppLink -> {
                                val app = apps.findSaved(item.id)
                                if (app != null) {
                                    Tile({ onApp(app) }, app.label, config.iconScale) {
                                        AppIcon(app.icon, Modifier.fillMaxHeight(0.86f).aspectRatio(1f))
                                    }
                                } else {
                                    // Only seen while editing, to be removed.
                                    Tile({}, "Removed app", config.iconScale) {
                                        Icon(
                                            painterResource(R.drawable.ic_apps), contentDescription = null,
                                            modifier = Modifier.fillMaxHeight(0.6f).aspectRatio(1f),
                                            tint = MaterialTheme.colorScheme.outline,
                                        )
                                    }
                                }
                            }
                            is WebLink -> Tile({ onLink(item) }, item.name, config.iconScale) {
                                Picture(item.photo, null, Modifier.fillMaxHeight().aspectRatio(1f), item.icon)
                            }
                            is Widget -> WidgetTile(item)
                            is WidgetButton -> WidgetButtonTile(item, config.iconScale)
                            is MediaButtons -> MediaTile()
                            is Controls -> if (item.place == ControlsPlace.TILE) {
                                Tile(onControls, "Volume and brightness", config.iconScale) { ControlsPicture() }
                            } else {
                                ControlsTile(config.lowestVolume, config.lowestBrightness)
                            }
                        }
                    }
                    Spacer(Modifier.height(BottomSpace))
                }
                // Not for the blank space at the end, as then there is nothing more to see.
                val bottomSpace = with(LocalDensity.current) { (BottomSpace + TileGap * 2).roundToPx() }
                if (sized == null && scroll.maxValue - scroll.value > bottomSpace) {
                    MoreButton(Modifier.align(Alignment.BottomCenter)) {
                        scope.launch { scroll.animateScrollTo(scroll.value + scroll.viewportSize * 3 / 4) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Tile(onClick: () -> Unit, label: String, iconScale: Float, picture: @Composable () -> Unit) {
    val textScale = iconScale.coerceAtMost(1f) // Names have to fit across small tiles.
    Surface(
        onClick = onClick,
        shape = TileShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { picture() }
            Text(
                label,
                Modifier.padding(top = 6.dp),
                fontSize = 20.sp * textScale, lineHeight = 23.sp * textScale,
                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Buttons that change a widget's size, or the volume and brightness buttons', while it stays in view. */
@Composable
private fun ResizeBar(item: Sized, name: String, pageColumns: Int, onResized: (Sized) -> Unit, onDone: () -> Unit) {
    // What is on screen, so that "Narrower" does something straight away for one that was too wide to fit.
    val columns = item.columns.coerceAtMost(pageColumns)
    val rows = item.rows
    PageBar("Size of $name", onDone, "Done") {
        BarButton("Narrower", columns > item.minColumns) { onResized(item.resized(columns - 1, rows)) }
        BarButton("Wider", columns < pageColumns) { onResized(item.resized(columns + 1, rows)) }
        BarButton("Shorter", rows > 1) { onResized(item.resized(columns, rows - 1)) }
        BarButton("Taller", rows < item.maxRows) { onResized(item.resized(columns, rows + 1)) }
    }
}

/** Sits above the page while it is being changed. */
@Composable
private fun PageBar(hint: String?, onDone: () -> Unit, doneText: String, buttons: @Composable () -> Unit) = Surface(
    Modifier.fillMaxWidth().padding(top = 8.dp),
    shape = TileShape,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
) {
    Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (hint != null) Text(hint, fontSize = 17.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            buttons()
            Button(onDone, Modifier.heightIn(min = 56.dp)) { Text(doneText, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun BarButton(text: String, enabled: Boolean, onClick: () -> Unit) =
    OutlinedButton(onClick, Modifier.heightIn(min = 56.dp), enabled) { Text(text, fontSize = 18.sp) }

@Composable
private fun WidgetTile(item: Widget) {
    val context = LocalContext.current
    val widgets = context.app.widgets
    val view = remember(item.widgetId) { widgets.createView(context, item.widgetId) }
    if (view == null) {
        Surface(shape = TileShape, color = MaterialTheme.colorScheme.surfaceVariant) {
            Box(Modifier.padding(16.dp), contentAlignment = Alignment.Center) {
                Text("This widget's app has been removed", fontSize = 18.sp, textAlign = TextAlign.Center)
            }
        }
        return
    }
    // On the same plain background as the tiles. Widgets with white text, meant for a wallpaper, can be hard to read.
    BoxWithConstraints(Modifier.clip(TileShape).background(MaterialTheme.colorScheme.surface)) {
        val (width, height) = maxWidth.value.toInt() to maxHeight.value.toInt()
        LaunchedEffect(view, width, height) { widgets.setSize(view, width, height) }
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
    }
}

/**
 * A tile that presses a button inside a widget. The widget sits behind the tile, out of sight, at the size the button
 * was chosen at, so that its app keeps it up to date and the button is there to press.
 */
@Composable
private fun WidgetButtonTile(item: WidgetButton, iconScale: Float) {
    val context = LocalContext.current
    val widgets = context.app.widgets
    val view = remember(item.widgetId) {
        widgets.createView(context, item.widgetId)?.apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
    }
    Box(Modifier.clipToBounds(), contentAlignment = Alignment.Center, propagateMinConstraints = false) {
        if (view != null) {
            LaunchedEffect(view, item.widthDp, item.heightDp) { widgets.setSize(view, item.widthDp, item.heightDp) }
            AndroidView(
                factory = { view },
                modifier = Modifier.requiredSize(item.widthDp.dp, item.heightDp.dp).alpha(0f).clearAndSetSemantics { },
            )
        }
        Box(Modifier.matchParentSize(), propagateMinConstraints = true) {
            Tile(
                onClick = {
                    val button = view?.let { WidgetButtons.find(it, item.button) }
                    if (button != null) {
                        button.performClick()
                    } else {
                        // A widget with no buttons yet is still loading, such as just after its app was updated.
                        // One with buttons but not this one has changed, and the button needs choosing again.
                        val loading = view == null || WidgetButtons.buttons(view).isEmpty()
                        if (!loading) {
                            Toast.makeText(
                                context, "${item.name} has stopped working. Ask your carer to set it up again.",
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                        // The app is the next best thing, rather than a tile that does nothing.
                        widgets.openApp(item.widgetId)
                    }
                },
                label = item.name, iconScale = iconScale,
            ) {
                ButtonPicture(item.picture, item.name, Modifier.fillMaxHeight().aspectRatio(1f))
            }
        }
    }
}

@Composable
fun AppIcon(icon: Bitmap, modifier: Modifier) =
    Image(remember(icon) { icon.asImageBitmap() }, contentDescription = null, modifier = modifier)

@Composable
private fun Header(
    battery: BatteryInfo?,
    showSos: Boolean,
    showHelper: Boolean,
    onSettings: () -> Unit,
    onSos: () -> Unit,
    onHelper: () -> Unit,
) {
    val context = LocalContext.current
    val now = rememberMinute()
    val datePattern = remember { DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM") }
    val time = DateFormat.getTimeFormat(context).format(now)
    val date = DateFormat.format(datePattern, now).toString()
    val charge = battery?.let { if (it.charging) "Charging, ${it.percent}%" else "Battery ${it.percent}%" }

    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        val wide = maxWidth >= 600.dp
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                time,
                if (wide) Modifier else Modifier.weight(1f),
                fontSize = if (wide) 60.sp else 40.sp, fontWeight = FontWeight.Bold, maxLines = 1,
            )
            if (wide) DateAndCharge(date, charge, Modifier.weight(1f).padding(start = 12.dp))
            if (showHelper) HelperButton(onHelper, if (wide) 132.dp else 104.dp)
            if (showSos) SosButton(onSos)
            IconButton(onSettings, Modifier.size(52.dp)) {
                Icon(
                    Icons.Default.Settings, contentDescription = "Carer settings",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // On a phone there is only room for these underneath.
        if (!wide) DateAndCharge(date, charge, Modifier.padding(top = 76.dp))
    }
}

@Composable
private fun DateAndCharge(date: String, charge: String?, modifier: Modifier) = Column(modifier) {
    Text(date, fontSize = 23.sp, lineHeight = 28.sp)
    if (charge != null) Text(charge, fontSize = 17.sp, lineHeight = 22.sp)
}

/** The current time, updated on the minute and when the clock or time zone changes. */
@Composable
private fun rememberMinute(): Date {
    val context = LocalContext.current
    var now by remember { mutableStateOf(Date()) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                now = Date()
            }
        }
        val filter = IntentFilter(Intent.ACTION_TIME_TICK).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        context.registerReceiver(receiver, filter)
        now = Date()
        onDispose { context.unregisterReceiver(receiver) }
    }
    return now
}

@Composable
private fun BatteryWarning(battery: BatteryInfo, threshold: Int) {
    val alert = batteryAlert(battery, threshold)
    if (alert == BatteryAlert.NONE) return
    val critical = alert == BatteryAlert.CRITICAL
    Surface(
        Modifier.fillMaxWidth(),
        shape = TileShape,
        color = if (critical) SosRed else WarningYellow,
        contentColor = if (critical) Color.White else Ink,
    ) {
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(Icons.Default.Warning, contentDescription = null, modifier = Modifier.size(44.dp))
            Column {
                Text(
                    "Please charge your ${LocalContext.current.deviceName}",
                    fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold,
                )
                if (critical) Text("It will turn off soon", fontSize = 19.sp, lineHeight = 23.sp)
            }
        }
    }
}

/** Has to be held down, so a stray touch doesn't start an SOS. */
@Composable
private fun SosButton(onSos: () -> Unit) {
    val context = LocalContext.current
    var progress by remember { mutableFloatStateOf(0f) }
    val trigger by rememberUpdatedState(onSos)
    Box(
        Modifier
            .size(width = 108.dp, height = 68.dp)
            .clip(TileShape)
            .background(SosRed)
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    SosSound.pressed()
                    coroutineScope {
                        // Timed by the clock, not an animation: with Android's animations turned off,
                        // an animation would finish at once and a single tap would start the SOS.
                        val hold = launch {
                            val start = SystemClock.uptimeMillis()
                            while (progress < 1f) {
                                delay(16)
                                progress = (SystemClock.uptimeMillis() - start).toFloat() / SOS_HOLD_MS
                            }
                            trigger()
                        }
                        tryAwaitRelease()
                        if (!hold.isCompleted) {
                            Toast.makeText(context, "Keep holding SOS to get help", Toast.LENGTH_LONG).show()
                        }
                        hold.cancel()
                        progress = 0f
                    }
                })
            }
            // Screen readers can't hold a button, so theirs is a double tap. The countdown still allows a way out.
            .clearAndSetSemantics {
                contentDescription = "SOS. Get help."
                role = Role.Button
                onClick { trigger(); true }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.matchParentSize()) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).background(DarkRed))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("SOS", color = Color.White, fontSize = 24.sp, lineHeight = 26.sp, fontWeight = FontWeight.Black)
            Text("Hold", color = Color.White, fontSize = 15.sp, lineHeight = 17.sp)
        }
    }
}

/** Checks before calling, so touching a photo by mistake doesn't ring anyone. */
@Composable
fun CallScreen(person: Person, onCall: () -> Unit, onCancel: () -> Unit) {
    val message = person.method == Method.WHATSAPP_MESSAGE
    Column(
        Modifier.fillMaxSize().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
    ) {
        Picture(
            person.photo, person.name,
            Modifier.weight(1f, fill = false).widthIn(max = 420.dp).aspectRatio(1f),
        )
        Text(
            when (person.method) {
                Method.WHATSAPP_VIDEO -> "Video call ${person.name}?"
                Method.WHATSAPP_MESSAGE -> "Send ${person.name} a message?"
                Method.PHONE, Method.WHATSAPP_CALL -> "Call ${person.name}?"
            },
            fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
        )
        val width = Modifier.widthIn(max = 560.dp)
        BigButton(
            if (message) "Open WhatsApp" else "Call", onCall, width,
            container = CallGreen, content = Color.White, minHeight = 92.dp,
        )
        BigButton(
            "Go back", onCancel, width,
            container = MaterialTheme.colorScheme.surfaceVariant, content = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun AllAppsScreen(apps: List<AppEntry>, iconScale: Float, onApp: (AppEntry) -> Unit, onBack: () -> Unit) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        TopBar("All apps", onBack)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.fillMaxSize().scrollBar {
                    val info = list.layoutInfo
                    val shown = info.visibleItemsInfo.size
                    Triple(list.firstVisibleItemIndex, info.totalItemsCount - shown, shown)
                }
                    .padding(horizontal = 14.dp),
                state = list,
                contentPadding = PaddingValues(bottom = MoreButtonSpace),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                items(apps, key = { it.component }) { app ->
                    Surface(
                        onClick = { onApp(app) },
                        modifier = Modifier.widthIn(max = ReadingWidth),
                        shape = TileShape,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            AppIcon(app.icon, Modifier.size(60.dp * iconScale))
                            Text(app.label, fontSize = 23.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            if (list.canScrollForward) {
                MoreButton(Modifier.align(Alignment.BottomCenter)) {
                    scope.launch { list.animateScrollBy(list.layoutInfo.viewportSize.height * 0.75f) }
                }
            }
        }
    }
}

/** For the tile that opens the volume and brightness buttons. */
@Composable
private fun ControlsPicture() = Row(
    Modifier.fillMaxHeight(0.8f),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
) {
    val tint = MaterialTheme.colorScheme.primary
    Icon(painterResource(R.drawable.ic_volume), null, Modifier.fillMaxHeight(0.75f).aspectRatio(1f), tint = tint)
    Icon(painterResource(R.drawable.ic_brightness), null, Modifier.fillMaxHeight(0.75f).aspectRatio(1f), tint = tint)
}

/** The volume and brightness buttons on a screen of their own, opened from their tile. */
@Composable
fun ControlsScreen(lowestVolume: Int, lowestBrightness: Int, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TopBar("Volume and brightness", onBack)
        ControlsTile(
            lowestVolume, lowestBrightness,
            Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 520.dp).padding(16.dp),
            stacked = true,
        )
        BigButton(
            "Done", onBack, Modifier.padding(16.dp),
            container = MaterialTheme.colorScheme.surfaceVariant, content = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Lines get hard to follow when they run the full width of a tablet. */
val ReadingWidth: Dp = 760.dp

/** A round badge on a person's photo that shows what tapping them does: a phone for a call, and so on. */
@Composable
private fun MethodBadge(method: Method, modifier: Modifier) {
    val icon = when (method) {
        Method.PHONE, Method.WHATSAPP_CALL -> rememberVectorPainter(Icons.Default.Call)
        Method.WHATSAPP_VIDEO -> painterResource(R.drawable.ic_videocam)
        Method.WHATSAPP_MESSAGE -> painterResource(R.drawable.ic_chat)
    }
    Surface(
        modifier, shape = CircleShape, color = CallGreen, contentColor = Color.White,
        border = BorderStroke(3.dp, MaterialTheme.colorScheme.surface),
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null, Modifier.fillMaxSize(0.55f)) }
    }
}
