package app.reactiondrawer.ui

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.reactiondrawer.R
import app.reactiondrawer.media.ExportFile
import app.reactiondrawer.media.ExportPreset
import app.reactiondrawer.media.MediaEditor
import app.reactiondrawer.media.OutputFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

private enum class ShareMode(val label: Int, val hint: Int) {
    Original(R.string.editor_original, R.string.editor_original_hint),
    Messaging(R.string.editor_messaging, R.string.editor_messaging_hint),
    Custom(R.string.editor_custom, R.string.editor_custom_hint)
}

@Composable
fun ExportScreen(source: File, mime: String, onShare: (File, String) -> Unit, onBack: () -> Unit, preferMessaging: Boolean = false) {
    if (mime == "image/gif" || mime == "video/mp4") {
        AnimationExport(source, mime, onShare, onBack)
        return
    }
    val context = LocalContext.current
    var mode by rememberSaveable(source.path) { mutableStateOf(if (preferMessaging) ShareMode.Messaging else ShareMode.Custom) }
    var format by rememberSaveable { mutableStateOf(OutputFormat.JPEG) }
    var edge by rememberSaveable { mutableIntStateOf(1280) }
    var quality by rememberSaveable { mutableIntStateOf(85) }
    var editable: Boolean? by remember(source, mime) { mutableStateOf(null) }

    LaunchedEffect(source, mime) {
        editable = withContext(Dispatchers.IO) { MediaEditor.editable(source, mime) }
    }

    val currentMode = if (editable == true) mode else ShareMode.Original
    val preset = when (currentMode) {
        ShareMode.Original -> ExportPreset.Original
        ShareMode.Messaging -> ExportPreset.Messaging
        ShareMode.Custom -> ExportPreset.Custom(format, edge, quality)
    }
    val scroll = rememberScrollState()
    val encoder = remember { Mutex() }
    key(source, mime, preset) {
        var ready by remember { mutableStateOf<ExportFile?>(null) }
        var preview by remember { mutableStateOf<Bitmap?>(null) }
        var dimensions by remember { mutableStateOf<Pair<Int, Int>?>(null) }
        var failed by remember { mutableStateOf(false) }
        // A file handed to Android must remain available while its recipient opens it.
        var shared by remember { mutableStateOf(false) }
        val dir = remember { File(context.cacheDir, "exports") }
        LaunchedEffect(Unit) {
            var encoded: ExportFile? = null
            try {
                if (preset != ExportPreset.Original) delay(160)
                // A cancelled native encoder can keep running. Serialize encodes across preset changes
                // so switching quickly never allocates several full-resolution bitmaps at once.
                encoder.withLock {
                    withContext(Dispatchers.IO) {
                        require(source.isFile)
                        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }
                            ?.forEach { it.delete() }
                        encoded = MediaEditor.export(source, mime, preset, dir)
                    }
                }
                val output = requireNotNull(encoded)
                val (image, size) = withContext(Dispatchers.IO) { previewOutput(output) }
                preview = image
                dimensions = size
                ready = output
            } catch (cancelled: CancellationException) {
                if (encoded?.file != source) encoded?.file?.delete()
                throw cancelled
            } catch (_: Exception) {
                if (encoded?.file != source) encoded?.file?.delete()
                failed = true
            }
        }
        DisposableEffect(Unit) {
            onDispose { if (!shared && ready?.file != source) ready?.file?.delete() }
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            EditorHeader(stringResource(R.string.editor_export), onBack)
            Column(Modifier.weight(1f).verticalScroll(scroll).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val output = ready
                val metadata = if (output != null) {
                    val summary = stringResource(R.string.editor_file_summary, output.mime,
                        Formatter.formatShortFileSize(context, output.file.length()))
                    val size = dimensions
                    if (size != null) stringResource(R.string.editor_output_details, summary, size.first, size.second) else summary
                } else null
                EditorPreview(preview, stringResource(R.string.editor_ready_preview), !failed && output == null, metadata)
                if (failed) Text(stringResource(R.string.editor_output_unavailable),
                    color = MaterialTheme.colorScheme.error)
                if (editable == true) {
                    EditorChoices {
                        ShareMode.entries.forEach { option ->
                            EditorChoice(currentMode == option, { mode = option }, { Text(stringResource(option.label)) })
                        }
                    }
                }
                Text(stringResource(if (editable == false) R.string.editor_only_original else currentMode.hint),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (currentMode == ShareMode.Custom) {
                    Text(stringResource(R.string.editor_format), style = MaterialTheme.typography.titleSmall)
                    EditorChoices {
                        OutputFormat.entries.forEach { choice ->
                            val label = when (choice) {
                                OutputFormat.JPEG -> R.string.editor_format_jpeg
                                OutputFormat.PNG -> R.string.editor_format_png
                                OutputFormat.WEBP -> R.string.editor_format_webp
                            }
                            EditorChoice(format == choice, { format = choice }, { Text(stringResource(label)) })
                        }
                    }
                    Text(stringResource(R.string.editor_edge), style = MaterialTheme.typography.titleSmall)
                    EditorChoices {
                        listOf(640, 1280, MediaEditor.MAX_EDGE).forEach { pixels ->
                            EditorChoice(edge == pixels, { edge = pixels }, { Text(stringResource(R.string.editor_pixels, pixels)) })
                        }
                    }
                    if (format != OutputFormat.PNG) {
                        Text(stringResource(R.string.editor_quality), style = MaterialTheme.typography.titleSmall)
                        EditorChoices {
                            listOf(70, 85, 95).forEach { percent ->
                                EditorChoice(quality == percent, { quality = percent },
                                    { Text(stringResource(R.string.editor_quality_value, percent)) })
                            }
                        }
                    }
                    if (format == OutputFormat.JPEG) Text(stringResource(R.string.editor_jpeg_background),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            EditorFooter(stringResource(R.string.editor_share_action), Glyph.Share, enabled = ready != null) {
                ready?.let {
                    shared = true
                    onShare(it.file, it.mime)
                }
            }
        }
    }
}

private fun previewOutput(output: ExportFile): Pair<Bitmap?, Pair<Int, Int>?> {
    // Preview failure must not prevent sharing the byte-for-byte original.
    return try {
        if (output.mime.startsWith("video/")) {
            val media = MediaMetadataRetriever()
            try {
                media.setDataSource(output.file.path)
                val width = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
                val height = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
                val rotation = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()
                val size = if (width != null && height != null) {
                    if (rotation == 90 || rotation == 270) height to width else width to height
                } else null
                media.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 720, 720) to size
            } finally {
                media.release()
            }
        } else if (output.mime.startsWith("image/")) {
            val info = MediaEditor.inspect(output.file)
            MediaEditor.thumbnail(output.file, 720) to (info.width to info.height)
        } else null to null
    } catch (_: Exception) {
        null to null
    }
}
