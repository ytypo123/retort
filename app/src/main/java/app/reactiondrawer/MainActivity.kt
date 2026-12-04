package app.reactiondrawer

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.reactiondrawer.data.Item
import app.reactiondrawer.transfer.Transfers
import app.reactiondrawer.ui.DrawerTheme
import app.reactiondrawer.ui.EditorScreen
import app.reactiondrawer.ui.ExportScreen
import app.reactiondrawer.ui.LibraryScreen
import app.reactiondrawer.ui.DrawerPreferences
import app.reactiondrawer.ui.SettingsScreen
import app.reactiondrawer.ui.IndexDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val model: DrawerModel by viewModels()
    private var attachTarget: Long? = null
    private var restoreRequest by mutableStateOf<Uri?>(null)
    private val shareReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = model.refresh()
    }

    private val pickMedia = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val target = attachTarget
        attachTarget = null
        if (result.resultCode == Activity.RESULT_OK) result.data?.let {
            model.importMedia(Transfers.fromPicker(this, it), target)
        }
    }
    private val createBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        it?.let(model::backup)
    }
    private val pickBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { restoreRequest = it }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.rgb(19, 22, 27))
        )
        attachTarget = savedInstanceState?.getLong("attach_to", 0L)?.takeIf { it > 0 }
        restoreRequest = savedInstanceState?.getString("restore_uri")?.let(Uri::parse)
        ContextCompat.registerReceiver(this, shareReceiver, IntentFilter("app.reactiondrawer.SHARE_RECORDED"),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        if (savedInstanceState == null) receive(intent)
        model.indexImages()
        setContent { DrawerTheme { App() } }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        attachTarget?.let { outState.putLong("attach_to", it) }
        restoreRequest?.let { outState.putString("restore_uri", it.toString()) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    private fun receive(incoming: Intent) {
        Transfers.fromShare(this, incoming)?.let { model.importMedia(it) }
    }

    override fun onDestroy() {
        unregisterReceiver(shareReceiver)
        super.onDestroy()
    }

    private fun launchPicker(photo: Boolean, target: Long? = null) {
        attachTarget = target
        val pick = if (photo) Transfers.photoPicker(multiple = target == null) else Transfers.picker(multiple = target == null)
        try {
            pickMedia.launch(pick)
        } catch (_: android.content.ActivityNotFoundException) {
            if (photo) launchPicker(false, target) else model.message = getString(R.string.no_picker)
        }
    }

    @Composable
    private fun App() {
        var page by rememberSaveable { mutableStateOf("library") }
        val preferences = remember { DrawerPreferences(applicationContext) }
        var remixResult by rememberSaveable { mutableLongStateOf(0L) }
        var itemId by rememberSaveable { mutableLongStateOf(0L) }
        var preparingOriginal by remember { mutableStateOf(false) }
        var menu by rememberSaveable { mutableStateOf<String?>(null) }
        val saved = rememberSaveableStateHolder()
        val snackbar = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        fun back() { page = "library" }
        fun shareOriginal(id: Long) {
            if (preparingOriginal) return
            preparingOriginal = true
            scope.launch {
                try {
                    val chooser = withContext(Dispatchers.IO) {
                        val item = requireNotNull(model.library.get(id))
                        val file = item.file
                        if (file != null) Transfers.share(this@MainActivity, id, file, item.mime ?: "application/octet-stream", item.filenames.firstOrNull())
                        else {
                            val source = item.sources.firstOrNull()
                            val text = listOfNotNull(source?.text, source?.url, item.description).filter(String::isNotBlank)
                                .distinct().joinToString("\n").ifBlank { item.title }
                            Transfers.shareText(this@MainActivity, id, text)
                        }
                    }
                    startActivity(chooser)
                } catch (error: CancellationException) { throw error }
                catch (_: Exception) { model.message = getString(R.string.share_failed) }
                finally { preparingOriginal = false }
            }
        }
        BackHandler(enabled = page != "library") { back() }

        val note = model.message
        LaunchedEffect(note) {
            if (note != null) {
                snackbar.showSnackbar(note)
                if (model.message == note) model.message = null
            }
        }

        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
            if (page == "library") {
                saved.SaveableStateProvider("library-${model.restoreGeneration}") {
                    LibraryScreen(model.library, model.revision, onImport = { menu = "import" },
                        onBackup = { menu = "backup" }, onShare = ::shareOriginal,
                        preferences = preferences, onSettings = { page = "settings" },
                        openRemixId = remixResult, onRemixOpened = { remixResult = 0L },
                        onConvert = { itemId = it; page = "share" },
                        onEdit = { itemId = it; page = "edit" }, onAttach = { launchPicker(false, it) },
                        redirect = model.redirectedItem, indexProgress = model.indexProgress,
                        indexing = model.indexing, onIndex = { model.indexImages(includeExisting = true) })
                }
            } else if (page == "settings") {
                SettingsScreen(preferences, applicationContext, ::back,
                    onIndex = { menu = "image_text" }, onBackup = { menu = "backup" })
            } else {
                var item by remember(page, itemId) { mutableStateOf<Item?>(null) }
                var original by remember(page, itemId) { mutableStateOf<Item?>(null) }
                LaunchedEffect(page, itemId) {
                    try {
                        val (selected, parent) = withContext(Dispatchers.IO) {
                            val selected = model.library.get(itemId)
                            selected to selected?.parentId?.let(model.library::get)
                        }
                        if (selected == null) {
                            model.message = getString(R.string.item_missing)
                            back()
                        } else if (page == "share" && selected.file == null) {
                            val source = selected.sources.firstOrNull()
                            val content = listOfNotNull(source?.text, source?.url, selected.description)
                                .filter { it.isNotBlank() }.distinct().joinToString("\n").ifBlank { selected.title }
                            startActivity(Transfers.shareText(this@MainActivity, selected.id, content))
                            back()
                        } else {
                            original = parent ?: selected
                            item = selected
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        model.message = getString(R.string.share_failed)
                        back()
                    }
                }
                val selected = item
                val base = original
                if (selected == null || base == null) {
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                } else if (page == "edit" && base.file != null) {
                    val canEditRecipe = selected.parentId == base.id
                    EditorScreen(base.file, base.mime ?: "application/octet-stream", selected.recipe.takeIf { canEditRecipe },
                        onSave = { recipe, rendered, mime ->
                            val editingVersion = canEditRecipe
                            val title = if (editingVersion) selected.title else getString(R.string.remix_title, selected.title)
                            val result = model.library.saveRemix(base.id, title, recipe, rendered, mime,
                                if (editingVersion) selected.id else null)
                            withContext(Dispatchers.Main) { remixResult = result; model.refresh(); model.indexImages() }
                        }, onBack = ::back)
                } else if (page == "share" && selected.file != null) {
                    var preparing by remember(selected.id) { mutableStateOf(false) }
                    ExportScreen(selected.file, selected.mime ?: "application/octet-stream", onShare = { file, mime ->
                        if (!preparing) {
                            preparing = true
                            scope.launch {
                                try {
                                    val intent = withContext(Dispatchers.IO) {
                                        Transfers.share(this@MainActivity, selected.id, file, mime)
                                    }
                                    startActivity(intent)
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Exception) {
                                    model.message = getString(R.string.share_failed)
                                } finally {
                                    preparing = false
                                }
                            }
                        }
                    }, onBack = ::back, preferMessaging = preferences.preferMessaging)
                    if (preparing) Busy(R.string.preparing)
                } else {
                    LaunchedEffect(Unit) { model.message = getString(R.string.file_unavailable); back() }
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding())
        }

        if (preparingOriginal) Busy(R.string.preparing)
        when (menu) {
            "image_text" -> IndexDialog(model.indexProgress, model.indexing, { menu = null },
                { model.indexImages(includeExisting = true) })
            "import" -> Choices(R.string.add_media, R.string.pick_photos, R.string.pick_files,
                onFirst = { menu = null; launchPicker(true) }, onSecond = { menu = null; launchPicker(false) }, close = { menu = null })
            "backup" -> Choices(R.string.library_backup, R.string.create_backup, R.string.restore_backup,
                onFirst = { menu = null; createBackup.launch("ReactionDrawer-backup.zip") },
                onSecond = { menu = null; pickBackup.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                close = { menu = null })
        }
        restoreRequest?.let { uri ->
            AlertDialog(onDismissRequest = { restoreRequest = null },
                title = { Text(stringResource(R.string.restore_question)) },
                text = { Text(stringResource(R.string.restore_explanation)) },
                confirmButton = { TextButton(onClick = {
                    restoreRequest = null
                    page = "library"
                    saved.removeState("library-${model.restoreGeneration}")
                    model.restore(uri)
                }) { Text(stringResource(R.string.restore_backup)) } },
                dismissButton = { TextButton(onClick = { restoreRequest = null }) { Text(stringResource(R.string.cancel_action)) } })
        }
        model.working?.let { Busy(it) }
    }
}

@Composable
private fun Choices(title: Int, first: Int, second: Int, onFirst: () -> Unit, onSecond: () -> Unit, close: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(stringResource(title)) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = onFirst, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) { Text(stringResource(first)) }
            OutlinedButton(onClick = onSecond, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) { Text(stringResource(second)) }
        }
    }, confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel_action)) } })
}

@Composable
private fun Busy(label: Int) {
    AlertDialog(onDismissRequest = {}, confirmButton = {}, text = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CircularProgressIndicator(Modifier.size(24.dp))
            Text(stringResource(label))
        }
    })
}
