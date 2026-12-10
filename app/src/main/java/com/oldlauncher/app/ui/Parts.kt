package com.oldlauncher.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oldlauncher.app.R
import com.oldlauncher.app.app
import kotlinx.coroutines.launch

val TileShape = RoundedCornerShape(20.dp)

/** A full-width button that is hard to miss. */
@Composable
fun BigButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    container: Color = MaterialTheme.colorScheme.primary,
    content: Color = MaterialTheme.colorScheme.onPrimary,
    minHeight: Dp = 72.dp,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = minHeight),
        shape = TileShape,
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(12.dp))
        }
        Text(text, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

/** Title with a large, labelled way back. */
@Composable
fun TopBar(title: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(
            onClick = onBack,
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Row(
                Modifier.heightIn(min = 56.dp).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                Text("Back", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
        Text(
            title,
            Modifier.weight(1f).semantics { heading() },
            fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold,
        )
    }
}

/** A titled, scrolling screen. A bar down the side and a More button show when there is more below. */
@Composable
fun ScrollScreen(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        TopBar(title, onBack)
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier.fillMaxSize().scrollBar { Triple(scroll.value, scroll.maxValue, scroll.viewportSize) }
                    .verticalScroll(scroll),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    Modifier.widthIn(max = ReadingWidth).fillMaxWidth()
                        // Room at the end, so the More button never sits over the last thing.
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = MoreButtonSpace),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content,
                )
            }
            if (scroll.canScrollForward) {
                MoreButton(Modifier.align(Alignment.BottomCenter)) {
                    scope.launch { scroll.animateScrollTo(scroll.value + scroll.viewportSize * 3 / 4) }
                }
            }
        }
    }
}

/** Space to leave at the bottom of a scrolling list for the More button. */
val MoreButtonSpace = 80.dp

/** Shows there is more below, and gets there without needing to swipe. */
@Composable
fun MoreButton(modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.padding(bottom = 8.dp),
        shape = TileShape,
        color = MaterialTheme.colorScheme.onBackground,
        contentColor = MaterialTheme.colorScheme.background,
        shadowElevation = 4.dp,
    ) {
        Row(Modifier.padding(horizontal = 22.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("More below", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(32.dp))
        }
    }
}

/**
 * A bar down the right-hand edge showing how far down the page is, drawn only when there is more than fits.
 * [where] gives the position, the furthest it goes and how much shows at once, all in the same units. It is read
 * while drawing, so scrolling only redraws the bar.
 */
@Composable
fun Modifier.scrollBar(where: () -> Triple<Int, Int, Int>): Modifier {
    val track = MaterialTheme.colorScheme.surfaceVariant
    val thumb = MaterialTheme.colorScheme.outline
    return drawWithContent {
        drawContent()
        val (position, max, viewport) = where()
        if (max <= 0 || viewport <= 0) return@drawWithContent
        val width = 6.dp.toPx()
        val x = size.width - width - 2.dp.toPx()
        val total = (max + viewport).toFloat()
        val length = (size.height * viewport / total).coerceAtLeast(48.dp.toPx())
        val top = (size.height - length) * position / max
        val corner = CornerRadius(width / 2)
        drawRoundRect(track, Offset(x, 0f), Size(width, size.height), corner)
        drawRoundRect(thumb, Offset(x, top), Size(width, length), corner)
    }
}

/**
 * A saved photo. Without one, shows a web site's [icon], or the first letter of [name], or else a globe for web pages.
 */
@Composable
fun Picture(photo: String?, name: String?, modifier: Modifier = Modifier, icon: String? = null) {
    val photos = LocalContext.current.app.photos
    val bitmap by produceState<ImageBitmap?>(null, photo) {
        value = photo?.let { photos.load(it) }?.asImageBitmap()
    }
    val iconBitmap by produceState<ImageBitmap?>(null, icon) {
        value = icon?.let { photos.load(it) }?.asImageBitmap()
    }
    val image = bitmap
    if (image != null) {
        Image(image, contentDescription = null, modifier = modifier.clip(TileShape), contentScale = ContentScale.Crop)
        return
    }
    val siteIcon = iconBitmap
    if (siteIcon != null) {
        // Site icons are often small and see-through, so they sit whole on a plain background.
        Box(modifier.clip(TileShape).background(Color.White), contentAlignment = Alignment.Center) {
            Image(
                siteIcon, contentDescription = null, modifier = Modifier.fillMaxSize(0.78f),
                contentScale = ContentScale.Fit,
            )
        }
        return
    }
    Box(
        modifier.clip(TileShape).background(MaterialTheme.colorScheme.primaryContainer).clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        val color = MaterialTheme.colorScheme.onPrimaryContainer
        if (name != null) {
            Text(name.trim().take(1).uppercase(), color = color, fontSize = 40.sp, fontWeight = FontWeight.Bold)
        } else {
            Icon(painterResource(R.drawable.ic_globe), null, Modifier.fillMaxSize(0.6f), tint = color)
        }
    }
}
