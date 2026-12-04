@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package app.reactiondrawer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.reactiondrawer.transfer.TransferFormat
import app.reactiondrawer.R
import app.reactiondrawer.data.Item
import app.reactiondrawer.data.Library
import app.reactiondrawer.data.DrawerCollection
import app.reactiondrawer.data.EXAMPLE_LIBRARY_TAG
import app.reactiondrawer.data.IndexProgress
import app.reactiondrawer.data.OrganizerSuggestions
import app.reactiondrawer.data.SavedSearch
import app.reactiondrawer.data.Sort
import app.reactiondrawer.data.TagDomain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LibraryScreen(
    store: Library, refreshKey: Int, onImport: () -> Unit, onBackup: () -> Unit,
    onDownloadExample: () -> Unit, onImportExample: () -> Unit,
    onShare: (Long) -> Unit, onEdit: (Long) -> Unit, onAttach: (Long) -> Unit,
    redirect: Pair<Long, Long>? = null, indexProgress: IndexProgress? = null,
    indexing: Boolean = false, onIndex: () -> Unit = {},
    preferences: DrawerPreferences, onSettings: () -> Unit, onConvert: (Long) -> Unit, onTransfer: (List<Long>) -> Unit,
    onShareTagged: (Long, TransferFormat) -> Unit,
    openRemixId: Long = 0L, onRemixOpened: () -> Unit = {}
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    var inbox by rememberSaveable { mutableStateOf(preferences.initialPage() == DrawerDestination.Inbox) }
    var duplicates by rememberSaveable { mutableStateOf(preferences.initialPage() == DrawerDestination.Duplicates) }
    var navigation by rememberSaveable { mutableStateOf(false) }
    var libraryViews by rememberSaveable { mutableStateOf(false) }
    var exampleView by rememberSaveable { mutableStateOf(false) }
    var viewOptions by rememberSaveable { mutableStateOf(false) }
    var deleteBatch by rememberSaveable { mutableStateOf(false) }
    var collectionTab by rememberSaveable { mutableStateOf(preferences.initialPage() == DrawerDestination.Collections) }
    var collectionId by rememberSaveable { mutableStateOf<Long?>(null) }
    var imageText by rememberSaveable { mutableStateOf(true) }
    var collectionDialog by rememberSaveable { mutableStateOf<String?>(null) }
    var memberTargets by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    var indexDialog by rememberSaveable { mutableStateOf(false) }
    var suggestionsOpen by rememberSaveable { mutableStateOf(false) }
    var reviewingSimilar by rememberSaveable { mutableStateOf(false) }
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
    var collections by remember { mutableStateOf<List<DrawerCollection>>(emptyList()) }
    var collectionsFailed by remember { mutableStateOf(false) }
    var collectionsReady by remember { mutableStateOf(false) }
    val activeCollection = collections.firstOrNull { it.id == collectionId }
    val listingCollections = collectionTab && collectionId == null
    val browseQuery = remember(query, include, exclude, inbox, sort, domain, imageText, collectionId, exampleView) {
        BrowseQuery(query, include.toSet(), exclude.toSet(), inbox, sort, domain, imageText, collectionId, exampleView)
    }
    val results by rememberBrowseResults(store, browseQuery, revision, refreshKey, grid,
        detailId == null && !listingCollections && !duplicates, retry)
    val items = results.items
    var detail by remember(detailId) { mutableStateOf<Item?>(null) }
    var suggested by remember(detailId) { mutableStateOf<OrganizerSuggestions?>(null) }
    var similar by remember(detailId) { mutableStateOf<List<Item>>(emptyList()) }
    var versions by remember(detailId) { mutableStateOf<List<Item>>(emptyList()) }
    var detailLoading by remember(detailId) { mutableStateOf(true) }
    var detailFailed by remember(detailId) { mutableStateOf(false) }
    var manualTags by remember { mutableStateOf(listOf<String>()) }
    var autoTags by remember { mutableStateOf(listOf<String>()) }

    fun endSelection() { selecting = false; selectedIds = emptyList(); more = false }
    fun toggle(id: Long) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }
    fun resetSearch() {
        query = ""; include = emptyList(); exclude = emptyList(); domain = TagDomain.BOTH; sort = activeCollection?.search?.sort ?: Sort.ADDED; imageText = true
    }
    fun navigate(destination: DrawerDestination) {
        resetSearch()
        endSelection()
        collectionId = null
        exampleView = false
        sort = Sort.ADDED
        history = emptyList()
        inbox = destination == DrawerDestination.Inbox
        collectionTab = destination == DrawerDestination.Collections
        duplicates = destination == DrawerDestination.Duplicates
        navigation = false
        preferences.rememberPage(destination)
        focus.clearFocus()
        scope.launch { grid.scrollToItem(0) }
    }
    LaunchedEffect(openRemixId) {
        if (openRemixId != 0L) {
            if (history.lastOrNull() != openRemixId) history = history + openRemixId
            onRemixOpened()
        }
    }

    fun openCollection(collection: DrawerCollection) {
        endSelection()
        resetSearch()
        collectionId = collection.id
        sort = collection.search?.sort ?: Sort.ADDED
        focus.clearFocus()
        scope.launch { grid.scrollToItem(0) }
    }
    fun openLibraryView(collection: DrawerCollection? = null, examples: Boolean = false) {
        libraryViews = false
        navigate(DrawerDestination.Library)
        exampleView = examples
        collectionId = collection?.id
        sort = collection?.search?.sort ?: Sort.ADDED
    }
    fun chooseCollection(ids: List<Long>) { memberTargets = ids; collectionDialog = "pick" }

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

    LaunchedEffect(store, refreshKey, revision) {
        try {
            collections = withContext(Dispatchers.IO) { store.collections() }
            collectionsFailed = false
            if (collectionId != null && collections.none { it.id == collectionId }) collectionId = null
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { collectionsFailed = true }
        finally { collectionsReady = true }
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
                val (found, suggestions, matches) = withContext(Dispatchers.IO) {
                    val row = store.get(detailId)
                    Triple(row, row?.let(store::suggestions), row?.let { store.similarItems(it) }.orEmpty())
                }
                detail = found
                suggested = suggestions
                similar = matches
                versions = if (found == null) emptyList() else withContext(Dispatchers.IO) { store.versions(found) }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { detailFailed = true }
            finally { detailLoading = false }
        }
    }
    BackHandler(enabled = detailId != null || selecting || collectionId != null || exampleView) {
        when {
            detailId != null -> history = history.dropLast(1)
            selecting -> endSelection()
            collectionTab -> { resetSearch(); collectionId = null }
            else -> navigate(DrawerDestination.Library)
        }
    }

    val filtered = query.isNotBlank() || include.isNotEmpty() || exclude.isNotEmpty() || domain != TagDomain.BOTH || !imageText
    val hasOptions = sort != Sort.ADDED || include.isNotEmpty() || exclude.isNotEmpty() || domain != TagDomain.BOTH || !imageText
    val inLibrary = !inbox && !duplicates && !collectionTab
    val allMediaSelected = inLibrary && !exampleView && collectionId == null
    val scopedLibraryView = inLibrary && !allMediaSelected
    val libraryViewName = when {
        allMediaSelected -> stringResource(R.string.org_all_media_view)
        exampleView -> stringResource(R.string.org_example_view)
        inLibrary -> activeCollection?.name
        else -> null
    }
    val drawer = rememberDrawerState(DrawerValue.Closed) { value ->
        if (value == DrawerValue.Closed) navigation = false
        true
    }
    LaunchedEffect(navigation) { if (navigation) drawer.open() else drawer.close() }
    BackHandler(enabled = navigation) { navigation = false }
    ModalNavigationDrawer(drawerState = drawer, gesturesEnabled = navigation, drawerContent = {
        DrawerMenu(libraryViewName, { navigation = false }, ::navigate,
            onLibraryViews = { navigation = false; libraryViews = true },
            onSettings = { navigation = false; onSettings() }, onBackup = { navigation = false; onBackup() })
    }) {
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snack) },
            bottomBar = {
                if (detailId == null && !selecting) {
                    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).navigationBarsPadding()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row {
                            val destinations = listOf(DrawerDestination.Library, DrawerDestination.Inbox, DrawerDestination.Collections)
                                .filter { it != DrawerDestination.Inbox || preferences.showInbox || inbox }
                            for (destination in destinations) {
                                val active = !duplicates && destination == when {
                                    collectionTab -> DrawerDestination.Collections
                                    inbox -> DrawerDestination.Inbox
                                    else -> DrawerDestination.Library
                                }
                                val icon = when (destination) {
                                    DrawerDestination.Library -> Glyph.Drawer
                                    DrawerDestination.Inbox -> Glyph.Inbox
                                    else -> Glyph.Folder
                                }
                                Box(Modifier.weight(1f).height(52.dp).selectable(
                                    selected = active, role = Role.Tab, onClick = {
                                        navigate(destination)
                                    }
                                )) {
                                    if (active) Spacer(Modifier.fillMaxWidth().height(2.dp).background(MaterialTheme.colorScheme.primary))
                                    val color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Mark(icon, modifier = Modifier.size(19.dp), tint = color)
                                        Text(stringResource(destination.label), color = color, style = MaterialTheme.typography.labelLarge)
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
                            versions = versions, onParent = { id -> history = history + id },
                            onConvert = { onConvert(current.id) }, onTransfer = { onTransfer(listOf(current.id)) },
                            onShareTagged = { onShareTagged(current.id, it) },
                            onCollection = { chooseCollection(listOf(current.id)) },
                            onRemoveMembership = activeCollection?.takeIf { it.search == null }?.let { collection ->
                                { mutate(R.string.org_members_removed, after = { history = emptyList() }) {
                                    store.changeMembers(collection.id, setOf(current.id), add = false)
                                } }
                            },
                            onSuggestions = if (suggested != null) ({ suggestionsOpen = true }) else null,
                            onSimilar = if (similar.isNotEmpty()) ({ reviewingSimilar = true }) else null,
                            onRemove = { mutate(R.string.lib_removed, after = { history = emptyList() }) { store.remove(current.id, expectedRemixCount = current.remixCount) } },
                            onTag = { tag, automatic ->
                                history = emptyList(); endSelection(); query = ""; include = listOf(tag); exclude = emptyList()
                                domain = if (automatic) TagDomain.AUTOMATIC else TagDomain.MANUAL
                                if (collectionTab) collectionId = null
                                inbox = false; collectionTab = false; duplicates = false
                                scope.launch { grid.scrollToItem(0) }
                            },
                            onSave = { title, desc, tags -> mutate(R.string.lib_saved) { store.update(current.id, title, desc, tags) } }
                        )
                    }
                } else if (duplicates) {
                    DuplicatesScreen(store, revision + refreshKey, onNavigation = { navigation = true },
                        onOpen = { id, similar -> history = listOf(id); reviewingSimilar = similar })
                } else if (listingCollections) {
                    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { navigation = true }) { Mark(Glyph.Menu, stringResource(R.string.daily_menu)) }
                        Text(stringResource(R.string.org_collections), Modifier.weight(1f).padding(start = 8.dp),
                            style = MaterialTheme.typography.titleLarge)
                        IconButton(onClick = { collectionDialog = "manual" }) {
                            Mark(Glyph.Add, stringResource(R.string.org_new_collection))
                        }
                    }
                    when {
                        !collectionsReady -> LoadingPanel()
                        collectionsFailed -> EmptyPanel(Glyph.Folder, stringResource(R.string.lib_read_error), null,
                            stringResource(R.string.lib_retry)) { revision++ }
                        else -> CollectionGrid(store, collections, revision + refreshKey, ::openCollection) { collectionDialog = "manual" }
                    }
                } else {
                    if (selecting) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = ::endSelection) { Mark(Glyph.Close, stringResource(R.string.lib_cancel)) }
                            Text(pluralStringResource(R.plurals.lib_selected, selectedIds.size, selectedIds.size), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            IconButton(onClick = { chooseCollection(selectedIds) }, enabled = selectedIds.isNotEmpty() && !mutating) {
                                Mark(Glyph.Folder, stringResource(R.string.org_add_collection))
                            }
                            if (activeCollection?.search == null && activeCollection != null) {
                                IconButton(onClick = {
                                    val ids = selectedIds.toSet()
                                    mutate(R.string.org_members_removed, true) { store.changeMembers(activeCollection.id, ids, add = false) }
                                }, enabled = selectedIds.isNotEmpty() && !mutating) {
                                    Mark(Glyph.Close, stringResource(R.string.org_remove_members))
                                }
                            }
                            IconButton(onClick = { onTransfer(selectedIds) }, enabled = selectedIds.isNotEmpty() && !mutating) {
                                Mark(Glyph.Share, stringResource(R.string.next_transfer_export))
                            }
                            IconButton(onClick = { batch = true }, enabled = selectedIds.isNotEmpty() && !mutating) {
                                Mark(Glyph.Tag, stringResource(R.string.lib_batch_tag))
                            }
                            Box {
                                IconButton(onClick = { more = true }, enabled = selectedIds.isNotEmpty() && !mutating) {
                                    Mark(Glyph.More, stringResource(R.string.lib_options))
                                }
                                DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.daily_bulk_delete)) },
                                        onClick = { more = false; deleteBatch = true })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.lib_review)) }, onClick = {
                                        more = false
                                        val ids = selectedIds.toSet()
                                        mutate(R.string.lib_reviewed, true) { store.review(ids) }
                                    })
                                }
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(start = 13.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (!collectionTab || collectionId == null) {
                                IconButton(onClick = { navigation = true }) { Mark(Glyph.Menu, stringResource(R.string.daily_menu)) }
                            } else {
                                IconButton(onClick = { resetSearch(); collectionId = null }) {
                                    Mark(Glyph.Back, stringResource(R.string.org_back_collections))
                                }
                            }
                            Text(activeCollection?.name ?: stringResource(if (exampleView) R.string.org_example_view else R.string.app_name),
                                Modifier.weight(1f).padding(start = 9.dp).semantics { heading() },
                                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = onImport) { Mark(Glyph.Add, stringResource(R.string.lib_import_media)) }
                            Box {
                                IconButton(onClick = { more = true }) { Mark(Glyph.More, stringResource(R.string.lib_options)) }
                                DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.daily_view_options)) },
                                        onClick = { more = false; viewOptions = true })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.lib_select)) }, enabled = items.isNotEmpty(), onClick = { more = false; selecting = true })
                                    if (collectionId == null && !exampleView) {
                                        DropdownMenuItem(text = { Text(stringResource(R.string.org_save_search)) },
                                            onClick = { more = false; collectionDialog = "smart" })
                                    } else if (collectionId != null) {
                                        if (activeCollection?.search == null) DropdownMenuItem(
                                            text = { Text(stringResource(R.string.daily_auto_tag)) },
                                            onClick = { more = false; collectionDialog = "rule" })
                                        DropdownMenuItem(text = { Text(stringResource(R.string.org_rename)) },
                                            onClick = { more = false; collectionDialog = "rename" })
                                        DropdownMenuItem(text = { Text(stringResource(R.string.org_delete)) },
                                            onClick = { more = false; collectionDialog = "delete" })
                                    }
                                    DropdownMenuItem(text = { Text(stringResource(R.string.org_image_text)) },
                                        onClick = { more = false; indexDialog = true })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.lib_backup)) }, onClick = { more = false; onBackup() })
                                }
                            }
                        }
                        if (scopedLibraryView) {
                            TextButton(onClick = { openLibraryView() }, modifier = Modifier.padding(start = 12.dp)) {
                                Mark(Glyph.Back, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.org_back_all_media))
                            }
                        }
                        SearchBarRow(query, focus, hasOptions, onQuery = { query = it.take(500); scope.launch { grid.scrollToItem(0) } }, onFilters = { filters = true })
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
                                if (!imageText) ActiveFilter(stringResource(R.string.org_image_text_off)) { imageText = true }
                                include.forEach { tag -> ActiveFilter(stringResource(R.string.lib_included_tag, tag)) { include = include - tag } }
                                exclude.forEach { tag -> ActiveFilter(stringResource(R.string.lib_excluded_tag, tag)) { exclude = exclude - tag } }
                            }
                        }
                        if (items.isEmpty()) {
                            when {
                                filtered -> EmptyPanel(Glyph.Search, stringResource(R.string.lib_empty_search), stringResource(R.string.lib_empty_search_body),
                                    stringResource(R.string.lib_search_off), onAction = ::resetSearch)
                                exampleView -> EmptyPanel(
                                    Glyph.Folder, stringResource(R.string.org_empty_example),
                                    stringResource(R.string.org_empty_example_help, EXAMPLE_LIBRARY_TAG),
                                    stringResource(R.string.org_import_example),
                                    secondaryAction = {
                                        OutlinedButton(onClick = onDownloadExample, shape = MaterialTheme.shapes.small) {
                                            Text(stringResource(R.string.org_download_example), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                        }
                                    }, onAction = onImportExample
                                )
                                collectionId != null -> EmptyPanel(Glyph.Folder, stringResource(R.string.org_empty_collection),
                                    stringResource(R.string.org_empty_collection_help),
                                    stringResource(if (collectionTab) R.string.org_back_collections else R.string.org_library_views)) {
                                    if (collectionTab) collectionId = null else libraryViews = true
                                }
                                inbox -> EmptyPanel(Glyph.Inbox, stringResource(R.string.lib_empty_inbox), stringResource(R.string.lib_empty_inbox_body),
                                    stringResource(R.string.lib_import_media), onAction = onImport)
                                else -> EmptyPanel(Glyph.Drawer, stringResource(R.string.lib_empty), stringResource(R.string.lib_empty_body),
                                    stringResource(R.string.lib_import_media), onAction = onImport)
                            }
                        } else {
                            LazyVerticalGrid(
                                columns = if (preferences.style == GalleryStyle.List) GridCells.Fixed(1)
                                    else GridCells.Adaptive((preferences.tileSize * if (preferences.style == GalleryStyle.Compact) .82f else 1f).dp),
                                modifier = Modifier.galleryPinch(preferences), state = grid,
                                contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 0.dp, bottom = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(items, key = { it.id }) { row ->
                                    LibraryTile(row, selecting, row.id in selectedIds, preferences,
                                        onShare = { onShare(row.id) }, onConvert = { onConvert(row.id) },
                                        onCollection = { chooseCollection(listOf(row.id)) },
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
    }
    if (libraryViews) LibraryViewPicker(
        saved = collections.filter { it.search != null },
        currentCollectionId = collectionId,
        exampleSelected = exampleView,
        allSelected = allMediaSelected,
        close = { libraryViews = false },
        onAll = { openLibraryView() },
        onExample = { openLibraryView(examples = true) },
        onSaved = { openLibraryView(it) }
    )
    if (filters) FiltersDialog(sort, domain, include, exclude, manualTags, autoTags, imageText, onClose = { filters = false }) { s, d, inc, exc, ocr ->
        sort = s; domain = d; include = inc; exclude = exc; imageText = ocr; filters = false; scope.launch { grid.scrollToItem(0) }
    }
    if (viewOptions) AlertDialog(onDismissRequest = { viewOptions = false },
        title = { Text(stringResource(R.string.daily_view_options)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { LayoutControls(preferences) } },
        confirmButton = { TextButton(onClick = { viewOptions = false }) { Text(stringResource(R.string.lib_close)) } })
    if (deleteBatch) AlertDialog(onDismissRequest = { deleteBatch = false },
        title = { Text(stringResource(R.string.daily_bulk_delete)) },
        text = { Text(pluralStringResource(R.plurals.daily_bulk_confirm, selectedIds.size, selectedIds.size)) },
        dismissButton = { TextButton(onClick = { deleteBatch = false }) { Text(stringResource(R.string.lib_cancel)) } },
        confirmButton = { TextButton(onClick = {
            val ids = selectedIds.toSet()
            deleteBatch = false
            mutate(R.string.lib_removed, true) { store.removeAll(ids) }
        }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
            Text(stringResource(R.string.lib_remove_item))
        } })

    when (collectionDialog) {
        "rule" -> activeCollection?.let { collection ->
            CollectionRuleDialog(store, collection.id, { collectionDialog = null }) { tag ->
                collectionDialog = null
                mutate(R.string.lib_saved) { store.setCollectionRule(collection.id, tag) }
            }
        }
        "manual", "smart", "new_members", "rename" -> {
            val mode = collectionDialog
            val initial = if (mode == "rename") activeCollection?.name.orEmpty() else ""
            val heading = when (mode) {
                "rename" -> R.string.org_rename
                "smart" -> R.string.org_save_search
                else -> R.string.org_new_collection
            }
            CollectionNameDialog(heading, initial, onClose = { collectionDialog = null }) { name ->
                collectionDialog = null
                val saved = if (mode == "smart") SavedSearch(query, include.toSet(), exclude.toSet(), sort, domain, imageText, inbox) else null
                val members = if (mode == "new_members") memberTargets.toSet() else emptySet()
                val id = collectionId
                mutate(R.string.lib_saved, clearSelection = mode == "new_members") {
                    if (mode == "rename" && id != null) store.renameCollection(id, name)
                    else store.createCollection(name, saved, members)
                }
            }
        }
        "pick" -> PickCollectionDialog(collections, { collectionDialog = null },
            onNew = { collectionDialog = "new_members" }) { id ->
                collectionDialog = null
                val ids = memberTargets.toSet()
                mutate(R.string.lib_saved, clearSelection = true) { store.changeMembers(id, ids, add = true) }
            }
        "delete" -> activeCollection?.let { collection ->
            AlertDialog(onDismissRequest = { collectionDialog = null },
                title = { Text(stringResource(R.string.org_delete)) },
                text = { Text(stringResource(R.string.org_delete_confirm, collection.name)) },
                dismissButton = { TextButton(onClick = { collectionDialog = null }) { Text(stringResource(R.string.lib_cancel)) } },
                confirmButton = { TextButton(onClick = {
                    collectionDialog = null
                    mutate(R.string.lib_removed, after = { collectionId = null; resetSearch() }) { store.deleteCollection(collection.id) }
                }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Text(stringResource(R.string.org_delete))
                } })
        }
    }
    if (indexDialog) IndexDialog(indexProgress, indexing, { indexDialog = false }, onIndex)

    val currentItem = detail
    val currentSuggestions = suggested
    if (currentItem != null && suggestionsOpen && currentSuggestions != null) {
        SuggestionsDialog(currentSuggestions, { suggestionsOpen = false }, onDismissSuggestion = {
            suggestionsOpen = false
            mutate(R.string.lib_saved) { store.dismissSuggestions(currentItem.id) }
        }) { desc, tags ->
            suggestionsOpen = false
            mutate(R.string.lib_saved) { store.applySuggestions(currentItem.id, desc, tags) }
        }
    }
    val similarItem = similar.firstOrNull()
    if (reviewingSimilar && currentItem != null && similarItem != null) {
        val groupName = stringResource(R.string.org_variant_name, itemTitle(currentItem)).take(100)
        SimilarDialog(currentItem, similarItem, onClose = { reviewingSimilar = false }, onIgnore = {
            reviewingSimilar = false
            mutate(R.string.lib_saved) { store.dismissSimilarPair(currentItem.id, similarItem.id) }
        }, onGroup = {
            reviewingSimilar = false
            mutate(R.string.lib_saved) { store.groupVariants(groupName, currentItem.id, similarItem.id) }
        })
    }
    if (batch) BatchTagDialog(manualTags, onClose = { batch = false }) { tags ->
        val ids = selectedIds.toSet()
        batch = false; mutate(R.string.lib_tagged, true) { store.addTags(ids, tags) }
    }
}

@Composable
private fun ActiveFilter(text: String, onClear: () -> Unit) {
    InputChip(selected = true, onClick = onClear, label = { Text(text) }, colors = selectedTagColors(),
        trailingIcon = { Mark(Glyph.Close, stringResource(R.string.lib_clear), Modifier.size(14.dp)) })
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
                query, onQuery, modifier = Modifier.weight(1f).heightIn(min = 46.dp).semantics { contentDescription = hint },
                singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                decorationBox = { field ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).heightIn(min = 40.dp).clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.background).border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
                        .padding(start = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Mark(Glyph.Search, modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Box(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 2.dp)) {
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
private fun LibraryTile(item: Item, selecting: Boolean, checked: Boolean, preferences: DrawerPreferences,
    onShare: () -> Unit, onConvert: () -> Unit, onCollection: () -> Unit, onClick: () -> Unit, onHold: () -> Unit) {
    val title = itemTitle(item)
    val action = stringResource(if (!selecting) R.string.lib_open_details else if (checked) R.string.lib_unselect else R.string.lib_choose, title)
    val selectAction = stringResource(R.string.lib_choose, title)
    val shape = RoundedCornerShape(3.dp)
    val frame = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val list = preferences.style == GalleryStyle.List
    val format = item.mime?.substringAfter('/')?.uppercase(java.util.Locale.ROOT)
    val firstTag = item.tags.firstOrNull()
    val animated = item.mime == "image/gif" || item.mime?.startsWith("video/") == true
    val thumbnail: @Composable (Modifier) -> Unit = { size ->
        Box(size.padding(1.dp)) {
            LibraryThumbnail(item, Modifier.fillMaxSize(), preferences.fill)
            if (selecting) {
                Surface(Modifier.align(Alignment.TopEnd).padding(4.dp).size(21.dp), shape = RoundedCornerShape(2.dp),
                    color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface) {
                    if (checked) Mark(Glyph.Check, modifier = Modifier.padding(3.dp), tint = MaterialTheme.colorScheme.onPrimary)
                }
            } else {
                if (!list) Surface(Modifier.align(Alignment.TopEnd).padding(3.dp),
                    shape = MaterialTheme.shapes.extraSmall, color = MaterialTheme.colorScheme.surface.copy(alpha = .9f)) {
                    TileActions(item, onShare, onConvert, onCollection)
                }
                if (preferences.animation && animated && format != null) {
                    Text(format, Modifier.align(Alignment.BottomStart).background(MaterialTheme.colorScheme.surface).padding(3.dp),
                        style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
    val labels: @Composable (Modifier) -> Unit = { modifier ->
        Row(modifier.padding(start = 6.dp, end = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (preferences.titles) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (item.parentId != null) Mark(Glyph.Edit, stringResource(R.string.lib_remix), Modifier.size(13.dp),
                        tint = MaterialTheme.colorScheme.tertiary)
                }
                val tag = firstTag?.takeIf { preferences.tags }
                val metadata = listOfNotNull(if (list) item.filenames.firstOrNull() else null,
                    tag, format?.takeIf { preferences.formats }).joinToString(" · ")
                if (metadata.isNotEmpty()) Text(metadata, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = tag?.let { tagColor(it) } ?: MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (list) 2 else 1, overflow = TextOverflow.Ellipsis)
            }
            if (list && !selecting) TileActions(item, onShare, onConvert, onCollection)
        }
    }
    val tile = Modifier.fillMaxWidth().clip(shape).background(
        if (checked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
    ).border(if (checked) 2.dp else 1.dp, frame, shape).semantics { if (selecting) selected = checked }
        .combinedClickable(onClickLabel = action, role = Role.Button, onLongClickLabel = selectAction,
            onLongClick = onHold, onClick = onClick)
    if (list) Row(tile, verticalAlignment = Alignment.CenterVertically) {
        thumbnail(Modifier.size(82.dp)); labels(Modifier.weight(1f))
    } else Column(tile) {
        thumbnail(Modifier.fillMaxWidth().aspectRatio(1.08f)); labels(Modifier.fillMaxWidth().padding(vertical = 3.dp))
    }
}

@Composable
private fun EmptyPanel(icon: Glyph, title: String, body: String?, action: String,
    secondaryAction: (@Composable () -> Unit)? = null, onAction: () -> Unit) {
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.widthIn(max = 340.dp)) {
            Mark(icon, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            if (body != null) Text(body, style = MaterialTheme.typography.bodySmall,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onAction, shape = MaterialTheme.shapes.small) {
                Text(action, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            secondaryAction?.invoke()
        }
    }
}
