@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package app.reactiondrawer.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.media.MediaMetadataRetriever
import android.util.LruCache
import android.widget.ImageView
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.reactiondrawer.R
import app.reactiondrawer.media.MediaEditor
import app.reactiondrawer.data.Item
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

private val thumbnails = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount.coerceAtLeast(1)
}
private val decodeSlots = Semaphore(3)

private fun scaled(width: Int, height: Int, edge: Int): Pair<Int, Int> {
    val ratio = (edge.toDouble() / maxOf(1, width, height)).coerceAtMost(1.0)
    return (width * ratio).toInt().coerceAtLeast(1) to (height * ratio).toInt().coerceAtLeast(1)
}

private fun videoThumbnail(file: File): Bitmap? {
    val extractor = MediaMetadataRetriever()
    return try {
        extractor.setDataSource(file.path)
        extractor.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 320)
    } finally { extractor.release() }
}

private fun thumbnail(file: File, mime: String?): Bitmap? =
    if (mime?.startsWith("video/") == true) videoThumbnail(file) else MediaEditor.thumbnail(file, 320)

private val thumbnailDiskLock = Any()
private var thumbnailWrites = 0

private fun diskThumbnail(dir: File, file: File, mime: String?): Bitmap? {
    // The filename is the immutable SHA-256 of the managed media blob.
    val target = File(dir, "${file.name}.webp")
    target.takeIf(File::isFile)?.let { BitmapFactory.decodeFile(it.path) }?.let {
        target.setLastModified(System.currentTimeMillis())
        return it
    }
    val decoded = thumbnail(file, mime) ?: return null
    try {
        synchronized(thumbnailDiskLock) {
            if (dir.mkdirs() || dir.isDirectory) {
                val temp = File.createTempFile(".thumb-", ".part", dir)
                try {
                    val complete = temp.outputStream().use { decoded.compress(Bitmap.CompressFormat.WEBP, 85, it) }
                    if (complete) temp.renameTo(target)
                } finally { temp.delete() }
                if (++thumbnailWrites % 32 == 1) {
                    var total = 0L
                    for (cached in dir.listFiles().orEmpty().sortedByDescending(File::lastModified)) {
                        total += cached.length()
                        if (total > 64L * 1024 * 1024) cached.delete()
                    }
                }
            }
        }
    } catch (_: java.io.IOException) {
        // A full cache volume should still allow an in-memory preview.
    }
    return decoded
}

@Composable
internal fun LibraryThumbnail(item: Item, modifier: Modifier, fill: Boolean = false) {
    val cache = File(LocalContext.current.cacheDir, "thumbnails-v1")
    val file = item.file
    val key = file?.let { it.name }
    val cached = key?.let { thumbnails.get(it) }
    val bitmap by produceState(cached, key) {
        value = cached
        if (key != null && cached == null) {
            value = withContext(Dispatchers.IO) {
                decodeSlots.withPermit {
                    try { thumbnails.get(key) ?: diskThumbnail(cache, file, item.mime)?.also { thumbnails.put(key, it) } }
                    catch (_: Exception) { null }
                }
            }
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest), contentAlignment = Alignment.Center) {
        val loaded = bitmap
        if (loaded != null) Image(loaded.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = if (fill) ContentScale.Crop else ContentScale.Fit)
        else Mark(if (file == null) Glyph.Link else Glyph.Photo, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun MediaPreview(item: Item, modifier: Modifier, edge: Int = 1200, playing: Boolean = true, restart: Int = 0) {
    val file = item.file ?: return
    val key = "${file.path}:${file.lastModified()}:${file.length()}"
    if (item.mime?.startsWith("video/") == true) {
        LibraryThumbnail(item, modifier)
        return
    }
    var failed by remember(key, edge) { mutableStateOf(false) }
    val drawable by produceState<Drawable?>(null, key, edge) {
        value = null
        value = withContext(Dispatchers.IO) {
            try {
                ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    val (w, h) = scaled(info.size.width, info.size.height, edge)
                    decoder.setTargetSize(w, h)
                }
            } catch (_: Exception) { null }
        }
        failed = value == null
    }
    val media = drawable
    DisposableEffect(media, playing, restart) {
        if (playing) (media as? Animatable)?.start() else (media as? Animatable)?.stop()
        onDispose { (media as? Animatable)?.stop() }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        if (media != null) {
            val label = stringResource(R.string.lib_preview, item.title)
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
                update = {
                    if (it.drawable !== media) {
                        it.setImageDrawable(media)
                        if (playing) (media as? Animatable)?.start()
                    }
                    it.contentDescription = label
                }
            )
        } else if (failed) Text(stringResource(R.string.lib_unavailable), color = MaterialTheme.colorScheme.onSurfaceVariant)
        else CircularProgressIndicator(Modifier.size(26.dp))
    }
}

@Composable
internal fun FullMedia(item: Item, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (item.mime?.startsWith("video/") == true) {
                VideoPlayback(item)
            } else {
                var playing by remember { mutableStateOf(true) }
                var restart by remember { mutableIntStateOf(0) }
                val file = item.file
                val animated by produceState(false, file) {
                    value = withContext(Dispatchers.IO) {
                        file?.let { runCatching { MediaEditor.inspect(it).animated }.getOrDefault(false) } ?: false
                    }
                }
                var zoom by remember { mutableFloatStateOf(1f) }
                var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
                val gestures = rememberTransformableState { scale, pan, _ ->
                    zoom = (zoom * scale).coerceIn(1f, 6f)
                    offset = if (zoom == 1f) androidx.compose.ui.geometry.Offset.Zero else offset + pan
                }
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxWidth().weight(1f).clipToBounds().transformable(gestures)) {
                        MediaPreview(item, Modifier.fillMaxSize().graphicsLayer {
                            scaleX = zoom; scaleY = zoom; translationX = offset.x; translationY = offset.y
                        }, edge = 2048, playing = playing, restart = restart)
                    }
                    if (animated) PlaybackPanel {
                        PlaybackActions {
                            Button(onClick = { playing = !playing }) {
                                Text(stringResource(if (playing) R.string.daily_pause else R.string.daily_play))
                            }
                            OutlinedButton(onClick = { restart++; playing = true }) { Text(stringResource(R.string.daily_restart)) }
                        }
                    }
                }
            }
            FilledIconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)) {
                Mark(Glyph.Close, stringResource(R.string.lib_close))
            }
        }
    }
}

@Composable
private fun VideoPlayback(item: Item) {
    var view by remember(item.file) { mutableStateOf<VideoView?>(null) }
    var player by remember(item.file) { mutableStateOf<android.media.MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(true) }
    var muted by remember { mutableStateOf(false) }
    var repeat by remember { mutableStateOf(false) }
    var position by remember { mutableFloatStateOf(0f) }
    var duration by remember { mutableFloatStateOf(0f) }
    var seeking by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val videoPath = item.file?.path ?: return
    DisposableEffect(view) {
        val video = view
        onDispose { video?.stopPlayback() }
    }
    LaunchedEffect(player, muted, repeat) {
        player?.setVolume(if (muted) 0f else 1f, if (muted) 0f else 1f)
        player?.isLooping = repeat
    }
    LaunchedEffect(view, seeking) {
        val video = view ?: return@LaunchedEffect
        while (!seeking) {
            position = video.currentPosition.coerceAtLeast(0).toFloat()
            delay(250)
        }
    }
    Column(Modifier.fillMaxSize()) {
        AndroidView(factory = { ctx -> VideoView(ctx).apply {
            view = this
            setOnPreparedListener { ready ->
                player = ready
                duration = ready.duration.coerceAtLeast(0).toFloat()
                if (playing) start()
            }
            setOnCompletionListener { playing = false }
            setOnErrorListener { _, _, _ -> failed = true; player = null; true }
            setVideoPath(videoPath)
        } }, modifier = Modifier.fillMaxWidth().weight(1f))
        if (failed) PlaybackPanel { Text(stringResource(R.string.lib_unavailable)) }
        else PlaybackPanel {
            val seek = stringResource(R.string.daily_seek)
            Slider(position.coerceIn(0f, duration.coerceAtLeast(1f)), {
                seeking = true
                position = it
            }, enabled = duration > 0, valueRange = 0f..duration.coerceAtLeast(1f), onValueChangeFinished = {
                view?.seekTo(position.toInt())
                seeking = false
            }, modifier = Modifier.semantics { contentDescription = seek })
            PlaybackActions {
                Button(onClick = {
                    val video = view ?: return@Button
                    if (playing) video.pause() else {
                        if (duration > 0 && position >= duration - 250) video.seekTo(0)
                        video.start()
                    }
                    playing = !playing
                }, enabled = player != null) { Text(stringResource(if (playing) R.string.daily_pause else R.string.daily_play)) }
                PlaybackToggle(muted, { muted = !muted }, R.string.daily_mute)
                PlaybackToggle(repeat, { repeat = !repeat }, R.string.daily_loop)
            }
        }
    }
}

@Composable
private fun PlaybackPanel(content: @Composable ColumnScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), content = content)
        }
    }
}

@Composable
private fun PlaybackActions(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically), content = content)
}

@Composable
private fun PlaybackToggle(selected: Boolean, onClick: () -> Unit, label: Int) {
    val scheme = MaterialTheme.colorScheme
    FilterChip(selected = selected, onClick = onClick, label = { Text(stringResource(label)) },
        leadingIcon = if (selected) ({ Mark(Glyph.Check, modifier = Modifier.size(16.dp)) }) else null,
        border = FilterChipDefaults.filterChipBorder(enabled = true, selected = selected,
            borderColor = scheme.outline, selectedBorderColor = scheme.primary),
        colors = FilterChipDefaults.filterChipColors(
            labelColor = scheme.onSurface,
            selectedContainerColor = scheme.primaryContainer,
            selectedLabelColor = scheme.onPrimaryContainer,
            selectedLeadingIconColor = scheme.onPrimaryContainer
        ))
}
