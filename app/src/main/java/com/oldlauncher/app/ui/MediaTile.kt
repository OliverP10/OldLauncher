package com.oldlauncher.app.ui

import android.os.SystemClock
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.oldlauncher.app.Media
import com.oldlauncher.app.NowPlaying
import com.oldlauncher.app.Pressed
import com.oldlauncher.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Big Previous, Play or Pause, and Next buttons for whatever is playing, with its name when that has been allowed. */
@Composable
fun MediaTile(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val media = remember { Media(context) }
    var now by remember { mutableStateOf(NowPlaying(false)) }
    var presses by remember { mutableIntStateOf(0) }
    var pressed by remember { mutableStateOf<Pressed?>(null) }
    // Android doesn't say when music starts or stops unless notifications can be seen, so it is looked at while in view.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(presses) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val seen = withContext(Dispatchers.Default) { media.now() }
                now = pressed?.over(seen, SystemClock.elapsedRealtime()) ?: seen
                delay(LOOK_MS)
            }
        }
    }
    fun press(what: () -> Unit) {
        what()
        presses++
    }
    fun playOrPause() {
        val play = !now.playing
        pressed = Pressed(play, SystemClock.elapsedRealtime())
        press { media.playOrPause(!play) }
        now = now.copy(playing = play)
    }
    Surface(
        modifier,
        shape = TileShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.Center) {
            // The words would leave too little of a narrow one-row tile for the buttons.
            val beside = maxHeight < 200.dp
            val showWhat = now.title != null && (!beside || maxWidth >= 640.dp)
            val buttons = @Composable { fill: Modifier ->
                Row(fill, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    val button = Modifier.weight(1f).heightIn(max = 160.dp).fillMaxHeight()
                    MediaButton("Previous", R.drawable.ic_media_previous, button) { press(media::previous) }
                    if (now.playing) MediaButton("Pause", R.drawable.ic_media_pause, button, ::playOrPause)
                    else MediaButton("Play", R.drawable.ic_media_play, button, ::playOrPause)
                    MediaButton("Next", R.drawable.ic_media_next, button) { press(media::next) }
                }
            }
            if (!showWhat) buttons(Modifier.fillMaxSize())
            else if (beside) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                What(now, Modifier.weight(0.8f))
                buttons(Modifier.weight(1f).fillMaxHeight())
            } else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                What(now, Modifier.fillMaxWidth())
                buttons(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

@Composable
private fun What(now: NowPlaying, modifier: Modifier) = Row(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    now.picture?.let { Image(remember(it) { it.asImageBitmap() }, contentDescription = null, Modifier.size(72.dp).clip(TileShape)) }
    Column {
        Text(now.title.orEmpty(), fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        now.by?.let { Text(it, fontSize = 17.sp, lineHeight = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
private fun MediaButton(text: String, @DrawableRes icon: Int, modifier: Modifier, onClick: () -> Unit) =
    Button(onClick, modifier, shape = TileShape, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(40.dp))
            Fitted(text, TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center))
        }
    }

private const val LOOK_MS = 1000L
