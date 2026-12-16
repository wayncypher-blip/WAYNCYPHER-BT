package com.wayncyper.chat

import android.media.MediaPlayer
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val full = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)

@Composable
private fun BoxScope.ViewerBar(m: ChatMsg, onClose: () -> Unit) {
    val ctx = LocalContext.current
    Row(
        Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color(0x99000000))
            .statusBarsPadding().padding(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClose) { Icon(Icons.Default.Close, "Close", tint = Color.White) }
        Text(m.fname, color = Color.White, maxLines = 1, modifier = Modifier.weight(1f))
        IconButton({ m.path?.let { shareExternal(ctx, it, m.fname) } }) {
            Icon(Icons.Default.Share, "Share", tint = Color.White)
        }
        IconButton({ saveWithToast(ctx, m) }) { Icon(Icons.Default.Download, "Save", tint = Color.White) }
        IconButton({ m.path?.let { openExternal(ctx, it, m.fname) } }) {
            Icon(Icons.Default.OpenInNew, "Open with", tint = Color.White)
        }
    }
}

/** Full-screen photo viewer: pinch to zoom, double-tap, drag, and swipe between photos. */
@Composable
fun ImageViewer(images: List<ChatMsg>, start: Int, onClose: () -> Unit) {
    var idx by remember { mutableIntStateOf(start.coerceIn(0, images.lastIndex)) }
    var scale by remember { mutableFloatStateOf(1f) }
    var off by remember { mutableStateOf(Offset.Zero) }
    val m = images[idx]
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, m.path) {
        value = withContext(Dispatchers.IO) { m.path?.let { decodeScaled(it, 2048)?.asImageBitmap() } }
    }
    LaunchedEffect(idx) { scale = 1f; off = Offset.Zero }

    Dialog(onDismissRequest = onClose, properties = full) {
        Box(
            Modifier.fillMaxSize().background(Color.Black)
                .pointerInput(idx, scale) {
                    if (scale <= 1.05f) {
                        var total = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { total = 0f },
                            onHorizontalDrag = { _, d -> total += d },
                            onDragEnd = {
                                if (total < -110f && idx < images.lastIndex) idx++
                                else if (total > 110f && idx > 0) idx--
                            }
                        )
                    }
                }
        ) {
            val b = bmp
            if (b != null) {
                Image(
                    b, m.fname,
                    Modifier.fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures(onDoubleTap = {
                                if (scale > 1f) { scale = 1f; off = Offset.Zero } else scale = 2.5f
                            })
                        }
                        .pointerInput(scale > 1.05f) {
                            if (scale > 1.05f) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    scale = (scale * zoom).coerceIn(1f, 6f)
                                    off = if (scale <= 1f) Offset.Zero else off + pan
                                }
                            } else {
                                detectTransformGestures { _, _, zoom, _ ->
                                    if (zoom > 1.02f) scale = (scale * zoom).coerceIn(1f, 6f)
                                }
                            }
                        }
                        .graphicsLayer(scaleX = scale, scaleY = scale, translationX = off.x, translationY = off.y),
                    contentScale = ContentScale.Fit
                )
            } else CircularProgressIndicator(Modifier.align(Alignment.Center))
            ViewerBar(m, onClose)
            if (idx > 0) IconButton({ idx-- }, Modifier.align(Alignment.CenterStart)) {
                Icon(Icons.Default.ChevronLeft, "Previous", tint = Color.White, modifier = Modifier.size(40.dp))
            }
            if (idx < images.lastIndex) IconButton({ idx++ }, Modifier.align(Alignment.CenterEnd)) {
                Icon(Icons.Default.ChevronRight, "Next", tint = Color.White, modifier = Modifier.size(40.dp))
            }
            Text(
                "${idx + 1} / ${images.size}", color = Color.White, fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp)
            )
        }
    }
}

/** In-app player for video (with controls) and audio (with seek bar). */
@Composable
fun MediaViewer(m: ChatMsg, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = full) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (kindOf(m.fname) == Kind.VIDEO) {
                AndroidView(
                    factory = { c ->
                        VideoView(c).apply {
                            setVideoPath(m.path)
                            val mc = MediaController(c)
                            mc.setAnchorView(this)
                            setMediaController(mc)
                            setOnPreparedListener { start() }
                        }
                    },
                    modifier = Modifier.fillMaxSize().padding(vertical = 56.dp),
                    onRelease = { it.stopPlayback() }
                )
            } else AudioPlayer(m)
            ViewerBar(m, onClose)
        }
    }
}

@Composable
private fun AudioPlayer(m: ChatMsg) {
    val mp = remember { runCatching { MediaPlayer().apply { setDataSource(m.path); prepare() } }.getOrNull() }
    var playing by remember { mutableStateOf(false) }
    var pos by remember { mutableIntStateOf(0) }
    val dur = (mp?.duration ?: 1).coerceAtLeast(1)

    DisposableEffect(Unit) {
        mp?.setOnCompletionListener { playing = false; pos = 0; it.seekTo(0) }
        mp?.start(); playing = mp != null
        onDispose { runCatching { mp?.release() } }
    }
    LaunchedEffect(playing) { while (playing) { pos = mp?.currentPosition ?: 0; delay(250) } }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (mp == null) { Text("This audio can't be played here. Use “Open with”.", color = Color.White); return@Box }
        Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Default.MusicNote, null, Modifier.size(96.dp), tint = Pal.accent)
            Text(m.fname, color = Color.White, maxLines = 2)
            Spacer(Modifier.height(16.dp))
            Slider(
                value = pos.toFloat(), valueRange = 0f..dur.toFloat(),
                onValueChange = { pos = it.toInt(); mp.seekTo(pos) }
            )
            Text("${fmtDur(pos)} / ${fmtDur(dur)}", color = Color.LightGray, fontSize = 12.sp)
            IconButton({
                if (playing) { mp.pause(); playing = false } else { mp.start(); playing = true }
            }, Modifier.size(72.dp)) {
                Icon(
                    if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, null,
                    Modifier.size(56.dp), tint = Pal.accent
                )
            }
        }
    }
}
