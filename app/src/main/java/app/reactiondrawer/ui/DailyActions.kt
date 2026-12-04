package app.reactiondrawer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.reactiondrawer.R
import app.reactiondrawer.data.Item
import app.reactiondrawer.data.Library
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun Modifier.galleryPinch(preferences: DrawerPreferences): Modifier = pointerInput(preferences) {
    awaitEachGesture {
        var resized = false
        do {
            val event = awaitPointerEvent()
            if (preferences.style != GalleryStyle.List && event.changes.count { it.pressed } >= 2) {
                val zoom = event.calculateZoom()
                if (zoom.isFinite() && zoom != 1f) {
                    preferences.resize(preferences.tileSize * zoom)
                    resized = true
                    event.changes.forEach { it.consume() }
                }
            }
        } while (event.changes.any { it.pressed })
        if (resized) preferences.saveSize()
    }
}

@Composable
internal fun DrawerMenu(libraryView: String?, onDismiss: () -> Unit, onNavigate: (DrawerDestination) -> Unit, onLibraryViews: () -> Unit,
    onSettings: () -> Unit, onBackup: () -> Unit) {
    ModalDrawerSheet {
        Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.app_name), Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge)
                    libraryView?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                IconButton(onClick = onDismiss) { Mark(Glyph.Close, stringResource(R.string.lib_close)) }
            }
            HorizontalDivider()
            NavigationDrawerItem(label = { Text(stringResource(R.string.org_library_views)) }, selected = false,
                onClick = onLibraryViews, shape = MaterialTheme.shapes.small)
            DrawerDestination.entries.forEach { destination ->
                NavigationDrawerItem(label = { Text(stringResource(destination.label)) }, selected = false,
                    onClick = { onNavigate(destination) }, shape = MaterialTheme.shapes.small)
            }
            NavigationDrawerItem(label = { Text(stringResource(R.string.lib_backup)) }, selected = false,
                onClick = onBackup, shape = MaterialTheme.shapes.small)
            NavigationDrawerItem(label = { Text(stringResource(R.string.daily_settings)) }, selected = false,
                onClick = onSettings, shape = MaterialTheme.shapes.small)
        }
    }
}

@Composable
internal fun TileActions(item: Item, onShare: () -> Unit, onConvert: () -> Unit, onCollection: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.size(40.dp)) {
            Mark(Glyph.More, stringResource(R.string.lib_options), Modifier.size(17.dp))
        }
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.lib_share)) }, onClick = { expanded = false; onShare() })
            if (item.file != null) DropdownMenuItem(text = { Text(stringResource(R.string.daily_convert)) },
                onClick = { expanded = false; onConvert() })
            DropdownMenuItem(text = { Text(stringResource(R.string.org_add_collection)) }, onClick = { expanded = false; onCollection() })
            item.filenames.firstOrNull()?.let { name ->
                DropdownMenuItem(text = { Text(stringResource(R.string.daily_copy_filename)) },
                    onClick = { expanded = false; copy(context, "Filename", name) })
            }
            item.file?.let { file ->
                DropdownMenuItem(text = { Text(stringResource(R.string.daily_copy_hash)) },
                    onClick = { expanded = false; copy(context, "SHA-256", file.name) })
            }
        }
    }
}

private fun copy(context: Context, label: String, value: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, value))
}

@Composable
internal fun FileInfo(item: Item) {
    val context = LocalContext.current
    Column {
        for (name in item.filenames) {
            TextButton(onClick = { copy(context, "Filename", name) }) {
                Text(stringResource(R.string.daily_filename, name))
            }
        }
        val hash = item.file?.name ?: return@Column
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(stringResource(R.string.daily_hash_value, hash), style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = { copy(context, "SHA-256", hash) }) { Text(stringResource(R.string.daily_copy_hash)) }
    }
}

@Composable
internal fun CollectionRuleDialog(store: Library, collectionId: Long, onClose: () -> Unit, onSave: (String) -> Unit) {
    var tag by remember(collectionId) { mutableStateOf<String?>(null) }
    LaunchedEffect(collectionId) { tag = withContext(Dispatchers.IO) { store.collectionRule(collectionId) } }
    AlertDialog(onDismissRequest = onClose, title = { Text(stringResource(R.string.daily_auto_tag)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.daily_auto_tag_help))
                OutlinedTextField(tag.orEmpty(), { tag = it.take(150) }, enabled = tag != null,
                    label = { Text(stringResource(R.string.lib_type_tag)) }, singleLine = true)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(tag.orEmpty()) }, enabled = tag != null) { Text(stringResource(R.string.lib_save)) } },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.lib_cancel)) } })
}

@Composable
internal fun DuplicatesScreen(store: Library, revision: Int, onNavigation: () -> Unit, onOpen: (Long, Boolean) -> Unit) {
    var hashDialog by rememberSaveable { mutableStateOf(false) }
    var matches by remember(revision) { mutableStateOf(emptyList<Item>()) }
    var offset by remember(revision) { mutableIntStateOf(0) }
    var finished by remember(revision) { mutableStateOf(false) }
    var loading by remember(revision) { mutableStateOf(false) }
    var failed by remember(revision) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun scan() {
        if (loading || finished) return
        loading = true
        scope.launch {
            try {
                val (rows, count) = withContext(Dispatchers.IO) { store.duplicateItems(offset) }
                matches = matches + rows
                offset += count
                finished = count < 40
                failed = false
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { failed = true }
            finally { loading = false }
        }
    }
    LaunchedEffect(revision) { scan() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onNavigation) { Mark(Glyph.Menu, stringResource(R.string.daily_menu)) }
        Text(stringResource(R.string.daily_duplicates), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        TextButton(onClick = { hashDialog = true }) { Text(stringResource(R.string.daily_find_hash)) }
    }
    if (hashDialog) HashLookup(store, revision, { hashDialog = false }) { id ->
        hashDialog = false
        onOpen(id, false)
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
        item {
            Text(stringResource(R.string.daily_duplicates_help), Modifier.padding(bottom = 12.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(matches, key = { it.id }) { item ->
            DuplicateItem(item) { onOpen(item.id, true) }
        }
        item {
            if (finished && matches.isEmpty()) Text(stringResource(R.string.daily_no_duplicates))
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            else if (!finished) TextButton(onClick = ::scan) {
                Text(stringResource(if (failed) R.string.lib_retry else R.string.daily_scan_more))
            }
        }
    }
}


@Composable
private fun HashLookup(store: Library, revision: Int, onClose: () -> Unit, onOpen: (Long) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    val hash = input.trim()
    val valid = remember(hash) { hash.matches(Regex("[0-9a-fA-F]{64}")) }
    val result by produceState<Result<List<Item>>?>(null, hash, revision) {
        value = null
        if (valid) {
            value = withContext(Dispatchers.IO) {
                try { Result.success(store.searchPage(query = "sha256:$hash").items) }
                catch (error: CancellationException) { throw error }
                catch (error: Exception) { Result.failure(error) }
            }
        }
    }
    AlertDialog(onDismissRequest = onClose,
        title = { Text(stringResource(R.string.daily_find_hash)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(input, { input = it.take(128) }, singleLine = true,
                    label = { Text(stringResource(R.string.daily_hash_label)) },
                    supportingText = { Text(stringResource(R.string.daily_hash_help)) })
                if (valid) {
                    val matches = result
                    when {
                        matches == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        matches.isFailure -> Text(stringResource(R.string.lib_read_error))
                        matches.getOrThrow().isEmpty() -> Text(stringResource(R.string.daily_hash_no_match))
                        else -> LazyColumn(Modifier.heightIn(max = 240.dp)) {
                            items(matches.getOrThrow(), key = { it.id }) { item ->
                                DuplicateItem(item) { onOpen(item.id) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.lib_close)) } })
}

@Composable
private fun DuplicateItem(item: Item, open: () -> Unit) {
    val context = LocalContext.current
    Surface(onClick = open, color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            LibraryThumbnail(item, Modifier.size(64.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(itemTitle(item))
                item.file?.let { file ->
                    TextButton(onClick = { copy(context, "SHA-256", file.name) }) {
                        Text(stringResource(R.string.daily_copy_hash))
                    }
                }
            }
        }
    }
}
