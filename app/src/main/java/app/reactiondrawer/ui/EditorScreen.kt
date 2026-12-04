package app.reactiondrawer.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.reactiondrawer.R
import app.reactiondrawer.media.EditRecipe
import app.reactiondrawer.media.MediaEditor
import app.reactiondrawer.media.MediaInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

@Composable
internal fun EditorHeader(title: String, onBack: () -> Unit, enabled: Boolean = true) {
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, enabled = enabled) {
                Mark(Glyph.Back, stringResource(R.string.editor_back), Modifier.size(20.dp))
            }
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
internal fun EditorPreview(image: Bitmap?, label: String, busy: Boolean = false, info: String? = null) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().border(1.dp, scheme.outlineVariant).padding(1.dp)) {
        Box(Modifier.fillMaxWidth().height(214.dp).background(scheme.surfaceContainerLowest),
            contentAlignment = Alignment.Center) {
            if (image != null) {
                // Show a checkerboard behind transparent pixels.
                val tileColor = MaterialTheme.colorScheme.onSurface.copy(alpha = .06f)
                Canvas(Modifier.matchParentSize()) {
                    val tile = 14.dp.toPx()
                    var row = 0
                    while (row * tile < size.height) {
                        var col = row % 2
                        while (col * tile < size.width) {
                            drawRect(tileColor, Offset(col * tile, row * tile), Size(tile, tile))
                            col += 2
                        }
                        row++
                    }
                }
                Image(image.asImageBitmap(), label, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            } else if (busy) {
                val loading = stringResource(R.string.editor_loading)
                CircularProgressIndicator(Modifier.size(30.dp).semantics { contentDescription = loading })
            } else {
                Mark(Glyph.Photo, modifier = Modifier.size(32.dp), tint = scheme.onSurfaceVariant)
            }
        }
        if (info != null) {
            HorizontalDivider(color = scheme.outlineVariant)
            Text(info, Modifier.fillMaxWidth().background(scheme.surfaceContainer).padding(horizontal = 10.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace,
                color = scheme.onSurface)
        }
    }
}

@Composable
internal fun EditorChoice(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, enabled: Boolean = true) {
    val scheme = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    FilterChip(selected, onClick, label, modifier = Modifier.onFocusChanged { focused = it.hasFocus },
        enabled = enabled, shape = RoundedCornerShape(2.dp),
        border = BorderStroke(if (focused) 2.dp else 1.dp,
            when {
                focused -> scheme.onSurface
                selected -> scheme.primary
                else -> scheme.outlineVariant
            }),
        colors = FilterChipDefaults.filterChipColors(containerColor = scheme.surfaceContainer,
            selectedContainerColor = scheme.primaryContainer, selectedLabelColor = scheme.onPrimaryContainer))
}

@Composable
internal fun EditorFooter(label: String, icon: Glyph, enabled: Boolean, busy: Boolean = false, onClick: () -> Unit) {
    Column {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.End) {
            Button(onClick, enabled = enabled, shape = RoundedCornerShape(3.dp)) {
                if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else Mark(icon, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(label)
            }
        }
    }
}

@Composable
internal fun EditorChoices(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(5.dp), content = content)
}

/** onSave runs on IO; the rendered file is available until that callback returns. */
@Composable
fun EditorScreen(
    original: File, originalMime: String, initialRecipe: String?,
    onSave: suspend (recipe: String, rendered: File, mime: String) -> Unit, onBack: () -> Unit,
) {
    val cache = File(LocalContext.current.cacheDir, "remix")
    val scope = rememberCoroutineScope()
    var encoded by rememberSaveable(original.path, initialRecipe) {
        mutableStateOf(initialRecipe ?: EditRecipe().toJson())
    }
    val recipe = remember(encoded) { runCatching { EditRecipe.fromJson(encoded) }.getOrNull() }
    var captionMode by rememberSaveable { mutableStateOf(false) }
    var showPreview by rememberSaveable { mutableStateOf(false) }
    var adjustingCrop by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf(false) }
    var loadError by remember(original) { mutableStateOf(false) }
    var base by remember(original) { mutableStateOf<Bitmap?>(null) }
    var sourceInfo by remember(original) { mutableStateOf<MediaInfo?>(null) }
    var preview by remember(original) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(original, originalMime) {
        if (recipe == null) return@LaunchedEffect
        try {
            val (decoded, info) = withContext(Dispatchers.IO) {
                require(originalMime.startsWith("image/"))
                val header = MediaEditor.inspect(original)
                require(!header.animated)
                MediaEditor.thumbnail(original, 960) to header
            }
            base = decoded
            sourceInfo = info
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            loadError = true
        }
    }
    LaunchedEffect(base, recipe) {
        val decoded = base ?: return@LaunchedEffect
        if (recipe != null) {
            delay(50)
            preview = withContext(Dispatchers.Default) { MediaEditor.renderBitmap(decoded, recipe, 800) }
        }
    }
    fun change(next: EditRecipe) {
        encoded = next.toJson()
        saveError = false
    }
    BackHandler(enabled = saving) { /* Finish the in-flight save before handling back. */ }
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 12.dp)) {
        EditorHeader(stringResource(R.string.editor_heading), onBack, !saving)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val metadata = sourceInfo?.let { stringResource(R.string.editor_source_info, originalMime, it.width, it.height) }
            val source = base
            if (!captionMode && !showPreview && recipe != null && source != null) {
                CropHandles(source, recipe, !saving, onAdjust = { adjustingCrop = true }, onChange = ::change)
                metadata?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
            } else {
                EditorPreview(preview, stringResource(R.string.editor_source_preview),
                    busy = !loadError && preview == null && recipe != null, info = metadata)
            }
            if (recipe == null || loadError) {
                Text(stringResource(if (recipe == null) R.string.editor_invalid_recipe else R.string.editor_unavailable),
                    color = MaterialTheme.colorScheme.error)
            } else if (base != null) {
                val decoded = base!!
                EditorChoices {
                    EditorChoice(!captionMode && !showPreview, { captionMode = false; showPreview = false }, { Text(stringResource(R.string.editor_crop)) }, enabled = !saving)
                    EditorChoice(captionMode, { captionMode = true; showPreview = false }, { Text(stringResource(R.string.editor_caption)) }, enabled = !saving)
                    EditorChoice(showPreview, { captionMode = false; showPreview = !showPreview },
                        { Text(stringResource(R.string.daily_edit_preview)) }, enabled = !saving)
                    OutlinedButton({ change(recipe.copy(turns = (recipe.turns + 1) % 4)); showPreview = true; captionMode = false }, enabled = !saving,
                        shape = RoundedCornerShape(2.dp), contentPadding = PaddingValues(horizontal = 12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                        Text(stringResource(R.string.editor_rotate))
                    }
                }
                if (captionMode) {
                    OutlinedTextField(recipe.caption, { change(recipe.copy(caption = it.take(EditRecipe.CAPTION_LIMIT))) },
                        modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.editor_caption)) },
                        enabled = !saving, maxLines = 4, shape = RoundedCornerShape(2.dp), supportingText = {
                            Text(stringResource(R.string.editor_caption_count, recipe.caption.length, EditRecipe.CAPTION_LIMIT))
                        })
                    Text(stringResource(R.string.editor_position), style = MaterialTheme.typography.titleSmall)
                    EditorChoices {
                        EditorChoice(recipe.captionAtTop, { change(recipe.copy(captionAtTop = true)) },
                            { Text(stringResource(R.string.editor_top)) }, enabled = !saving)
                        EditorChoice(!recipe.captionAtTop, { change(recipe.copy(captionAtTop = false)) },
                            { Text(stringResource(R.string.editor_bottom)) }, enabled = !saving)
                    }
                } else {
                    EditorChoices {
                        listOf(R.string.editor_full to 0f, R.string.editor_square to 1f,
                            R.string.editor_wide to 16f / 9f).forEach { (label, aspect) ->
                            val cropped = centeredCrop(recipe, decoded, aspect)
                            EditorChoice(recipe == cropped, { change(cropped) }, { Text(stringResource(label)) }, enabled = !saving)
                        }
                    }
                    Text(stringResource(R.string.daily_crop_hint), style = MaterialTheme.typography.bodySmall)
                    if (!showPreview) {
                        TextButton(onClick = { adjustingCrop = true }, enabled = !saving) {
                            Text(stringResource(R.string.editor_adjust_crop))
                        }
                    }
                }
            }
            if (saveError) Text(stringResource(R.string.editor_save_error), color = MaterialTheme.colorScheme.error)
        }
        EditorFooter(stringResource(R.string.editor_save), Glyph.Check,
            enabled = !saving && preview != null && recipe != null, busy = saving) {
            val edit = recipe ?: return@EditorFooter
            saving = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val output = MediaEditor.saveRemix(original, edit, cache)
                        try { onSave(edit.toJson(), output.file, output.mime) }
                        finally { output.file.delete() }
                    }
                    onBack()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    saveError = true
                } finally {
                    saving = false
                }
            }
        }
    }
    if (adjustingCrop && recipe != null) {
        CropAdjustments(recipe, onDismiss = { adjustingCrop = false }, onApply = {
            change(it)
            adjustingCrop = false
        })
    }
}

private fun centeredCrop(recipe: EditRecipe, base: Bitmap, aspect: Float): EditRecipe {
    if (aspect == 0f) return recipe.copy(left = 0f, top = 0f, right = 1f, bottom = 1f)
    val sourceAspect = base.width.toFloat() / base.height
    val ratio = if (recipe.turns % 2 == 0) aspect else 1f / aspect
    val width = (ratio / sourceAspect).coerceAtMost(1f)
    val height = (sourceAspect / ratio).coerceAtMost(1f)
    return recipe.copy(left = (1 - width) / 2, top = (1 - height) / 2,
        right = (1 + width) / 2, bottom = (1 + height) / 2)
}

private data class CropFrame(val origin: Offset, val size: Size) {
    fun point(x: Float, y: Float) = origin + Offset(x * size.width, y * size.height)
}

private fun cropFrame(canvas: Size, image: Bitmap, gutter: Float): CropFrame {
    val scale = minOf((canvas.width - 2 * gutter).coerceAtLeast(0f) / image.width,
        (canvas.height - 2 * gutter).coerceAtLeast(0f) / image.height)
    val imageSize = Size(image.width * scale, image.height * scale)
    return CropFrame(Offset((canvas.width - imageSize.width) / 2, (canvas.height - imageSize.height) / 2), imageSize)
}

@Composable
private fun CropHandles(image: Bitmap, recipe: EditRecipe, enabled: Boolean, onAdjust: () -> Unit,
    onChange: (EditRecipe) -> Unit) {
    val current by rememberUpdatedState(recipe)
    val update by rememberUpdatedState(onChange)
    val accent = MaterialTheme.colorScheme.primary
    val caption = stringResource(R.string.daily_crop_hint)
    val adjust = stringResource(R.string.editor_adjust_crop)
    val gutter = 12.dp
    Box(Modifier.fillMaxWidth().height(290.dp).background(MaterialTheme.colorScheme.surfaceContainerLowest)
        .semantics {
            contentDescription = caption
            if (enabled) customActions = listOf(CustomAccessibilityAction(adjust) { onAdjust(); true })
        }) {
        Image(image.asImageBitmap(), null, Modifier.fillMaxSize().padding(gutter), contentScale = ContentScale.Fit)
        Canvas(Modifier.matchParentSize().pointerInput(image, enabled) {
            if (!enabled) return@pointerInput
            val frame = cropFrame(Size(size.width.toFloat(), size.height.toFloat()), image, gutter.toPx())
            if (frame.size.isEmpty()) return@pointerInput
            var handle = -1
            var working = current
            detectDragGestures(onDragStart = { start ->
                working = current
                val corners = listOf(frame.point(working.left, working.top), frame.point(working.right, working.top),
                    frame.point(working.left, working.bottom), frame.point(working.right, working.bottom))
                val nearest = corners.indices.minBy { (corners[it] - start).getDistance() }
                val inside = start.x in corners.first().x..corners.last().x && start.y in corners.first().y..corners.last().y
                // Leave room to move a small crop from its center.
                val reach = if (inside) minOf(36.dp.toPx(),
                    (corners.last() - corners.first()).let { minOf(it.x, it.y) } / 3f) else 36.dp.toPx()
                handle = when {
                    (corners[nearest] - start).getDistance() <= reach -> nearest
                    inside -> 4
                    else -> -1
                }
            }) { change, drag ->
                if (handle < 0) return@detectDragGestures
                change.consume()
                val dx = drag.x / frame.size.width
                val dy = drag.y / frame.size.height
                val r = working
                working = if (handle == 4) {
                    val shiftX = dx.coerceIn(-r.left, 1f - r.right)
                    val shiftY = dy.coerceIn(-r.top, 1f - r.bottom)
                    r.copy(left = r.left + shiftX, right = r.right + shiftX, top = r.top + shiftY, bottom = r.bottom + shiftY)
                } else {
                    val x = if (handle % 2 == 0) CropEdge.Left else CropEdge.Right
                    val y = if (handle < 2) CropEdge.Top else CropEdge.Bottom
                    r.withCropEdge(x, x.value(r) + dx).withCropEdge(y, y.value(r) + dy)
                }
                update(working)
            }
        }) {
            val frame = cropFrame(size, image, gutter.toPx())
            if (frame.size.isEmpty()) return@Canvas
            val topLeft = frame.point(recipe.left, recipe.top)
            val bottomRight = frame.point(recipe.right, recipe.bottom)
            val right = frame.origin.x + frame.size.width
            val bottom = frame.origin.y + frame.size.height
            val mask = Color.Black.copy(alpha = .56f)
            drawRect(mask, frame.origin, Size(frame.size.width, topLeft.y - frame.origin.y))
            drawRect(mask, Offset(frame.origin.x, bottomRight.y), Size(frame.size.width, bottom - bottomRight.y))
            drawRect(mask, Offset(frame.origin.x, topLeft.y), Size(topLeft.x - frame.origin.x, bottomRight.y - topLeft.y))
            drawRect(mask, Offset(bottomRight.x, topLeft.y), Size(right - bottomRight.x, bottomRight.y - topLeft.y))
            val cropSize = Size(bottomRight.x - topLeft.x, bottomRight.y - topLeft.y)
            drawRect(Color.Black, topLeft, cropSize, style = Stroke(4.dp.toPx()))
            drawRect(accent, topLeft, cropSize, style = Stroke(2.dp.toPx()))
            for (point in listOf(topLeft, bottomRight, Offset(topLeft.x, bottomRight.y), Offset(bottomRight.x, topLeft.y))) {
                drawCircle(Color.Black, 9.dp.toPx(), point)
                drawCircle(accent, 6.5.dp.toPx(), point, style = Stroke(2.5.dp.toPx()))
            }
        }
    }
}

internal enum class CropEdge(val label: Int) {
    Left(R.string.editor_crop_left), Top(R.string.editor_crop_top),
    Right(R.string.editor_crop_right), Bottom(R.string.editor_crop_bottom);

    fun value(recipe: EditRecipe): Float = when (this) {
        Left -> recipe.left
        Top -> recipe.top
        Right -> recipe.right
        Bottom -> recipe.bottom
    }

    fun range(recipe: EditRecipe): ClosedFloatingPointRange<Float> = when (this) {
        Left -> 0f..(recipe.right - .01f).coerceAtLeast(0f)
        Top -> 0f..(recipe.bottom - .01f).coerceAtLeast(0f)
        Right -> (recipe.left + .01f).coerceAtMost(1f)..1f
        Bottom -> (recipe.top + .01f).coerceAtMost(1f)..1f
    }
}

internal fun EditRecipe.withCropEdge(edge: CropEdge, value: Float): EditRecipe {
    val bounded = value.coerceIn(edge.range(this))
    return when (edge) {
        CropEdge.Left -> copy(left = bounded)
        CropEdge.Top -> copy(top = bounded)
        CropEdge.Right -> copy(right = bounded)
        CropEdge.Bottom -> copy(bottom = bounded)
    }
}

@Composable
private fun CropAdjustments(initial: EditRecipe, onDismiss: () -> Unit, onApply: (EditRecipe) -> Unit) {
    var encoded by rememberSaveable { mutableStateOf(initial.toJson()) }
    val crop = remember(encoded) { EditRecipe.fromJson(encoded) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.editor_adjust_crop)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (edge in CropEdge.entries) {
                    val label = stringResource(edge.label)
                    val value = edge.value(crop)
                    val range = edge.range(crop)
                    Text(stringResource(R.string.editor_crop_percent, label, (value * 100).roundToInt()))
                    Slider(value, { encoded = crop.withCropEdge(edge, it).toJson() },
                        enabled = range.start < range.endInclusive, valueRange = range,
                        modifier = Modifier.semantics { contentDescription = label })
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.lib_cancel)) } },
        confirmButton = { TextButton(onClick = { onApply(crop) }) { Text(stringResource(R.string.editor_apply_crop)) } })
}
