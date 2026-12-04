package app.reactiondrawer.ui

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import app.reactiondrawer.data.Item
import app.reactiondrawer.data.Library
import app.reactiondrawer.data.Sort
import app.reactiondrawer.data.TagDomain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal data class BrowseQuery(
    val text: String, val include: Set<String>, val exclude: Set<String>,
    val inbox: Boolean, val sort: Sort, val domain: TagDomain,
    val imageText: Boolean, val collectionId: Long?, val exampleOnly: Boolean
)

internal data class BrowseResults(
    val items: List<Item> = emptyList(),
    val total: Int = 0,
    val loading: Boolean = true,
    val failed: Boolean = false
)

@Composable
internal fun rememberBrowseResults(
    library: Library, query: BrowseQuery, revision: Int, refreshKey: Int,
    grid: LazyGridState, browsing: Boolean, retry: Int
): State<BrowseResults> {
    val active by rememberUpdatedState(browsing)
    val attempt by rememberUpdatedState(retry)
    val results = remember(library, query) { mutableStateOf(BrowseResults()) }
    LaunchedEffect(library, query, revision, refreshKey) {
        results.value = BrowseResults()
        if (query.text.isNotEmpty()) delay(120)
        var offset = 0
        while (true) {
            // The detail screen may cover the grid. Resume loading when it becomes visible.
            snapshotFlow {
                active && (offset == 0 || (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >= offset - 10)
            }.first { it }
            results.value = results.value.copy(loading = true, failed = false)
            val result = try {
                withContext(Dispatchers.IO) {
                    library.searchPage(query.text, query.include, query.exclude, query.inbox, query.sort,
                        query.domain, limit = 60, offset = offset, imageText = query.imageText, collectionId = query.collectionId,
                        exampleOnly = query.exampleOnly)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                val failedAttempt = attempt
                results.value = results.value.copy(loading = false, failed = true)
                snapshotFlow { attempt }.first { it != failedAttempt }
                continue
            }
            val rows = if (offset == 0) result.items else results.value.items + result.items
            results.value = BrowseResults(items = rows, total = result.total, loading = false)
            offset += result.items.size
            if (result.items.isEmpty() || offset >= result.total) break
        }
    }
    return results
}
