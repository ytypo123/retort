package app.reactiondrawer.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.reactiondrawer.R
import app.reactiondrawer.data.DrawerCollection

@Composable
internal fun LibraryViewPicker(
    saved: List<DrawerCollection>, currentCollectionId: Long?, exampleSelected: Boolean, allSelected: Boolean,
    close: () -> Unit, onAll: () -> Unit, onExample: () -> Unit, onSaved: (DrawerCollection) -> Unit
) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.org_library_views), Modifier.semantics { heading() }) },
        text = {
            LazyColumn(Modifier.heightIn(max = 380.dp).selectableGroup()) {
                item { ViewChoice(stringResource(R.string.org_all_media_view), allSelected, onAll) }
                item { ViewChoice(stringResource(R.string.org_example_view), exampleSelected, onExample) }
                items(saved, key = { it.id }) { collection ->
                    ViewChoice(collection.name, currentCollectionId == collection.id) { onSaved(collection) }
                }
                item {
                    Text(stringResource(R.string.org_saved_views_help), Modifier.padding(top = 12.dp),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.lib_close)) } }
    )
}

@Composable
private fun ViewChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, modifier = Modifier.padding(end = 12.dp))
        Text(label)
    }
}
