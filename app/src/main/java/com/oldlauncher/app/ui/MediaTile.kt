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
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Big Previous, Play or Pause, and Next buttons for whatever is playing, with its name, whatever the size of the tile.
 * With nothing playing, they all carry on with what was playing last, so none of them ever does nothing.
 */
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
    val scope = rememberCoroutineScope()
    var starting by remember { mutableStateOf<Job?>(null) }
    /** Carries on with what was playing last, and then does [next]. */
    fun start(next: () -> Unit = {}) {
        if (starting?.isActive == true) return
        starting = scope.launch {
            if (withContext(Dispatchers.Default) { media.carryOn() }) next()
            presses++
        }
    }
    fun press(what: () -> Unit) {
        what()
        presses++
    }
    fun playOrPause() {
        if (!now.playing) return start()
        pressed = Pressed(false, SystemClock.elapsedRealtime())
        press { media.playOrPause(true) }
        now = now.copy(playing = false)
    }
    val busy = starting?.isActive == true && !now.playing
    Surface(
        modifier,
        shape = TileShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.Center) {
            // One row high, the words go beside the buttons if there is the width for both, and on one line above them if not.
            val low = maxHeight < 200.dp
            val beside = low && maxWidth >= 640.dp
            val narrow = maxWidth < 300.dp
            // Three buttons would be too small to press, so there is only the one she needs most.
            val tiny = maxWidth < 170.dp
            val buttons = @Composable { fill: Modifier ->
                Row(fill, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    val button = Modifier.weight(1f).heightIn(max = 160.dp).fillMaxHeight()
                    if (!tiny) MediaButton("Previous", R.drawable.ic_media_previous, button) { if (now.playing) press(media::previous) else start { media.fromTheStart() } }
                    if (now.playing) MediaButton("Pause", R.drawable.ic_media_pause, button, ::playOrPause)
                    else MediaButton("Play", R.drawable.ic_media_play, button, ::playOrPause)
                    if (!tiny) MediaButton("Next", R.drawable.ic_media_next, button) { if (now.playing) press(media::next) else start(media::next) }
                }
            }
            val words = if (busy) "Starting…" to now.words.second else now.words
            if (beside) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                What(words, now, Modifier.weight(0.8f))
                buttons(Modifier.weight(1f).fillMaxHeight())
            } else Column(verticalArrangement = Arrangement.spacedBy(if (low) 4.dp else 10.dp)) {
                if (low && narrow) Text(
                    // With so little room, what it is matters more than that it isn't playing: the button shows that.
                    if (now.playing || now.open || busy) words.first else words.second ?: words.first,
                    fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                else if (low) Fitted(listOfNotNull(words.first, words.second).joinToString(" – "), TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold))
                else What(words, now, Modifier.fillMaxWidth())
                buttons(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

@Composable
private fun What(words: Pair<String, String?>, now: NowPlaying, modifier: Modifier) = Row(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    now.picture?.let { Image(remember(it) { it.asImageBitmap() }, contentDescription = null, Modifier.size(72.dp).clip(TileShape)) }
    Column {
        Text(words.first, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        words.second?.let { Text(it, fontSize = 17.sp, lineHeight = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
private fun MediaButton(text: String, @DrawableRes icon: Int, modifier: Modifier, onClick: () -> Unit) =
    Button(onClick, modifier, shape = TileShape, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)) {
        BoxWithConstraints(contentAlignment = Alignment.Center) {
            // In a low tile the picture gives way first, as the word says what it does.
            val room = maxHeight
            val short = room < 72.dp
            // Part of a word is worse than none, and what these show is well known.
            val wordless = maxWidth < 90.dp
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (room >= 48.dp || wordless) Icon(painterResource(icon), contentDescription = if (wordless) text else null, modifier = Modifier.size(if (short && !wordless) 26.dp else 40.dp))
                if (!wordless) Fitted(text, TextStyle(fontSize = if (short) 18.sp else 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center))
            }
        }
    }

private const val LOOK_MS = 1000L
