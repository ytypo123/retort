@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package app.reactiondrawer.ui

import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.reactiondrawer.transfer.TransferFormat
import app.reactiondrawer.R
import app.reactiondrawer.data.Item
import app.reactiondrawer.media.MediaEditor
import app.reactiondrawer.media.MediaInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
internal fun itemTitle(item: Item) = item.title.ifBlank {
    stringResource(if (item.file == null && item.sources.any { it.url.isNotBlank() }) R.string.lib_link else R.string.lib_untitled)
}

@Composable
private fun DateText(label: String, date: Long?) {
    val value = if (date == null) stringResource(R.string.lib_never)
        else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(date))
    DetailValue(label, value)
}

@Composable
private fun DetailValue(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1.3f), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
    }
}

@Composable
private fun ReadOnlyTags(label: String, tags: List<String>, automatic: Boolean, onTag: (String) -> Unit) {
    SectionLabel(label)
    if (tags.isEmpty()) Text(stringResource(R.string.lib_no_tags), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        tags.forEach { tag ->
            AssistChip(onClick = { onTag(tag) }, label = { Text(tag, style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace), color = tagColor(tag)) },
                shape = MaterialTheme.shapes.extraSmall, colors = AssistChipDefaults.assistChipColors(
                containerColor = if (automatic) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.surfaceContainerHigh
            ), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant))
        }
    }
}

@Composable
internal fun LibraryDetail(
    item: Item, suggestions: List<String>, busy: Boolean, onBack: () -> Unit, onShare: () -> Unit,
    onEdit: () -> Unit, onAttach: () -> Unit, onReview: () -> Unit, onParent: (Long) -> Unit,
    versions: List<Item>, onConvert: () -> Unit, onTransfer: () -> Unit, onShareTagged: (TransferFormat) -> Unit,
    onCollection: () -> Unit, onRemoveMembership: (() -> Unit)?,
    onSuggestions: (() -> Unit)?, onSimilar: (() -> Unit)?,
    onRemove: () -> Unit, onTag: (String, Boolean) -> Unit, onSave: (String, String, Set<String>) -> Unit
) {
    var editing by rememberSaveable(item.id) { mutableStateOf(false) }
    var removing by rememberSaveable(item.id) { mutableStateOf(false) }
    var full by rememberSaveable(item.id) { mutableStateOf(false) }
    val file = item.file
    val info by produceState<MediaInfo?>(null, item.id, file, file?.lastModified()) {
        value = if (file == null || item.mime?.startsWith("image/") != true) null else withContext(Dispatchers.IO) {
            try { MediaEditor.inspect(file) } catch (_: Exception) { null }
        }
    }
    val title = itemTitle(item)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Mark(Glyph.Back, stringResource(R.string.lib_back)) }
            Text(stringResource(R.string.lib_details), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { editing = true }, enabled = !busy) {
                Mark(Glyph.Edit, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(7.dp))
                Text(stringResource(R.string.lib_edit_details))
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (file != null) {
                val expand = stringResource(R.string.lib_full_view)
                Box(Modifier.fillMaxWidth().height(250.dp).clip(MaterialTheme.shapes.small).border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest).clickable(onClickLabel = expand, role = Role.Button) { full = true }) {
                    MediaPreview(item, Modifier.fillMaxSize())
                    Surface(modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp), shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = .9f)) {
                        Mark(Glyph.Expand, expand, Modifier.padding(6.dp).size(17.dp))
                    }
                }
            }
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onShare, shape = MaterialTheme.shapes.small) { Mark(Glyph.Share, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(7.dp)); Text(stringResource(R.string.lib_share)) }
                if (file != null) {
                    TransferFormat.embedded(item.mime)?.let { format ->
                        OutlinedButton(onClick = { onShareTagged(format) }, enabled = !busy, shape = MaterialTheme.shapes.small) {
                            Text(stringResource(if (format == TransferFormat.MP4) R.string.next_share_tagged_mp4
                                else R.string.next_share_tagged_png))
                        }
                    }
                    OutlinedButton(onClick = onConvert, shape = MaterialTheme.shapes.small) {
                        Text(stringResource(R.string.daily_convert))
                    }
                    if (info?.animated == false) {
                        OutlinedButton(onClick = onEdit, shape = MaterialTheme.shapes.small) { Mark(Glyph.Edit, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(7.dp)); Text(stringResource(R.string.lib_edit_image)) }
                    }
                } else Button(onClick = onAttach, shape = MaterialTheme.shapes.small) { Mark(Glyph.Add, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(7.dp)); Text(stringResource(R.string.lib_attach)) }
                if (item.inbox) OutlinedButton(onClick = onReview, enabled = !busy, shape = MaterialTheme.shapes.small) {
                    Mark(Glyph.Check, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(7.dp)); Text(stringResource(R.string.lib_review))
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onCollection, enabled = !busy, shape = MaterialTheme.shapes.small) {
                    Mark(Glyph.Folder, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.org_add_collection))
                }
                if (file != null) OutlinedButton(onClick = onTransfer, enabled = !busy, shape = MaterialTheme.shapes.small) {
                    Text(stringResource(R.string.next_transfer_export))
                }
                onRemoveMembership?.let { action ->
                    TextButton(onClick = action, enabled = !busy) { Text(stringResource(R.string.org_remove_members)) }
                }
                onSuggestions?.let { action ->
                    OutlinedButton(onClick = action, enabled = !busy, shape = MaterialTheme.shapes.small) {
                        Text(stringResource(R.string.org_suggestions))
                    }
                }
                onSimilar?.let { action ->
                    OutlinedButton(onClick = action, enabled = !busy, shape = MaterialTheme.shapes.small) {
                        Text(stringResource(R.string.org_similar))
                    }
                }
            }
            if (versions.isNotEmpty()) {
                SectionLabel(stringResource(R.string.daily_versions))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (version in versions) {
                        Surface(onClick = { onParent(version.id) }, shape = MaterialTheme.shapes.small) {
                            Column(Modifier.width(112.dp).padding(5.dp)) {
                                LibraryThumbnail(version, Modifier.fillMaxWidth().height(72.dp))
                                Text(itemTitle(version), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                Text(stringResource(if (version.parentId == null) R.string.editor_original else R.string.lib_remix),
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (item.description.isBlank()) TextButton(onClick = { editing = true }) { Text(stringResource(R.string.lib_no_desc)) }
            else {
                SectionLabel(stringResource(R.string.lib_description))
                SelectionContainer { Text(item.description, style = MaterialTheme.typography.bodyLarge) }
            }
            ReadOnlyTags(stringResource(R.string.lib_manual_tags), item.tags, false) { onTag(it, false) }
            if (item.automaticTags.isNotEmpty()) ReadOnlyTags(stringResource(R.string.lib_automatic_tags), item.automaticTags, true) { onTag(it, true) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SectionLabel(stringResource(R.string.lib_activity))
            Column {
                DateText(stringResource(R.string.lib_recent), item.dateAdded)
                DateText(stringResource(R.string.lib_last_shared), item.lastShared)
                DetailValue(stringResource(R.string.lib_share_count), item.shareCount.toString())
            }
            if (file != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SectionLabel(stringResource(R.string.lib_file_info))
                Column {
                    item.mime?.let { DetailValue(stringResource(R.string.lib_format), it) }
                    info?.let { DetailValue(stringResource(R.string.lib_dimensions), stringResource(R.string.lib_image_size, it.width, it.height)) }
                    DetailValue(stringResource(R.string.lib_file_size), Formatter.formatFileSize(LocalContext.current, file.length()))
                    FileInfo(item)
                }
            }
            if (item.sources.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SectionLabel(stringResource(R.string.lib_sources))
                item.sources.forEach { source ->
                    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                        SelectionContainer {
                            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (source.title.isNotBlank()) Text(source.title, style = MaterialTheme.typography.titleSmall)
                                if (source.text.isNotBlank()) Text(source.text, style = MaterialTheme.typography.bodyMedium)
                                if (source.url.isNotBlank()) Text(source.url, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                                if (source.app.isNotBlank()) Text(source.app, style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            TextButton(onClick = { removing = true }, enabled = !busy,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Text(stringResource(R.string.lib_remove_item))
            }
        }
    }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false }, title = { Text(stringResource(R.string.lib_remove_title)) },
        text = { Text(if (item.remixCount == 0) stringResource(R.string.lib_remove_message, title)
            else stringResource(R.string.daily_delete_original, title)) },
        dismissButton = { TextButton(onClick = { removing = false }) { Text(stringResource(R.string.lib_cancel)) } },
        confirmButton = { TextButton(onClick = { removing = false; onRemove() },
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
            Text(stringResource(R.string.lib_remove_item))
        } }
    )
    if (editing) EditDetails(item, suggestions, onClose = { editing = false }) { name, description, tags ->
        onSave(name, description, tags); editing = false
    }
    if (full && file != null) FullMedia(item) { full = false }
}

@Composable
private fun EditDetails(item: Item, suggestions: List<String>, onClose: () -> Unit, onSave: (String, String, Set<String>) -> Unit) {
    var title by rememberSaveable { mutableStateOf(item.title) }
    var description by rememberSaveable { mutableStateOf(item.description) }
    var tags by rememberSaveable { mutableStateOf(item.tags) }
    var draft by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose, title = { Text(stringResource(R.string.lib_edit_details)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.lib_title)) })
                OutlinedTextField(description, { description = it }, Modifier.fillMaxWidth(), minLines = 3, maxLines = 8, label = { Text(stringResource(R.string.lib_description)) })
                TagEntry(stringResource(R.string.lib_manual_tags), tags, draft, suggestions, { tags = it }, { draft = it })
            }
        },
        confirmButton = { TextButton(onClick = { onSave(title.trim(), description, tags.plusTag(draft).toSet()) }) { Text(stringResource(R.string.lib_save)) } },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.lib_cancel)) } }
    )
}
