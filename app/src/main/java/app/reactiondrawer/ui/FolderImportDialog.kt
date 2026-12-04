package app.reactiondrawer.ui

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.reactiondrawer.R
import app.reactiondrawer.transfer.FolderImport
import app.reactiondrawer.transfer.FolderPreview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun FolderImportDialog(uri: Uri, onDismiss: () -> Unit, onImport: (FolderPreview) -> Unit) {
    val context = LocalContext.current
    var recursive by rememberSaveable(uri.toString()) { mutableStateOf(false) }
    var result by remember(uri, recursive) { mutableStateOf<FolderPreview?>(null) }
    var failed by remember(uri, recursive) { mutableStateOf(false) }
    LaunchedEffect(uri, recursive) {
        try {
            result = withContext(Dispatchers.IO) { FolderImport.scan(context.contentResolver, uri, recursive) }
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { failed = true }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.next_folder_import)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(recursive, { recursive = it })
                    Text(stringResource(R.string.next_subfolders))
                }
                val preview = result
                when {
                    failed -> Text(stringResource(R.string.next_folder_failed))
                    preview == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    else -> {
                        val count = preview.files.size
                        Text(pluralStringResource(R.plurals.next_folder_count, count, count))
                        if (preview.limited) Text(stringResource(R.string.next_folder_limited))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { result?.let(onImport) }, enabled = result?.files?.isNotEmpty() == true) {
            Text(stringResource(R.string.next_import))
        } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.lib_cancel)) } })
}
