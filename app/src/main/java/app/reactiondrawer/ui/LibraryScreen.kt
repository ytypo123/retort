@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package app.reactiondrawer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.reactiondrawer.R
import app.reactiondrawer.data.Item
import app.reactiondrawer.data.Library
import app.reactiondrawer.data.Sort
import app.reactiondrawer.data.TagDomain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LibraryScreen(
    store: Library, refreshKey: Int, onImport: () -> Unit, onBackup: () -> Unit,
    onShare: (Long) -> Unit, onEdit: (Long) -> Unit, onAttach: (Long) -> Unit,
    redirect: Pair<Long, Long>? = null
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    var inbox by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableStateOf(Sort.ADDED) }
    var domain by rememberSaveable { mutableStateOf(TagDomain.BOTH) }
    var include by rememberSaveable { mutableStateOf(listOf<String>()) }
    var exclude by rememberSaveable { mutableStateOf(listOf<String>()) }
    var history by rememberSaveable { mutableStateOf(listOf<Long>()) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selectedIds by rememberSaveable { mutableStateOf(listOf<Long>()) }
    var filters by rememberSaveable { mutableStateOf(false) }
    var batch by rememberSaveable { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var mutating by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val grid = rememberLazyGridState()
    val detailId = history.lastOrNull()

    var retry by remember { mutableIntStateOf(0) }
    val browseQuery = remember(query, include, exclude, inbox, sort, domain) {
        BrowseQuery(query, include.toSet(), exclude.toSet(), inbox, sort, domain)
    }
    val results by rememberBrowseResults(store, browseQuery, revision, refreshKey, grid, detailId == null, retry)
    val items = results.items
    var detail by remember(detailId) { mutableStateOf<Item?>(null) }
    var detailLoading by remember(detailId) { mutableStateOf(true) }
    var detailFailed by remember(detailId) { mutableStateOf(false) }
    var manualTags by remember { mutableStateOf(listOf<String>()) }
    var autoTags by remember { mutableStateOf(listOf<String>()) }

    fun endSelection() { selecting = false; selectedIds = emptyList() }
    fun toggle(id: Long) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }
    fun resetSearch() {
        query = ""; include = emptyList(); exclude = emptyList(); domain = TagDomain.BOTH; sort = Sort.ADDED
    }
    fun mutate(success: Int, clearSelection: Boolean = false, after: () -> Unit = {}, operation: () -> Unit) {
        if (mutating) return
        mutating = true
        scope.launch {
            val message = try {
                withContext(Dispatchers.IO) { operation() }
                if (clearSelection) endSelection()
                after()
                revision++
                success
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { revision++; R.string.lib_write_error }
            finally { mutating = false }
            snack.currentSnackbarData?.dismiss()
            snack.showSnackbar(context.getString(message))
        }
    }

    LaunchedEffect(redirect) {
        if (redirect != null && redirect.first in history) {
            history = history.map { if (it == redirect.first) redirect.second else it }.distinct()
        }
    }
    if (filters || batch || detailId != null) LaunchedEffect(store, refreshKey, revision) {
        try {
            val (a, b) = withContext(Dispatchers.IO) { store.tags() to store.tags(TagDomain.AUTOMATIC) }
            manualTags = a; autoTags = b
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { manualTags = emptyList(); autoTags = emptyList() }
    }
    LaunchedEffect(store, refreshKey, revision, detailId) {
        if (detailId != null) {
            detailFailed = false
            try {
                detail = withContext(Dispatchers.IO) { store.get(detailId) }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { detailFailed = true }
            finally { detailLoading = false }
        }
    }
    BackHandler(enabled = detailId != null || selecting) {
        if (detailId != null) history = history.dropLast(1) else endSelection()
    }

    val filtered = query.isNotBlank() || include.isNotEmpty() || exclude.isNotEmpty() || domain != TagDomain.BOTH
    val hasOptions = sort != Sort.ADDED || include.isNotEmpty() || exclude.isNotEmpty() || domain != TagDomain.BOTH
    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            if (detailId == null && !selecting) {
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).navigationBarsPadding()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row {
                        for ((isInbox, icon, label) in listOf(
                            Triple(false, Glyph.Drawer, R.string.lib_library), Triple(true, Glyph.Inbox, R.string.lib_inbox)
                        )) {
                            val active = inbox == isInbox
                            Box(Modifier.weight(1f).height(52.dp).selectable(
                                selected = active, role = Role.Tab, onClick = {
                                    inbox = isInbox
                                    focus.clearFocus()
                                    scope.launch { grid.scrollToItem(0) }
                                }
                            )) {
                                if (active) Spacer(Modifier.fillMaxWidth().height(2.dp).background(MaterialTheme.colorScheme.primary))
                                val color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Mark(icon, modifier = Modifier.size(19.dp), tint = color)
                                    Text(stringResource(label), color = color, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (detailLoading && detailId != null) {
                IconButton(onClick = { history = history.dropLast(1) }) { Mark(Glyph.Back, stringResource(R.string.lib_back)) }
                LoadingPanel()
            } else if (detailId != null) {
                val current = detail
                if (current == null || detailFailed) {
                    IconButton(onClick = { history = history.dropLast(1) }) { Mark(Glyph.Back, stringResource(R.string.lib_back)) }
                    EmptyPanel(Glyph.Drawer, stringResource(if (detailFailed) R.string.lib_read_error else R.string.lib_missing),
                        null, stringResource(if (detailFailed) R.string.lib_retry else R.string.lib_back_to_library)) {
                        if (detailFailed) revision++ else history = emptyList()
                    }
                } else key(current.id) {
                    LibraryDetail(current, manualTags, mutating,
                        onBack = { history = history.dropLast(1) }, onShare = { onShare(current.id) },
                        onEdit = { onEdit(current.id) }, onAttach = { onAttach(current.id) },
                        onReview = { mutate(R.string.lib_reviewed) { store.review(setOf(current.id)) } },
                        onParent = { history = history + it },
                        onRemove = { mutate(R.string.lib_removed, after = { history = emptyList() }) { store.remove(current.id, expectedRemixCount = current.remixCount) } },
                        onTag = { tag, automatic ->
                            history = emptyList(); endSelection(); query = ""; include = listOf(tag); exclude = emptyList()
                            domain = if (automatic) TagDomain.AUTOMATIC else TagDomain.MANUAL
                            inbox = false; scope.launch { grid.scrollToItem(0) }
                        },
                        onSave = { title, desc, tags -> mutate(R.string.lib_saved) { store.update(current.id, title, desc, tags) } }
                    )
                }
            } else {
                if (selecting) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = ::endSelection) { Mark(Glyph.Close, stringResource(R.string.lib_cancel)) }
                        Text(pluralStringResource(R.plurals.lib_selected, selectedIds.size, selectedIds.size), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        IconButton(onClick = { batch = true }, enabled = selectedIds.isNotEmpty() && !mutating) { Mark(Glyph.Tag, stringResource(R.string.lib_batch_tag)) }
                        IconButton(onClick = {
                            val ids = selectedIds.toSet()
                            mutate(R.string.lib_reviewed, true) { store.review(ids) }
                        }, enabled = selectedIds.isNotEmpty() && !mutating) { Mark(Glyph.Check, stringResource(R.string.lib_review)) }
                    }
                } else {
                    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(start = 13.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Mark(Glyph.Drawer, modifier = Modifier.size(23.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.app_name), Modifier.weight(1f).padding(start = 9.dp),
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        IconButton(onClick = onImport) { Mark(Glyph.Add, stringResource(R.string.lib_import_media)) }
                        Box {
                            IconButton(onClick = { more = true }) { Mark(Glyph.More, stringResource(R.string.lib_options)) }
                            DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.lib_select)) }, enabled = items.isNotEmpty(), onClick = { more = false; selecting = true })
                                DropdownMenuItem(text = { Text(stringResource(R.string.lib_backup)) }, onClick = { more = false; onBackup() })
                            }
                        }
                    }
                    SearchBarRow(query, focus, hasOptions, onQuery = { query = it; scope.launch { grid.scrollToItem(0) } }, onFilters = { filters = true })
                }
                if (results.loading && items.isEmpty()) LoadingPanel()
                else if (results.failed && items.isEmpty()) EmptyPanel(Glyph.Drawer, stringResource(R.string.lib_read_error), null, stringResource(R.string.lib_retry)) { retry++ }
                else {
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(pluralStringResource(R.plurals.lib_summary, results.total, results.total),
                            modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val filterAction = stringResource(R.string.lib_filters)
                        Row(Modifier.clip(MaterialTheme.shapes.extraSmall)
                            .clickable(enabled = !selecting, role = Role.Button, onClickLabel = filterAction) { filters = true }
                            .heightIn(min = 36.dp).padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(sortLabel(sort), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Mark(Glyph.Down, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (hasOptions && !selecting) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (sort != Sort.ADDED) ActiveFilter(sortLabel(sort)) { sort = Sort.ADDED }
                            if (domain != TagDomain.BOTH) ActiveFilter(domainLabel(domain)) { domain = TagDomain.BOTH }
                            include.forEach { tag -> ActiveFilter(stringResource(R.string.lib_included_tag, tag)) { include = include - tag } }
                            exclude.forEach { tag -> ActiveFilter(stringResource(R.string.lib_excluded_tag, tag)) { exclude = exclude - tag } }
                        }
                    }
                    if (items.isEmpty()) {
                        when {
                            filtered -> EmptyPanel(Glyph.Search, stringResource(R.string.lib_empty_search), stringResource(R.string.lib_empty_search_body),
                                stringResource(R.string.lib_search_off), ::resetSearch)
                            inbox -> EmptyPanel(Glyph.Inbox, stringResource(R.string.lib_empty_inbox), stringResource(R.string.lib_empty_inbox_body),
                                stringResource(R.string.lib_import_media), onImport)
                            else -> EmptyPanel(Glyph.Drawer, stringResource(R.string.lib_empty), stringResource(R.string.lib_empty_body),
                                stringResource(R.string.lib_import_media), onImport)
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(98.dp), state = grid,
                            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 0.dp, bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(items, key = { it.id }) { row ->
                                LibraryTile(row, selecting, row.id in selectedIds,
                                    onClick = { focus.clearFocus(); if (selecting) toggle(row.id) else history = listOf(row.id) },
                                    onHold = { focus.clearFocus(); selecting = true; toggle(row.id) })
                            }
                            if (results.failed || results.loading) item(span = { GridItemSpan(maxLineSpan) }) {
                                Box(Modifier.fillMaxWidth().padding(6.dp), contentAlignment = Alignment.Center) {
                                    if (results.failed) TextButton(onClick = { retry++ }) { Text(stringResource(R.string.lib_retry)) }
                                    else CircularProgressIndicator(Modifier.size(22.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (filters) FiltersDialog(sort, domain, include, exclude, manualTags, autoTags, onClose = { filters = false }) { s, d, inc, exc ->
        sort = s; domain = d; include = inc; exclude = exc; filters = false; scope.launch { grid.scrollToItem(0) }
    }
    if (batch) BatchTagDialog(manualTags, onClose = { batch = false }) { tags ->
        val ids = selectedIds.toSet()
        batch = false; mutate(R.string.lib_tagged, true) { store.addTags(ids, tags) }
    }
}

@Composable
private fun ActiveFilter(text: String, onClear: () -> Unit) {
    InputChip(selected = true, onClick = onClear, label = { Text(text) }, trailingIcon = { Mark(Glyph.Close, stringResource(R.string.lib_clear), Modifier.size(14.dp)) })
}

@Composable
private fun LoadingPanel() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
private fun SearchBarRow(query: String, focus: FocusManager, active: Boolean, onQuery: (String) -> Unit, onFilters: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val hint = stringResource(R.string.lib_search)
            BasicTextField(
                query, onQuery, modifier = Modifier.weight(1f).height(46.dp).semantics { contentDescription = hint },
                singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                decorationBox = { field ->
                    Row(Modifier.fillMaxSize().padding(vertical = 3.dp).clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.background).border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
                        .padding(start = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Mark(Glyph.Search, modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Box(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                            if (query.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            field()
                        }
                        if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) {
                            Mark(Glyph.Close, stringResource(R.string.lib_clear_search), Modifier.size(16.dp))
                        }
                    }
                }
            )
            IconButton(onClick = { focus.clearFocus(); onFilters() }) {
                Mark(Glyph.Filter, stringResource(R.string.lib_filters), Modifier.size(21.dp),
                    tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun LibraryTile(item: Item, selecting: Boolean, checked: Boolean, onClick: () -> Unit, onHold: () -> Unit) {
    val title = itemTitle(item)
    val action = stringResource(if (!selecting) R.string.lib_open_details else if (checked) R.string.lib_unselect else R.string.lib_choose, title)
    val selectAction = stringResource(R.string.lib_choose, title)
    val shape = RoundedCornerShape(3.dp)
    val frame = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Column(Modifier.fillMaxWidth().clip(shape).background(
        if (checked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
    ).border(if (checked) 2.dp else 1.dp, frame, shape).semantics { if (selecting) selected = checked }
        .combinedClickable(onClickLabel = action, role = Role.Button, onLongClickLabel = selectAction,
            onLongClick = onHold, onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.08f).padding(1.dp)) {
            LibraryThumbnail(item, Modifier.fillMaxSize())
            if (selecting) {
                Surface(Modifier.align(Alignment.TopEnd).padding(4.dp).size(21.dp), shape = RoundedCornerShape(2.dp),
                    color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, frame)) {
                    if (checked) Mark(Glyph.Check, modifier = Modifier.padding(3.dp), tint = MaterialTheme.colorScheme.onPrimary)
                }
            } else if (item.parentId != null) {
                Surface(Modifier.align(Alignment.BottomStart).padding(3.dp), shape = RoundedCornerShape(2.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer) {
                    Text(stringResource(R.string.lib_remix), Modifier.padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
                }
            }
        }
        Column(Modifier.padding(start = 6.dp, end = 5.dp, top = 2.dp, bottom = 5.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val firstTag = item.tags.firstOrNull()
            val format = item.mime?.substringAfter('/')?.uppercase(java.util.Locale.ROOT)
            val fallback = if (item.file == null) stringResource(R.string.lib_link) else stringResource(R.string.lib_file)
            Text(firstTag ?: format ?: fallback, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = if (firstTag != null) tagColor(firstTag) else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun EmptyPanel(icon: Glyph, title: String, body: String?, action: String, onAction: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(horizontal = 28.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.widthIn(max = 340.dp)) {
            Mark(icon, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (body != null) Text(body, style = MaterialTheme.typography.bodySmall,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onAction, shape = MaterialTheme.shapes.small) { Text(action) }
        }
    }
}
