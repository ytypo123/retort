package app.reactiondrawer.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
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
            EditorPreview(preview, stringResource(R.string.editor_source_preview),
                busy = !loadError && preview == null && recipe != null, info = metadata)
            if (recipe == null || loadError) {
                Text(stringResource(if (recipe == null) R.string.editor_invalid_recipe else R.string.editor_unavailable),
                    color = MaterialTheme.colorScheme.error)
            } else if (base != null) {
                val decoded = base!!
                EditorChoices {
                    EditorChoice(!captionMode, { captionMode = false }, { Text(stringResource(R.string.editor_crop)) }, enabled = !saving)
                    EditorChoice(captionMode, { captionMode = true }, { Text(stringResource(R.string.editor_caption)) }, enabled = !saving)
                    OutlinedButton({ change(recipe.copy(turns = (recipe.turns + 1) % 4)) }, enabled = !saving,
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
                    CropRange(stringResource(R.string.editor_horizontal), recipe.left, recipe.right, !saving) {
                        change(recipe.copy(left = it.start, right = it.endInclusive))
                    }
                    CropRange(stringResource(R.string.editor_vertical), recipe.top, recipe.bottom, !saving) {
                        change(recipe.copy(top = it.start, bottom = it.endInclusive))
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CropRange(label: String, start: Float, end: Float, enabled: Boolean,
    onChange: (ClosedFloatingPointRange<Float>) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.editor_crop_range, (start * 100).roundToInt(), (end * 100).roundToInt()),
                style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.primary)
        }
        RangeSlider(value = start..end, onValueChange = {
            if (it.endInclusive - it.start >= .01f) onChange(it)
        }, enabled = enabled, modifier = Modifier.semantics { contentDescription = label })
    }
}
