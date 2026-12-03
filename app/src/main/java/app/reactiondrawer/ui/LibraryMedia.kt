package app.reactiondrawer.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.media.MediaMetadataRetriever
import android.util.LruCache
import android.widget.ImageView
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.reactiondrawer.R
import app.reactiondrawer.media.MediaEditor
import app.reactiondrawer.data.Item
import kotlinx.coroutines.Dispatchers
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
        extractor.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 400, 400)
    } finally { extractor.release() }
}

private fun thumbnail(file: File, mime: String?): Bitmap? =
    if (mime?.startsWith("video/") == true) videoThumbnail(file) else MediaEditor.thumbnail(file, 420)

@Composable
internal fun LibraryThumbnail(item: Item, modifier: Modifier) {
    val file = item.file
    val key = file?.let { "${it.path}:${it.lastModified()}:${it.length()}" }
    val cached = key?.let { thumbnails.get(it) }
    val bitmap by produceState(cached, key) {
        value = cached
        if (key != null && cached == null) {
            value = withContext(Dispatchers.IO) {
                decodeSlots.withPermit {
                    try { thumbnails.get(key) ?: thumbnail(file, item.mime)?.also { thumbnails.put(key, it) } }
                    catch (_: Exception) { null }
                }
            }
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest), contentAlignment = Alignment.Center) {
        val loaded = bitmap
        if (loaded != null) Image(loaded.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        else Mark(if (file == null) Glyph.Link else Glyph.Photo, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun MediaPreview(item: Item, modifier: Modifier, edge: Int = 1200) {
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
    DisposableEffect(media) {
        (media as? Animatable)?.start()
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
                        (media as? Animatable)?.start()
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
                key(item.file) {
                    AndroidView(factory = { ctx -> VideoView(ctx).apply {
                        val controller = MediaController(ctx)
                        setMediaController(controller)
                        controller.setAnchorView(this)
                        setVideoPath(item.file?.path)
                        setOnPreparedListener { start() }
                    } }, modifier = Modifier.fillMaxSize())
                }
            } else {
                var zoom by remember { mutableFloatStateOf(1f) }
                var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
                val gestures = rememberTransformableState { scale, pan, _ ->
                    zoom = (zoom * scale).coerceIn(1f, 6f)
                    offset = if (zoom == 1f) androidx.compose.ui.geometry.Offset.Zero else offset + pan
                }
                Box(Modifier.fillMaxSize().transformable(gestures)) {
                    MediaPreview(item, Modifier.fillMaxSize().graphicsLayer {
                        scaleX = zoom; scaleY = zoom; translationX = offset.x; translationY = offset.y
                    }, edge = 2048)
                }
            }
            FilledIconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)) {
                Mark(Glyph.Close, stringResource(R.string.lib_close))
            }
        }
    }
}
