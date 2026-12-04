@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package app.reactiondrawer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.reactiondrawer.R
import app.reactiondrawer.data.Sort
import app.reactiondrawer.data.TagDomain

internal fun List<String>.plusTag(input: String): List<String> {
    val tag = input.trim()
    return if (tag.isEmpty() || any { it.equals(tag, true) }) this else this + tag
}

@Composable
internal fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun TagEntry(
    label: String, tags: List<String>, draft: String, suggestions: List<String>,
    onTags: (List<String>) -> Unit, onDraft: (String) -> Unit
) {
    fun add(tag: String) { onTags(tags.plusTag(tag)); onDraft("") }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = draft, onValueChange = onDraft, label = { Text(label) },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { add(draft) }),
            trailingIcon = {
                IconButton(onClick = { add(draft) }, enabled = draft.isNotBlank()) {
                    Mark(Glyph.Add, stringResource(R.string.lib_add_tag))
                }
            }
        )
        if (draft.isNotBlank()) {
            suggestions.asSequence().filter { it.contains(draft.trim(), true) && it !in tags }.take(4).forEach { tag ->
                TextButton(onClick = { add(tag) }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)) {
                    Mark(Glyph.Tag, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(tag, style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace), color = tagColor(tag))
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            tags.forEach { tag ->
                InputChip(selected = true, onClick = { onTags(tags - tag) }, label = { Text(tag, style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)) },
                    shape = MaterialTheme.shapes.extraSmall, colors = selectedTagColors(),
                    trailingIcon = { Mark(Glyph.Close, stringResource(R.string.lib_remove_tag, tag), Modifier.size(15.dp)) })
            }
        }
    }
}

@Composable
internal fun BatchTagDialog(suggestions: List<String>, onClose: () -> Unit, onSave: (Set<String>) -> Unit) {
    var tags by rememberSaveable { mutableStateOf(listOf<String>()) }
    var draft by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        shape = MaterialTheme.shapes.medium,
        onDismissRequest = onClose, title = { Text(stringResource(R.string.lib_batch_tag)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TagEntry(stringResource(R.string.lib_type_tag), tags, draft, suggestions, { tags = it }, { draft = it })
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(tags.plusTag(draft).toSet()) }, enabled = tags.isNotEmpty() || draft.isNotBlank()) {
                Text(stringResource(R.string.lib_save))
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.lib_cancel)) } }
    )
}

@Composable
internal fun sortLabel(sort: Sort) = stringResource(when (sort) {
    Sort.ADDED -> R.string.lib_recent
    Sort.LAST_SHARED -> R.string.lib_last_shared
    Sort.SHARE_COUNT -> R.string.lib_most_shared
})

@Composable
internal fun domainLabel(domain: TagDomain) = stringResource(when (domain) {
    TagDomain.BOTH -> R.string.lib_all_tags
    TagDomain.MANUAL -> R.string.lib_manual_tags
    TagDomain.AUTOMATIC -> R.string.lib_automatic_tags
})

@Composable
internal fun FiltersDialog(
    currentSort: Sort, currentDomain: TagDomain, included: List<String>, excluded: List<String>,
    manual: List<String>, auto: List<String>, currentImageText: Boolean, onClose: () -> Unit,
    onApply: (Sort, TagDomain, List<String>, List<String>, Boolean) -> Unit
) {
    var sort by rememberSaveable { mutableStateOf(currentSort) }
    var imageText by rememberSaveable { mutableStateOf(currentImageText) }
    var domain by rememberSaveable { mutableStateOf(currentDomain) }
    var include by rememberSaveable { mutableStateOf(included) }
    var exclude by rememberSaveable { mutableStateOf(excluded) }
    var includeDraft by rememberSaveable { mutableStateOf("") }
    var excludeDraft by rememberSaveable { mutableStateOf("") }
    val choices = remember(domain, manual, auto) { when (domain) {
        TagDomain.BOTH -> (manual + auto).distinct().sorted()
        TagDomain.MANUAL -> manual
        TagDomain.AUTOMATIC -> auto
    } }
    AlertDialog(
        shape = MaterialTheme.shapes.medium,
        onDismissRequest = onClose, title = { Text(stringResource(R.string.lib_filters_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel(stringResource(R.string.lib_sort))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Sort.values().forEach { option ->
                        FilterChip(sort == option, { sort = option }, { Text(sortLabel(option)) }, shape = MaterialTheme.shapes.extraSmall)
                    }
                }
                SectionLabel(stringResource(R.string.lib_domain))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TagDomain.values().forEach { option ->
                        FilterChip(domain == option, { domain = option }, { Text(domainLabel(option)) }, shape = MaterialTheme.shapes.extraSmall)
                    }
                }
                FilterChip(imageText, { imageText = !imageText },
                    { Text(stringResource(R.string.org_image_text)) }, shape = MaterialTheme.shapes.extraSmall)
                Text(stringResource(R.string.org_namespace_help), style = MaterialTheme.typography.bodySmall)
                TagEntry(stringResource(R.string.lib_include), include, includeDraft, choices, { include = it }, { includeDraft = it })
                TagEntry(stringResource(R.string.lib_exclude), exclude, excludeDraft, choices, { exclude = it }, { excludeDraft = it })
                TextButton(onClick = {
                    sort = Sort.ADDED; domain = TagDomain.BOTH; imageText = true
                    include = emptyList(); exclude = emptyList(); includeDraft = ""; excludeDraft = ""
                }) { Text(stringResource(R.string.lib_reset)) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(sort, domain, include.plusTag(includeDraft), exclude.plusTag(excludeDraft), imageText) }) {
                Text(stringResource(R.string.lib_apply))
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.lib_cancel)) } }
    )
}
