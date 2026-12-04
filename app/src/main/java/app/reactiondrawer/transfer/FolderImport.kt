package app.reactiondrawer.transfer

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal data class FolderPreview(val uri: Uri, val files: List<Uri>, val limited: Boolean)

/** Enumerate the granted tree with the platform provider, using a single query per folder. */
internal object FolderImport {
    private const val MAX_FILES = 10_000
    private const val MAX_FOLDERS = 3_000
    private val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_MIME_TYPE)

    suspend fun scan(resolver: ContentResolver, tree: Uri, recursive: Boolean): FolderPreview {
        require(tree.scheme == ContentResolver.SCHEME_CONTENT && DocumentsContract.isTreeUri(tree))
        val pending = ArrayDeque<String>()
        val visited = HashSet<String>()
        val files = LinkedHashSet<Uri>()
        pending.addLast(DocumentsContract.getTreeDocumentId(tree))
        while (pending.isNotEmpty()) {
            coroutineContext.ensureActive()
            val folder = pending.removeFirst()
            if (!visited.add(folder)) continue
            if (visited.size > MAX_FOLDERS) return FolderPreview(tree, files.toList(), true)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder)
            val cursor = resolver.query(children, columns, null, null, null)
                ?: throw java.io.IOException("Directory could not be read")
            cursor.use {
                while (it.moveToNext()) {
                    coroutineContext.ensureActive()
                    val id = it.getString(0) ?: continue
                    val mime = it.getString(1).orEmpty()
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (recursive && id !in visited) pending.addLast(id)
                    } else if (mime.startsWith("image/") || mime.startsWith("video/") || mime == "application/octet-stream") {
                        files.add(DocumentsContract.buildDocumentUriUsingTree(tree, id))
                        if (files.size >= MAX_FILES) return FolderPreview(tree, files.toList(), true)
                    }
                }
            }
        }
        return FolderPreview(tree, files.toList(), false)
    }
}
