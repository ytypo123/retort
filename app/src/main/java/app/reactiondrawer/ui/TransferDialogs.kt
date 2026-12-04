package app.reactiondrawer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.reactiondrawer.R
import app.reactiondrawer.transfer.PreparedTransfer
import app.reactiondrawer.transfer.TransferOptions
import app.reactiondrawer.transfer.TransferFormat

@Composable
internal fun TransferOptionsDialog(count: Int, embedded: TransferFormat?, close: () -> Unit,
    shareImmediately: Boolean = false, create: (TransferOptions, TransferFormat) -> Unit) {
    var tags by rememberSaveable { mutableStateOf(true) }
    var details by rememberSaveable { mutableStateOf(false) }
    var sources by rememberSaveable { mutableStateOf(false) }
    var names by rememberSaveable { mutableStateOf(false) }
    var embed by rememberSaveable { mutableStateOf(false) }
    val format = if (shareImmediately || embed) embedded ?: TransferFormat.ZIP else TransferFormat.ZIP
    val title = when {
        !shareImmediately -> R.string.next_transfer_export
        format == TransferFormat.MP4 -> R.string.next_share_tagged_mp4
        else -> R.string.next_share_tagged_png
    }
    val note = when (format) {
        TransferFormat.MP4 -> R.string.next_transfer_mp4_note
        TransferFormat.PNG -> R.string.next_transfer_png_note
        TransferFormat.ZIP -> R.string.next_transfer_zip_note
    }
    AlertDialog(onDismissRequest = close, title = { Text(stringResource(title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!shareImmediately) Text(pluralStringResource(R.plurals.next_transfer_count, count, count))
                TransferToggle(R.string.next_transfer_tags, tags) { tags = it }
                TransferToggle(R.string.next_transfer_details, details) { details = it }
                TransferToggle(R.string.next_transfer_sources, sources) { sources = it }
                TransferToggle(R.string.next_transfer_names, names) { names = it }
                if (embedded != null && !shareImmediately) {
                    val label = if (embedded == TransferFormat.MP4) R.string.next_transfer_embed_mp4 else R.string.next_transfer_embed
                    TransferToggle(label, embed) { embed = it }
                }
                Text(stringResource(note))
            }
        },
        confirmButton = { TextButton(onClick = { create(TransferOptions(tags, details, sources, names), format) }) {
            Text(stringResource(if (shareImmediately) R.string.editor_share_action else R.string.next_transfer_prepare))
        } },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel_action)) } })
}

@Composable
internal fun ReviewTransferDialog(transfer: PreparedTransfer, waiting: Boolean, close: () -> Unit, confirm: (TransferOptions) -> Unit) {
    val metadata = transfer.items.map { it.metadata }
    val hasTags = metadata.any { it.tags.isNotEmpty() }
    val hasDetails = metadata.any { it.title.isNotBlank() || it.description.isNotBlank() }
    val hasSources = metadata.any { it.sources.isNotEmpty() }
    val hasNames = metadata.any { it.filenames.isNotEmpty() }
    var tags by rememberSaveable { mutableStateOf(hasTags) }
    var details by rememberSaveable { mutableStateOf(hasDetails) }
    var sources by rememberSaveable { mutableStateOf(hasSources) }
    var names by rememberSaveable { mutableStateOf(hasNames) }
    AlertDialog(onDismissRequest = { if (!waiting) close() }, title = { Text(stringResource(R.string.next_transfer_review)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                item {
                    Text(pluralStringResource(R.plurals.next_transfer_count, metadata.size, metadata.size))
                    Text(stringResource(R.string.next_transfer_merge_note))
                    if (hasTags) TransferToggle(R.string.next_transfer_tags, tags) { tags = it }
                    if (hasDetails) TransferToggle(R.string.next_transfer_details, details) { details = it }
                    if (hasSources) TransferToggle(R.string.next_transfer_sources, sources) { sources = it }
                    if (hasNames) TransferToggle(R.string.next_transfer_names, names) { names = it }
                }
                items(metadata) { entry ->
                    val visible = buildList {
                        if (details) addAll(listOf(entry.title, entry.description))
                        if (tags && entry.tags.isNotEmpty()) add(entry.tags.joinToString(", "))
                        if (sources) entry.sources.forEach { addAll(listOf(it.title, it.text, it.url, it.app)) }
                        if (names) addAll(entry.filenames)
                    }.filter(String::isNotBlank)
                    if (visible.isNotEmpty()) {
                        HorizontalDivider(Modifier.padding(vertical = 5.dp))
                        Text(visible.joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = !waiting, onClick = { confirm(TransferOptions(tags, details, sources, names)) }) {
            Text(stringResource(R.string.next_import))
        } },
        dismissButton = { TextButton(enabled = !waiting, onClick = close) { Text(stringResource(R.string.cancel_action)) } })
}

@Composable
private fun TransferToggle(label: Int, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(stringResource(label))
    }
}
