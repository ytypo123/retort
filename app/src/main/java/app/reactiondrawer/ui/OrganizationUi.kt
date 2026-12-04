@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package app.reactiondrawer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.reactiondrawer.R
import app.reactiondrawer.data.DrawerCollection
import app.reactiondrawer.data.IndexProgress
import app.reactiondrawer.data.Item
import app.reactiondrawer.data.Library
import app.reactiondrawer.data.OrganizerSuggestions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private data class CollectionPreview(val item: Item?, val total: Int)

@Composable
internal fun CollectionGrid(store: Library, collections: List<DrawerCollection>, revision: Int,
    onOpen: (DrawerCollection) -> Unit, onCreate: () -> Unit) {
    if (collections.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Mark(Glyph.Folder, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.org_no_collections), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.org_collection_help), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = onCreate, shape = MaterialTheme.shapes.small) {
                    Text(stringResource(R.string.org_new_collection))
                }
            }
        }
        return
    }
    LazyVerticalGrid(columns = GridCells.Adaptive(148.dp), contentPadding = PaddingValues(10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(collections, key = { it.id }) { collection ->
            val preview by produceState<CollectionPreview?>(null, collection, revision) {
                value = withContext(Dispatchers.IO) {
                    try {
                        val page = store.searchPage(collectionId = collection.id, limit = 1,
                            sort = collection.search?.sort ?: app.reactiondrawer.data.Sort.ADDED)
                        CollectionPreview(page.items.firstOrNull(), page.total)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                }
            }
            Surface(shape = MaterialTheme.shapes.small, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                onClick = { onOpen(collection) }) {
                Column {
                    val thumbnail = preview?.item
                    if (thumbnail != null) LibraryThumbnail(thumbnail, Modifier.fillMaxWidth().aspectRatio(1.65f))
                    else Box(Modifier.fillMaxWidth().aspectRatio(1.65f), contentAlignment = Alignment.Center) {
                        Mark(Glyph.Folder, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                    }
                    Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(collection.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val mode = stringResource(if (collection.search == null) R.string.org_manual else R.string.org_smart)
                        val total = preview?.total
                        Text(if (total == null) mode else stringResource(R.string.org_collection_summary, mode,
                            pluralStringResource(R.plurals.lib_summary, total, total)),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
internal fun CollectionNameDialog(heading: Int, initial: String = "", onClose: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable(initial) { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onClose, title = { Text(stringResource(heading)) },
        text = {
            OutlinedTextField(name, { name = it.take(100) }, label = { Text(stringResource(R.string.org_collection_name)) },
                modifier = Modifier.fillMaxWidth(), singleLine = true)
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.lib_cancel)) } },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onSave(name.trim()) }) {
            Text(stringResource(R.string.lib_save))
        } })
}

@Composable
internal fun PickCollectionDialog(collections: List<DrawerCollection>, onClose: () -> Unit,
    onNew: () -> Unit, onPick: (Long) -> Unit) {
    AlertDialog(onDismissRequest = onClose, title = { Text(stringResource(R.string.org_add_collection)) },
        text = {
            Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                for (collection in collections.filter { it.search == null }) {
                    ListItem(headlineContent = { Text(collection.name) },
                        leadingContent = { Mark(Glyph.Folder) },
                        modifier = Modifier.clickable { onPick(collection.id) })
                }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.lib_cancel)) } },
        confirmButton = { TextButton(onClick = onNew) { Text(stringResource(R.string.org_new_collection)) } })
}

@Composable
internal fun IndexDialog(progress: IndexProgress?, indexing: Boolean, onClose: () -> Unit, onIndex: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, title = { Text(stringResource(R.string.org_image_text)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.org_index_help))
                if (progress != null) Text(stringResource(R.string.org_index_count, progress.indexed, progress.total))
                if (indexing) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.lib_close)) } },
        confirmButton = { TextButton(onClick = onIndex, enabled = !indexing) { Text(stringResource(R.string.org_index_now)) } })
}

@Composable
internal fun SuggestionsDialog(suggestions: OrganizerSuggestions, onClose: () -> Unit, onDismissSuggestion: () -> Unit,
    onSave: (String?, Set<String>) -> Unit) {
    var description by rememberSaveable(suggestions.description) { mutableStateOf(suggestions.description.orEmpty()) }
    var tags by rememberSaveable(suggestions.tags) { mutableStateOf(suggestions.tags) }
    AlertDialog(onDismissRequest = onClose, title = { Text(stringResource(R.string.org_suggestions)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (suggestions.recognized.isNotBlank()) {
                    Text(stringResource(R.string.org_image_text), style = MaterialTheme.typography.titleSmall)
                    Text(suggestions.recognized, maxLines = 5, overflow = TextOverflow.Ellipsis)
                }
                if (suggestions.description != null) {
                    OutlinedTextField(description, { description = it.take(1500) },
                        label = { Text(stringResource(R.string.lib_description)) }, maxLines = 5)
                }
                if (suggestions.tags.isNotEmpty()) {
                    Text(stringResource(R.string.org_reuse_tags), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (tag in suggestions.tags) FilterChip(tag in tags,
                            { tags = if (tag in tags) tags - tag else tags + tag }, { Text(tag) },
                            shape = MaterialTheme.shapes.extraSmall)
                    }
                }
                TextButton(onClick = onDismissSuggestion) { Text(stringResource(R.string.org_dismiss_suggestions)) }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.lib_cancel)) } },
        confirmButton = { TextButton(onClick = { onSave(description.trim().takeUnless(String::isBlank), tags.toSet()) },
            enabled = description.isNotBlank() || tags.isNotEmpty()) { Text(stringResource(R.string.org_accept_suggestions)) } })
}

@Composable
internal fun SimilarDialog(item: Item, candidate: Item, onClose: () -> Unit, onIgnore: () -> Unit, onGroup: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, title = { Text(stringResource(R.string.org_similar)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (entry in listOf(item, candidate)) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LibraryThumbnail(entry, Modifier.fillMaxWidth().aspectRatio(1f))
                        Text(itemTitle(entry), style = MaterialTheme.typography.titleSmall)
                        val source = entry.sources.firstOrNull()
                        if (source != null) {
                            val label = source.url.ifBlank { source.title }
                            if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.labelSmall,
                                maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                        val file = entry.file
                        val dimensions by produceState<Pair<Int, Int>?>(null, file) {
                            if (file != null) value = withContext(Dispatchers.IO) {
                                runCatching { app.reactiondrawer.media.MediaEditor.inspect(file).let { it.width to it.height } }.getOrNull()
                            }
                        }
                        dimensions?.let { (width, height) -> Text(stringResource(R.string.lib_image_size, width, height)) }
                        Text(stringResource(R.string.org_shared_times, entry.shareCount))
                        Text(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(entry.dateAdded)),
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
                TextButton(onClick = onIgnore) { Text(stringResource(R.string.org_ignore_match)) }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.lib_close)) } },
        confirmButton = { TextButton(onClick = onGroup) { Text(stringResource(R.string.org_group_variants)) } })
}
