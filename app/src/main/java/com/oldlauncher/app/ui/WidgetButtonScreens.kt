package com.oldlauncher.app.ui

import android.view.View
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.oldlauncher.app.ButtonPicker
import com.oldlauncher.app.Span
import com.oldlauncher.app.TILE_DP
import com.oldlauncher.app.TILE_GAP_DP
import com.oldlauncher.app.WidgetButton
import com.oldlauncher.app.WidgetButtons
import com.oldlauncher.app.app
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private const val MOST_COLUMNS = 5
private const val MOST_ROWS = 4

/**
 * Shows the widget [widgetId] so the carer can choose which of its buttons a tile presses, and name the tile.
 * [existing] is the tile being changed, or null for a new one.
 */
@Composable
fun PickButtonScreen(widgetId: Int, existing: WidgetButton?, onDone: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val widgets = app.widgets
    val scope = rememberCoroutineScope()
    val widgetName = remember(widgetId) { widgets.label(widgetId) ?: "widget" }
    val view = remember(widgetId) { widgets.createView(context, widgetId) }
    var span by remember {
        mutableStateOf(
            existing?.let { Span(tilesFor(it.widthDp), tilesFor(it.heightDp)) } ?: widgets.startingSpan(widgetId),
        )
    }
    val (widthDp, heightDp) = widgets.sizeOf(span)
    var chosen by remember { mutableStateOf<View?>(null) }
    var chosenLabel by remember { mutableStateOf<String?>(null) }
    var buttonCount by remember { mutableIntStateOf(-1) }
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    // Until the carer types their own, the name follows the button chosen.
    var nameTyped by remember { mutableStateOf(existing != null) }
    var picker by remember { mutableStateOf<ButtonPicker?>(null) }

    fun choose(button: View?) {
        chosen = button
        picker?.chosen = button
        chosenLabel = button?.let(WidgetButtons::labelOf)
        if (button != null && !nameTyped) name = chosenLabel ?: widgetName
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(if (existing == null) "Choose a button" else "Change ${existing.name}", onBack)
        if (view == null) {
            Column(Modifier.padding(16.dp)) { Note("This widget's app has been removed.") }
            return@Column
        }
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            val wide = maxWidth >= 760.dp
            val pageHeight = maxHeight
            val shown: @Composable (Modifier) -> Unit = { modifier ->
                AndroidView(
                    factory = {
                        ButtonPicker(
                            it, view,
                            onPick = ::choose,
                            onChange = {
                                buttonCount = WidgetButtons.buttons(view).size
                                // A button chosen before, found again once the widget has drawn itself.
                                if (chosen == null && existing != null) {
                                    WidgetButtons.find(view, existing.button)?.let(::choose)
                                }
                                // The widget's app sent a new layout without it.
                                if (chosen?.isAttachedToWindow == false) choose(null)
                            },
                        ).also { p -> picker = p }
                    },
                    update = {
                        val density = it.resources.displayMetrics.density
                        it.setWidgetSize((widthDp * density).roundToInt(), (heightDp * density).roundToInt())
                    },
                    modifier = modifier.clip(TileShape).background(MaterialTheme.colorScheme.surface),
                )
            }
            LaunchedEffect(view, widthDp, heightDp) {
                widgets.setSize(view, widthDp, heightDp)
            }
            val details: @Composable (Modifier) -> Unit = { modifier ->
                Column(
                    modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Note(
                        "Touch the button in the $widgetName widget that the tile should press. Buttons are " +
                            "outlined in green. Touching them here only chooses them.",
                    )
                    if (buttonCount == 0) {
                        Text(
                            "No buttons found yet. Some widgets take a moment, or only show buttons at a " +
                                "bigger size.",
                            color = MaterialTheme.colorScheme.error, fontSize = 17.sp, lineHeight = 23.sp,
                        )
                    }
                    Text("Widget size", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Note("If the button you want isn't there, try the widget at another size.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SizeButton("Narrower", span.columns > 1) { span = span.copy(columns = span.columns - 1) }
                        SizeButton("Wider", span.columns < MOST_COLUMNS) { span = span.copy(columns = span.columns + 1) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SizeButton("Shorter", span.rows > 1) { span = span.copy(rows = span.rows - 1) }
                        SizeButton("Taller", span.rows < MOST_ROWS) { span = span.copy(rows = span.rows + 1) }
                    }
                    if (chosen != null) {
                        Text("Chosen: ${chosenLabel ?: "a button with no name"}", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        val findable = remember(chosen) { chosen?.let { WidgetButtons.refOf(it).canBeFound } == true }
                        if (!findable) {
                            Text(
                                "The widget's app hasn't given this button a name, so the tile couldn't find it again. " +
                                    "Choose a different one.",
                                color = MaterialTheme.colorScheme.error, fontSize = 17.sp, lineHeight = 23.sp,
                            )
                        }
                        OutlinedTextField(
                            name, { name = it; nameTyped = true },
                            Modifier.fillMaxWidth(),
                            label = { Text("Name on the tile") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        )
                        OutlinedButton({ chosen?.performClick() }, Modifier.fillMaxWidth()) {
                            Text("Try it", fontSize = 17.sp)
                        }
                        BigButton(
                            if (existing == null) "Add to home page" else "Save",
                            {
                                val button = chosen ?: return@BigButton
                                val ref = WidgetButtons.refOf(button)
                                val bitmap = WidgetButtons.picture(view, button)
                                scope.launch {
                                    val picture = bitmap?.let { app.photos.save(it) }
                                    val item = WidgetButton(
                                        existing?.id ?: UUID.randomUUID().toString(), widgetId, name.trim(),
                                        ref, widthDp, heightDp, picture,
                                    )
                                    app.store.update { it.with(item) }
                                    app.photos.prune(app.store.config.value)
                                    if (bitmap == null) {
                                        Toast.makeText(context, "The button's picture couldn't be copied", Toast.LENGTH_LONG)
                                            .show()
                                    }
                                    onDone()
                                }
                            },
                            enabled = name.isNotBlank() && chosen?.let { WidgetButtons.refOf(it).canBeFound } == true,
                        )
                    }
                }
            }
            if (wide) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    shown(Modifier.weight(1f).fillMaxHeight().padding(bottom = 16.dp))
                    details(Modifier.width(400.dp).fillMaxHeight())
                }
            } else {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    shown(Modifier.fillMaxWidth().height(pageHeight * 0.45f))
                    details(Modifier.fillMaxWidth().weight(1f))
                }
            }
        }
    }
}

/** How many tiles a widget [dp] long takes up. */
private fun tilesFor(dp: Int) = ((dp + TILE_GAP_DP) / TILE_DP.toFloat()).roundToInt().coerceAtLeast(1)

@Composable
private fun SizeButton(text: String, enabled: Boolean, onClick: () -> Unit) =
    OutlinedButton(onClick, Modifier.width(140.dp), enabled) { Text(text, fontSize = 17.sp) }

/** What the button looked like when it was chosen, on a dark backing like the widgets on the page. */
@Composable
fun ButtonPicture(picture: String?, name: String, modifier: Modifier) {
    val photos = LocalContext.current.app.photos
    val bitmap by produceState<ImageBitmap?>(null, picture) {
        value = picture?.let { photos.load(it) }?.asImageBitmap()
    }
    val image = bitmap
    if (image == null) {
        Picture(null, name, modifier)
        return
    }
    Box(
        modifier.clip(TileShape).background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline, TileShape),
        contentAlignment = Alignment.Center,
    ) {
        Image(image, contentDescription = null, Modifier.fillMaxSize(0.86f), contentScale = ContentScale.Fit)
    }
}

/** The settings for a tile that presses a widget's button. */
@Composable
fun EditWidgetButton(item: WidgetButton, onChange: () -> Unit, onDone: () -> Unit) {
    val widgetName = LocalContext.current.app.widgets.label(item.widgetId)
    ScrollScreen(item.name, onDone) {
        ButtonPicture(item.picture, item.name, Modifier.size(120.dp))
        Note(
            if (widgetName == null) "The widget's app has been removed, so this tile does nothing."
            else "Presses a button in the $widgetName widget, which is kept out of sight behind the tile.",
        )
        if (widgetName != null) BigButton("Change the button or name", onChange)
        PinChoice(item)
        RemoveButton(item, item.name, onDone)
    }
}
