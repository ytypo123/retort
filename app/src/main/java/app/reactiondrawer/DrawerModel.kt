package app.reactiondrawer

import android.app.Application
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
import app.reactiondrawer.transfer.Incoming
import app.reactiondrawer.transfer.Transfers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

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
    private fun work(label: Int, failure: Int, action: suspend () -> String) = viewModelScope.launch {
        queue.withLock {
            working = label
            try {
                message = withContext(Dispatchers.IO) { action() }
                refresh()
                if (label != R.string.backing_up) indexImages()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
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
