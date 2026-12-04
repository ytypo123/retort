package app.reactiondrawer

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.reactiondrawer.data.Library
import app.reactiondrawer.data.IndexProgress
import app.reactiondrawer.media.ImageIndexer
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import app.reactiondrawer.transfer.Incoming
import app.reactiondrawer.transfer.FolderPreview
import app.reactiondrawer.data.Source
import app.reactiondrawer.transfer.Transfers
import app.reactiondrawer.transfer.MediaTransfer
import app.reactiondrawer.transfer.PreparedTransfer
import app.reactiondrawer.transfer.TransferOptions
import app.reactiondrawer.transfer.TransferFormat
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

internal data class PreparedExport(val file: File, val format: TransferFormat, val itemId: Long?)

class DrawerModel(app: Application) : AndroidViewModel(app) {
    private val context: Application get() = getApplication()
    val library = Library(context)
    var restoreGeneration by mutableIntStateOf(0)
        private set
    var revision by mutableIntStateOf(0)
        private set
    var working by mutableStateOf<Int?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    var redirectedItem by mutableStateOf<Pair<Long, Long>?>(null)
        private set
    private val queue = Mutex()
    internal var preparedTransfer by mutableStateOf<PreparedTransfer?>(null)
        private set
    internal var preparedExport by mutableStateOf<PreparedExport?>(null)
        private set
    internal var pendingTaggedShare by mutableStateOf<Intent?>(null)
        private set

    var indexProgress by mutableStateOf<IndexProgress?>(null)
        private set
    var indexing by mutableStateOf(false)
        private set
    private val indexPreferences = app.getSharedPreferences("image_index", android.content.Context.MODE_PRIVATE)
    private val recentSince = indexPreferences.getLong("started_at", -1L).takeIf { it >= 0L }
        ?: System.currentTimeMillis().also { indexPreferences.edit().putLong("started_at", it).apply() }
    private var indexJob: Job? = null
    private var indexRequested = false

    fun refresh() { revision++ }

    fun indexImages(includeExisting: Boolean = false) {
        if (includeExisting) indexPreferences.edit().putBoolean("backfill", true).apply()
        indexRequested = true
        if (indexJob?.isActive == true) return
        indexJob = viewModelScope.launch {
            indexing = true
            try {
                do {
                    indexRequested = false
                    withContext(Dispatchers.IO) {
                        val minDate = if (indexPreferences.getBoolean("backfill", false)) 0L else recentSince
                        val first = library.pendingImages(minDate)
                        if (first.isNotEmpty()) ImageIndexer(context).use { engine ->
                            var batch = first
                            while (batch.isNotEmpty()) {
                                for (target in batch) {
                                    coroutineContext.ensureActive()
                                    library.saveImageIndex(engine.analyze(target, library.imageFile(target)))
                                }
                                val progress = library.indexProgress()
                                withContext(Dispatchers.Main) { indexProgress = progress; refresh() }
                                batch = library.pendingImages(minDate)
                            }
                        }
                    }
                    indexProgress = withContext(Dispatchers.IO) { library.indexProgress() }
                } while (indexRequested)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                android.util.Log.w("ReactionDrawer", "Image indexing failed", error)
                if (includeExisting) message = context.getString(R.string.org_index_failed)
            } finally {
                indexing = false
            }
        }
    }


    // Queue successive incoming shares. The ViewModel keeps the copy alive across rotation.
    private fun work(label: Int, failure: Int, updatesLibrary: Boolean = true, action: suspend () -> String?) = viewModelScope.launch {
        queue.withLock {
            working = label
            try {
                message = withContext(Dispatchers.IO) { action() }
                if (updatesLibrary) {
                    refresh()
                    if (label != R.string.backing_up) indexImages()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                android.util.Log.w("ReactionDrawer", "File operation failed", error)
                message = context.getString(failure)
            } finally {
                working = null
            }
        }
    }

    fun importMedia(incoming: Incoming, attachTo: Long? = null) = work(R.string.importing, R.string.import_failed) {
        val result = Transfers.importIncoming(library, incoming, attachTo)
        val destination = result.ids.singleOrNull()
        if (attachTo != null && destination != null && attachTo != destination) {
            withContext(Dispatchers.Main) { redirectedItem = attachTo to destination }
        }
        listOf(
            R.string.import_added to result.added,
            R.string.import_matched to result.matched,
            R.string.import_attached to result.attached,
            R.string.import_skipped to result.failed
        ).filter { it.second > 0 }.joinToString(" · ") { (label, count) ->
            context.getString(label, count)
        }
    }

    internal fun importFolder(preview: FolderPreview) = work(R.string.importing, R.string.import_failed) {
        var added = 0
        var matched = 0
        var failed = 0
        for (batch in preview.files.chunked(32)) {
            coroutineContext.ensureActive()
            val report = Transfers.importIncoming(library, Incoming(batch, Source()))
            added += report.added
            matched += report.matched
            failed += report.failed
        }
        listOf(R.string.import_added to added, R.string.import_matched to matched, R.string.import_skipped to failed)
            .filter { it.second > 0 }.joinToString(" · ") { (res, count) -> context.getString(res, count) }
    }

    internal fun readTransfer(uri: Uri) = work(R.string.preparing, R.string.next_transfer_invalid, updatesLibrary = false) {
        require(uri.scheme == "content")
        val stream = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open transfer")
        val incoming = stream.use { MediaTransfer.prepare(it, context.cacheDir) }
        try {
            val previous = withContext(Dispatchers.Main) {
                preparedTransfer.also { preparedTransfer = incoming }
            }
            previous?.close()
        } catch (error: CancellationException) {
            incoming.close()
            throw error
        }
        null
    }

    internal fun dismissTransfer() {
        val previous = preparedTransfer
        preparedTransfer = null
        viewModelScope.launch(Dispatchers.IO) { previous?.close() }
    }

    internal fun mergeTransfer(options: TransferOptions) = work(R.string.importing, R.string.import_failed) {
        val incoming = withContext(Dispatchers.Main) { preparedTransfer } ?: return@work null
        val (added, matched) = library.importTransfer(incoming, options)
        withContext(Dispatchers.Main) { if (preparedTransfer == incoming) dismissTransfer() }
        listOf(R.string.import_added to added, R.string.import_matched to matched)
            .filter { it.second > 0 }.joinToString(" · ") { (res, count) -> context.getString(res, count) }
    }

    internal fun createTransfer(ids: List<Long>, options: TransferOptions, format: TransferFormat, shareImmediately: Boolean = false) =
        work(R.string.preparing, if (format == TransferFormat.MP4) R.string.next_mp4_create_failed
        else R.string.next_transfer_create_failed, updatesLibrary = false) {
            val directory = File(context.cacheDir, "transfer-output").apply { mkdirs() }
            val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
            directory.listFiles()?.filter { it.lastModified() < cutoff }?.forEach(File::delete)
            val file = File.createTempFile("transfer-", "." + format.filename.substringAfterLast('.'), directory)
            try {
                file.outputStream().buffered().use { library.writeTransfer(ids, options, format, it) }
                if (shareImmediately) {
                    val chooser = Transfers.share(context, ids.single(), file, format.mime, format.filename)
                    file.delete()
                    withContext(Dispatchers.Main) { pendingTaggedShare = chooser }
                } else {
                    val export = PreparedExport(file, format, ids.singleOrNull())
                    withContext(Dispatchers.Main) {
                        preparedExport?.file?.delete()
                        preparedExport = export
                    }
                }
            } catch (error: Exception) {
                file.delete()
                throw error
            }
            null
        }

    internal fun takeTaggedShare(): Intent? = pendingTaggedShare.also { pendingTaggedShare = null }

    internal fun dismissExport() {
        preparedExport?.file?.delete()
        preparedExport = null
    }

    internal fun saveExport(uri: Uri) = work(R.string.preparing, R.string.next_transfer_save_failed, updatesLibrary = false) {
        val export = withContext(Dispatchers.Main) { preparedExport } ?: return@work null
        val stream = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot create transfer file")
        stream.use { output -> export.file.inputStream().use { it.copyTo(output) } }
        withContext(Dispatchers.Main) { if (preparedExport == export) dismissExport() }
        context.getString(R.string.next_transfer_saved)
    }

    override fun onCleared() {
        preparedExport?.file?.delete()
        preparedTransfer?.close()
        super.onCleared()
    }

    fun backup(uri: Uri) = work(R.string.backing_up, R.string.backup_failed) {
        val stream = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException(context.getString(R.string.file_unavailable))
        stream.use { library.backup(it) }
        context.getString(R.string.backup_done)
    }

    fun restore(uri: Uri) = work(R.string.restoring, R.string.restore_failed) {
        val stream = context.contentResolver.openInputStream(uri) ?: throw IOException(context.getString(R.string.file_unavailable))
        stream.use { library.restore(it) }
        withContext(Dispatchers.Main) { redirectedItem = null; restoreGeneration++ }
        context.getString(R.string.restore_done)
    }
}
