package app.reactiondrawer.ui

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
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
import app.reactiondrawer.media.AnimationConverter
import app.reactiondrawer.media.ClipExport
import app.reactiondrawer.media.ClipInfo
import app.reactiondrawer.media.ExportFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToLong

@Composable
internal fun AnimationExport(source: File, mime: String, onShare: (File, String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var info by remember(source) { mutableStateOf<ClipInfo?>(null) }
    var failed by remember(source) { mutableStateOf(false) }
    var running by remember { mutableStateOf<Job?>(null) }
    var output by remember(source) { mutableStateOf<ExportFile?>(null) }
    var openedShare by remember(source) { mutableStateOf(false) }
    var start by rememberSaveable(source.path) { mutableLongStateOf(0L) }
    var length by rememberSaveable(source.path) { mutableLongStateOf(6_000L) }
    var edge by rememberSaveable(source.path) { mutableIntStateOf(360) }
    var fps by rememberSaveable(source.path) { mutableIntStateOf(10) }
    val busy = running != null
    LaunchedEffect(source, mime) {
        try { info = withContext(Dispatchers.IO) { AnimationConverter.inspect(source, mime) } }
        catch (error: CancellationException) { throw error }
        catch (_: Exception) { failed = true }
    }
    fun clearPrepared() {
        if (!openedShare) output?.file?.delete()
        output = null
        openedShare = false
        failed = false
    }
    DisposableEffect(output) {
        val prepared = output
        onDispose { if (prepared != null && !openedShare) prepared.file.delete() }
    }
    fun leave() { running?.cancel(); onBack() }
    BackHandler { leave() }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        val videoOutput = mime == "image/gif"
        EditorHeader(stringResource(if (videoOutput) R.string.next_gif_to_mp4 else R.string.next_mp4_to_gif), ::leave)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(if (videoOutput) R.string.next_white_background else R.string.next_no_audio))
            val clip = info
            if (clip != null) {
                val lastStart = (clip.durationMs - 1).coerceAtLeast(0L)
                val startMs = start.coerceIn(0L, lastStart)
                val maxLength = minOf(clip.durationMs - startMs, AnimationConverter.MAX_CLIP_MS)
                val lengthMs = length.coerceIn(minOf(250L, maxLength), maxLength)
                Text(stringResource(R.string.next_clip_range, startMs / 1000f, (startMs + lengthMs) / 1000f,
                    clip.durationMs / 1000f))
                Text(stringResource(R.string.next_clip_start))
                Slider(startMs.toFloat().coerceAtMost(lastStart.coerceAtLeast(1).toFloat()), {
                    clearPrepared()
                    start = it.roundToLong().coerceIn(0L, lastStart)
                }, enabled = !busy && lastStart > 0, valueRange = 0f..lastStart.coerceAtLeast(1).toFloat())
                Text(stringResource(R.string.next_clip_length))
                Slider(lengthMs.toFloat(), {
                    clearPrepared()
                    length = it.roundToLong()
                }, enabled = !busy && maxLength > 250, valueRange = minOf(250f, maxLength.toFloat())..maxLength.coerceAtLeast(251).toFloat())
                Text(stringResource(R.string.editor_edge))
                EditorChoices {
                    listOf(240, 360, 480, 640).forEach { pixels ->
                        FilterChip(edge == pixels, { clearPrepared(); edge = pixels },
                            { Text(stringResource(R.string.editor_pixels, pixels)) }, enabled = !busy)
                    }
                }
                Text(stringResource(R.string.next_fps))
                EditorChoices {
                    listOf(5, 10, 15).forEach { choice ->
                        FilterChip(fps == choice, { clearPrepared(); fps = choice },
                            { Text(stringResource(R.string.next_fps_number, choice)) }, enabled = !busy)
                    }
                }
                val prepared = output
                if (prepared == null) Button(enabled = !busy, onClick = {
                    failed = false
                    running = scope.launch {
                        var created: ExportFile? = null
                        try {
                            withContext(Dispatchers.IO) {
                                val dir = File(context.cacheDir, "exports")
                                dir.listFiles { candidate -> candidate.name.startsWith("clip-") }
                                    ?.filter { System.currentTimeMillis() - it.lastModified() > 24*60*60*1000L }
                                    ?.forEach(File::delete)
                                created = AnimationConverter.convert(source, mime,
                                    ClipExport(startMs, startMs + lengthMs, edge, fps), dir)
                            }
                            output = created
                        } catch (error: CancellationException) { created?.file?.delete(); throw error }
                        catch (_: Exception) { created?.file?.delete(); failed = true }
                        finally { running = null }
                    }
                }) { Text(stringResource(R.string.next_prepare)) }
                else Text(stringResource(R.string.editor_file_summary, prepared.mime,
                    Formatter.formatShortFileSize(context, prepared.file.length())))
            } else if (!failed) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (failed) Text(stringResource(R.string.next_clip_failed), color = MaterialTheme.colorScheme.error)
        }
        EditorFooter(stringResource(R.string.editor_share_action), Glyph.Share,
            enabled = output != null && !busy, busy = false) {
            output?.let { openedShare = true; onShare(it.file, it.mime) }
        }
    }
}
