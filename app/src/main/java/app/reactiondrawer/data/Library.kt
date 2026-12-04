package app.reactiondrawer.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.Room
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteDatabase
import app.reactiondrawer.transfer.MediaTransfer
import app.reactiondrawer.transfer.PreparedTransfer
import app.reactiondrawer.transfer.TransferOptions
import app.reactiondrawer.transfer.TransferFormat
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale

internal const val EXAMPLE_LIBRARY_TAG = "library:retort-test"

/** Calls do disk I/O. Use a background thread and retain item IDs rather than stale file handles. */
class Library internal constructor(
    private val context: Context,
    private val database: DrawerDatabase,
    private val blobDirectory: File
) {
    constructor(context: Context) : this(
        context.applicationContext, sharedDatabase(context.applicationContext),
        File(context.applicationContext.filesDir, "media")
    )

    private val dao get() = database.catalog()

    companion object {
        // One lock covers both file changes and SQLite transactions, including full restores.
        private val lock = Any()
        private var shared: DrawerDatabase? = null
        private fun sharedDatabase(context: Context): DrawerDatabase = synchronized(lock) {
            shared ?: Room.databaseBuilder(context, DrawerDatabase::class.java, "drawer.db")
                .addMigrations(migrateDrawerTo2, migrateDrawerTo3)
                .addCallback(object : androidx.room.RoomDatabase.Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        val blobs = File(context.filesDir, "media")
                        val files = blobs.listFiles() ?: return
                        val live = mutableSetOf<String>()
                        db.query("SELECT DISTINCT hash FROM items WHERE hash IS NOT NULL").use { cursor ->
                            while (cursor.moveToNext()) live.add(cursor.getString(0))
                        }
                        // A killed import or restore may leave a partial stage or an unpublished blob.
                        val digest = Regex("[0-9a-f]{64}")
                        for (file in files) {
                            when {
                                file.isDirectory && file.name.startsWith(".restore-") -> file.deleteRecursively()
                                file.isFile && file.name.endsWith(".part") -> file.delete()
                                file.isFile && digest.matches(file.name) && file.name !in live -> file.delete()
                            }
                        }
                    }
                }).build().also { shared = it }
        }
    }

    fun search(
        query: String = "", include: Set<String> = emptySet(), exclude: Set<String> = emptySet(),
        inboxOnly: Boolean = false, sort: Sort = Sort.ADDED, domain: TagDomain = TagDomain.BOTH
    ): List<Item> = synchronized(lock) {
        readItems(selection(query, include, exclude, inboxOnly, sort, domain))
    }

    fun searchPage(
        query: String = "", include: Set<String> = emptySet(), exclude: Set<String> = emptySet(),
        inboxOnly: Boolean = false, sort: Sort = Sort.ADDED, domain: TagDomain = TagDomain.BOTH,
        limit: Int = 60, offset: Int = 0, imageText: Boolean = true, collectionId: Long? = null,
        exampleOnly: Boolean = false
    ): LibraryPage = synchronized(lock) {
        require(limit > 0 && offset >= 0)
        val filter = selection(query, include, exclude, inboxOnly, sort, domain, imageText, collectionId, exampleOnly)
        val items = readItems(filter, limit, offset)
        val total = if (items.size < limit && (offset == 0 || items.isNotEmpty())) {
            offset + items.size
        } else {
            val sql = "SELECT count(*) FROM items i ${filter.where}"
            dao.countItems(SimpleSQLiteQuery(sql, filter.args.toTypedArray()))
        }
        LibraryPage(items, total)
    }

    private data class Selection(val where: String, val args: List<Any>, val order: String)

    private fun selection(
        query: String, include: Set<String>, exclude: Set<String>, inboxOnly: Boolean, sort: Sort,
        domain: TagDomain, imageText: Boolean = true, collectionId: Long? = null, exampleOnly: Boolean = false
    ): Selection {
        val predicates = mutableListOf("i.id NOT IN (SELECT itemId FROM removed_originals)")
        val args = mutableListOf<Any>()
        if (exampleOnly) {
            predicates += "i.id IN (SELECT itemId FROM item_tags WHERE name = ?)"
            args.add(EXAMPLE_LIBRARY_TAG)
        }
        if (collectionId != null) {
            val collection = dao.collection(collectionId)?.toCollection()
            val saved = collection?.search
            if (collection == null) {
                predicates += "0"
            } else if (saved == null) {
                val manual = "i.id IN (SELECT itemId FROM collection_members WHERE collectionId = ?)"
                args.add(collectionId)
                val rule = dao.collectionRule(collectionId)
                if (rule == null) predicates += manual
                else {
                    val matching = mutableListOf<String>()
                    addTagFilters(setOf(rule), true, TagDomain.BOTH.table(), matching, args)
                    predicates += "($manual OR ${matching.single()})"
                }
            } else {
                val base = selection(saved.text, saved.include, saved.exclude, saved.inbox, saved.sort,
                    saved.domain, saved.imageText)
                if (base.where.isNotEmpty()) predicates += base.where.removePrefix(" WHERE ")
                args.addAll(base.args)
            }
        }
        val tagTable = domain.table()
        if (inboxOnly) predicates += "i.inbox = 1"
        for (term in query.take(500).trim().split(Regex("\\s+")).filter(String::isNotEmpty).take(30)) {
            if (term.startsWith("sha256:", ignoreCase = true)) {
                predicates += "i.hash = ?"
                args.add(term.substringAfter(':').lowercase(Locale.ROOT))
                continue
            }
            if (term.startsWith("filename:", ignoreCase = true) && term.length > 9) {
                predicates += "i.id IN (SELECT itemId FROM filenames WHERE instr(lower(name), lower(?)) > 0)"
                args.add(term.substring(9))
                continue
            }
            val recognized = if (imageText) {
                " OR i.hash IN (SELECT hash FROM image_index WHERE instr(lower(recognized), lower(?)) > 0)"
            } else ""
            predicates += """(instr(lower(i.title), lower(?)) > 0 OR instr(lower(i.description), lower(?)) > 0
                OR EXISTS (SELECT 1 FROM sources s WHERE s.itemId = i.id AND (
                  instr(lower(s.title), lower(?)) > 0 OR instr(lower(s.text), lower(?)) > 0 OR
                  instr(lower(s.url), lower(?)) > 0 OR instr(lower(s.app), lower(?)) > 0))
                OR i.id IN (SELECT itemId FROM filenames WHERE instr(lower(name), lower(?)) > 0)
                OR i.id IN (SELECT t.itemId FROM $tagTable t WHERE instr(lower(t.name), lower(?)) > 0)$recognized)"""
            repeat(if (imageText) 9 else 8) { args.add(term) }
        }
        addTagFilters(include, true, tagTable, predicates, args)
        addTagFilters(exclude, false, tagTable, predicates, args)
        val order = when (sort) {
            Sort.ADDED -> "i.dateAdded DESC, i.id DESC"
            Sort.LAST_SHARED -> "lastShared DESC, i.dateAdded DESC, i.id DESC"
            Sort.SHARE_COUNT -> "shareCount DESC, lastShared DESC, i.dateAdded DESC, i.id DESC"
        }
        val where = if (predicates.isEmpty()) "" else predicates.joinToString(" AND ", " WHERE ")
        return Selection(where, args, order)
    }

    private fun addTagFilters(tags: Set<String>, required: Boolean, table: String,
        predicates: MutableList<String>, args: MutableList<Any>) {
        val normalized = normalizeTags(tags).take(100)
        val exact = normalized.filterNot { it.endsWith(":*") }
        val namespaces = normalized.filter { it.endsWith(":*") }
        val operator = if (required) "IN" else "NOT IN"
        if (exact.isNotEmpty()) {
            val values = exact.joinToString(",") { "?" }
            val all = if (required) " GROUP BY itemId HAVING count(DISTINCT name) = ?" else ""
            predicates += "i.id $operator (SELECT itemId FROM $table WHERE name IN ($values)$all)"
            args.addAll(exact)
            if (required) args.add(exact.size)
        }
        for (namespace in namespaces) {
            predicates += "i.id $operator (SELECT itemId FROM $table WHERE instr(name, ?) = 1)"
            args.add(namespace.dropLast(1))
        }
    }

    fun collections(): List<DrawerCollection> = synchronized(lock) {
        dao.collections().map(CollectionRow::toCollection)
    }

    fun createCollection(name: String, search: SavedSearch? = null, members: Set<Long> = emptySet()): Long = synchronized(lock) {
        val title = name.trim()
        require(title.isNotEmpty() && title.length <= 100)
        require(search == null || members.isEmpty())
        val encoded = search?.encode()?.also { SavedSearch.decode(it) }
        database.runInTransaction<Long> {
            val id = dao.insertCollection(CollectionRow(name = title, search = encoded))
            dao.addMembers(members.map { CollectionMember(id, it) })
            id
        }
    }

    fun renameCollection(id: Long, name: String) = synchronized(lock) {
        val title = name.trim()
        require(title.isNotEmpty() && title.length <= 100)
        dao.renameCollection(id, title)
    }

    fun deleteCollection(id: Long) = synchronized(lock) { dao.deleteCollection(id) }

    fun changeMembers(id: Long, items: Set<Long>, add: Boolean) = synchronized(lock) {
        require(dao.collection(id)?.let { it.search == null } == true)
        database.runInTransaction {
            if (add) dao.addMembers(items.map { CollectionMember(id, it) })
            else items.chunked(500).forEach { dao.removeMembers(id, it) }
        }
    }

    fun pendingImages(minDate: Long = 0) = synchronized(lock) { dao.pendingIndex(minDate, 16) }
    fun indexProgress() = synchronized(lock) { IndexProgress(dao.indexedTotal(), dao.imageTotal()) }
    fun imageFile(target: IndexTarget) = File(blobDirectory, target.hash)

    internal fun saveImageIndex(result: IndexedImage) = synchronized(lock) {
        if (dao.references(result.hash) > 0) dao.saveIndex(result)
    }

    fun suggestions(item: Item): OrganizerSuggestions? = synchronized(lock) {
        if (dao.suggestionDismissed(item.id)) return@synchronized null
        val recognized = item.file?.name?.let(dao::indexed)?.recognized.orEmpty()
        val sourceText = item.sources.joinToString(" ") { "${it.title} ${it.text}" }
        val words = " " + (recognized + " " + sourceText).lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim() + " "
        val tags = tags().asSequence().filterNot { it in item.tags }.filter {
            val value = it.substringAfter(':').replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
            value.length >= 3 && " $value " in words
        }.take(6).toList()
        val description = if (item.description.isBlank()) {
            recognized.ifBlank { item.sources.firstNotNullOfOrNull { it.text.takeIf(String::isNotBlank) }.orEmpty() }
                .trim().take(1500).takeUnless(String::isBlank)
        } else null
        if (tags.isEmpty() && description == null) null else OrganizerSuggestions(recognized, tags, description)
    }

    fun dismissSuggestions(id: Long) = synchronized(lock) { dao.dismissSuggestion(DismissedSuggestion(id)) }

    fun applySuggestions(id: Long, description: String?, tags: Set<String>) = synchronized(lock) {
        database.runInTransaction {
            val item = requireNotNull(dao.item(id))
            if (description != null && item.description.isBlank()) dao.updateItem(item.copy(description = description))
            insertTags(id, tags)
            dao.dismissSuggestion(DismissedSuggestion(id))
        }
    }

    fun similarItems(item: Item, laterOnly: Boolean = false): List<Item> = synchronized(lock) {
        val hash = item.file?.name ?: return@synchronized emptyList()
        val current = dao.indexed(hash) ?: return@synchronized emptyList()
        val fingerprint = current.fingerprint ?: return@synchronized emptyList()
        fun caption(text: String) = text.lowercase(Locale.ROOT).replace(Regex("\\W+"), "")
        val expected = caption(current.recognized)
        dao.similarityCandidates(item.id, hash).filter { !laterOnly || it.itemId > item.id }.mapNotNull { candidate ->
            val distance = java.lang.Long.bitCount(fingerprint xor candidate.fingerprint)
            if (distance <= 6 && kotlin.math.abs(current.aspect - candidate.aspect) < 0.08 &&
                expected == caption(candidate.recognized)) candidate.itemId to distance else null
        }.sortedBy { it.second }.take(12).mapNotNull { get(it.first) }
    }

    fun groupVariants(name: String, a: Long, b: Long) = synchronized(lock) {
        database.runInTransaction {
            createCollection(name, members = setOf(a, b))
            dismissSimilarPair(a, b)
        }
    }

    fun dismissSimilarPair(a: Long, b: Long) = synchronized(lock) {
        require(a != b)
        dao.dismissSimilarity(SimilarityDismissal(minOf(a, b), maxOf(a, b)))
    }

    fun get(id: Long): Item? = synchronized(lock) {
        readItems(Selection("WHERE i.id = ? AND i.id NOT IN (SELECT itemId FROM removed_originals)", listOf(id), "i.id")).firstOrNull()
    }

    fun tags(domain: TagDomain = TagDomain.MANUAL): List<String> = synchronized(lock) {
        dao.tagNames(SimpleSQLiteQuery("SELECT DISTINCT name FROM ${domain.table()} ORDER BY name"))
    }

    fun update(id: Long, title: String, description: String, tags: Set<String>) = synchronized(lock) {
        database.runInTransaction {
            val row = requireNotNull(dao.item(id)) { "Item no longer exists" }
            dao.updateItem(row.copy(title = title.trim(), description = description))
            dao.clearTags(id)
            insertTags(id, tags)
        }
    }

    fun addTags(ids: Set<Long>, tags: Set<String>) = synchronized(lock) {
        database.runInTransaction { for (id in ids) insertTags(id, tags) }
    }

    fun review(ids: Set<Long>) = synchronized(lock) {
        database.runInTransaction { ids.chunked(500).forEach(dao::review) }
    }

    /** Delete explicitly selected items, retaining unselected remixes and their family. */
    fun remove(id: Long, expectedRemixCount: Int? = null) = synchronized(lock) {
        require(expectedRemixCount == null || dao.remixCount(id) == expectedRemixCount) { "Linked remixes changed" }
        removeAll(setOf(id))
    }

    fun removeAll(ids: Set<Long>) = synchronized(lock) {
        val hashes = database.runInTransaction<List<String>> {
            val items = ids.mapNotNull(dao::item).filterNot { dao.isRemoved(it.id) }.sortedBy { it.parentId == null }
            for (item in items) {
                if (dao.remixCount(item.id) > 0) {
                    dao.markRemoved(RemovedOriginal(item.id))
                    dao.updateItem(item.copy(hash = null, mime = null, inbox = false, description = ""))
                    dao.clearTags(item.id)
                    dao.clearSources(item.id)
                    dao.clearFilenames(item.id)
                    dao.clearShares(item.id)
                    dao.clearMemberships(item.id)
                } else dao.remove(item.id)
            }
            dao.clearEmptyFamilies()
            items.mapNotNull { it.hash }.distinct()
        }
        hashes.forEach(::deleteIfUnreferenced)
    }

    fun versions(item: Item): List<Item> = synchronized(lock) {
        val family = item.parentId ?: item.id
        readItems(Selection("""WHERE (i.id = ? OR i.parentId = ?) AND i.id != ?
            AND i.id NOT IN (SELECT itemId FROM removed_originals)""", listOf(family, family, item.id), "i.dateAdded, i.id"))
    }

    fun collectionRule(id: Long): String = synchronized(lock) { dao.collectionRule(id).orEmpty() }

    fun setCollectionRule(id: Long, value: String) = synchronized(lock) {
        require(dao.collection(id)?.let { it.search == null } == true)
        val tag = value.trim().lowercase(Locale.ROOT)
        if (tag.isEmpty()) dao.clearCollectionRule(id) else dao.setCollectionRule(CollectionRule(id, tag.take(150)))
    }

    fun duplicateItems(offset: Int): Pair<List<Item>, Int> = synchronized(lock) {
        val ids = dao.duplicateScanIds(40, offset)
        ids.mapNotNull(::get).filter { similarItems(it, laterOnly = true).isNotEmpty() } to ids.size
    }

    /** Supports any image or video recognized by the device. Copies bytes while the URI grant is live. */
    fun importImage(uri: Uri, source: Source, attachTo: Long? = null): Long = importImageResult(uri, source, attachTo).id

    fun importImageResult(uri: Uri, source: Source, attachTo: Long? = null): ImportDecision = synchronized(lock) {
        require(uri.scheme == "content" || uri.scheme == "file") { "Use a local media URI" }
        val filename = displayName(uri)
        val incoming = if (source.title.isBlank()) source.copy(title = filename.orEmpty()) else source
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open media")
        withBlob(input, null) { hash, mime ->
            val link = attachTo?.let {
                requireNotNull(dao.item(it)) { "Item no longer exists" }.also { row ->
                    require(row.hash == null && row.parentId == null) { "Only a link or a note can receive an original" }
                }
            }
            val duplicate = dao.original(hash)
            val id = when {
                duplicate != null && link != null -> {
                    mergeLink(link, duplicate)
                    duplicate.id
                }
                duplicate != null -> duplicate.id
                link != null -> {
                    dao.updateItem(link.copy(hash = hash, mime = mime))
                    link.id
                }
                else -> dao.insertItem(ItemRow(title = incoming.title.ifBlank { source.text.lineSequence().firstOrNull().orEmpty() },
                    dateAdded = System.currentTimeMillis(), hash = hash, mime = mime))
            }
            rememberSource(id, incoming)
            filename?.takeIf { it.isNotBlank() }?.let { dao.addFilename(Filename(id, it)) }
            if (mime.startsWith("image/")) dao.queueIndex(IndexedImage(hash, "", null, -1.0))
            val disposition = when {
                link != null -> ImportDisposition.ATTACHED
                duplicate != null -> ImportDisposition.MATCHED
                else -> ImportDisposition.ADDED
            }
            ImportDecision(id, disposition)
        }
    }

    internal fun writeTransfer(ids: List<Long>, options: TransferOptions, format: TransferFormat, output: OutputStream) =
        synchronized(lock) {
            val items = ids.distinct().map { requireNotNull(get(it)) }
            when (format) {
                TransferFormat.PNG -> MediaTransfer.writePng(items.single(), options, output)
                TransferFormat.MP4 -> MediaTransfer.writeMp4(items.single(), options, output)
                TransferFormat.ZIP -> MediaTransfer.writeBundle(items, options, output, context.cacheDir)
            }
        }

    internal fun importTransfer(transfer: PreparedTransfer, options: TransferOptions): Pair<Int, Int> = synchronized(lock) {
        val hashes = mutableSetOf<String>()
        try {
            database.runInTransaction<Pair<Int, Int>> {
                var added = 0
                var matched = 0
                for (entry in transfer.items) {
                    val metadata = entry.metadata.choose(options)
                    val original = dao.original(entry.hash)
                    val title = metadata.title.ifBlank { metadata.filenames.firstOrNull().orEmpty() }
                    val id = if (original == null) {
                        hashes += entry.hash
                        withBlob(entry.file.inputStream(), entry.mime) { hash, mime ->
                            require(hash == entry.hash)
                            if (mime.startsWith("image/")) dao.queueIndex(IndexedImage(hash, "", null, -1.0))
                            dao.insertItem(ItemRow(title = title, description = metadata.description,
                                dateAdded = System.currentTimeMillis(), hash = hash, mime = mime))
                        }.also { added++ }
                    } else {
                        val updated = original.copy(title = original.title.ifBlank { title },
                            description = original.description.ifBlank { metadata.description })
                        if (original != updated) dao.updateItem(updated)
                        original.id.also { matched++ }
                    }
                    insertTags(id, metadata.tags)
                    metadata.sources.forEach { rememberSource(id, it) }
                    metadata.filenames.filter(String::isNotBlank).forEach { dao.addFilename(Filename(id, it)) }
                }
                added to matched
            }
        } catch (failure: Exception) {
            hashes.forEach(::deleteIfUnreferenced)
            throw failure
        }
    }

    fun importLink(source: Source): Long = importLinkResult(source).id

    fun importLinkResult(source: Source): ImportDecision = synchronized(lock) {
        require(source.url.isNotBlank() || source.title.isNotBlank() || source.text.isNotBlank()) { "Empty share" }
        database.runInTransaction<ImportDecision> {
            val existing = source.url.takeIf { it.isNotBlank() }?.let(dao::byUrl)
            val id = existing?.id ?: dao.insertItem(
                ItemRow(title = source.title.ifBlank { source.text.lineSequence().firstOrNull().orEmpty().ifBlank { source.url } },
                    dateAdded = System.currentTimeMillis())
            )
            rememberSource(id, source)
            ImportDecision(id, if (existing == null) ImportDisposition.ADDED else ImportDisposition.MATCHED)
        }
    }

    fun saveRemix(
        parentId: Long, title: String, recipe: String, rendered: File, mime: String, remixId: Long? = null
    ): Long = synchronized(lock) {
        val parent = requireNotNull(dao.item(parentId)) { "Original no longer exists" }
        val family = parent.parentId ?: parent.id
        val sourceRemoved = parent.parentId != null && dao.isRemoved(family)
        require(parent.hash != null && parent.mime?.startsWith("image/") == true &&
            (parent.parentId == null || sourceRemoved)) { "Choose an original image" }
        val existing = remixId?.let {
            requireNotNull(dao.item(it)) { "Remix no longer exists" }.also { row ->
                require(row.parentId == family && !sourceRemoved) { "Original does not match this remix" }
            }
        }
        val id = withBlob(rendered.inputStream(), mime) { hash, type ->
            val row = existing ?: ItemRow(title = title, dateAdded = System.currentTimeMillis(), parentId = family)
            val edited = row.copy(title = title, hash = hash, mime = type, recipe = recipe)
            dao.queueIndex(IndexedImage(hash, "", null, -1.0))
            if (existing == null) {
                val newId = dao.insertItem(edited)
                insertTags(newId, dao.itemTags(parentId))
                dao.sources(parentId).forEach { rememberSource(newId, it.source) }
                newId
            } else {
                dao.updateItem(edited)
                existing.id
            }
        }
        existing?.hash?.let(::deleteIfUnreferenced)
        id
    }

    /** The chooser callback supplies one token per launch, so a repeated broadcast counts once. */
    fun recordShare(id: Long, token: String) = synchronized(lock) {
        require(token.isNotBlank())
        if (!dao.isRemoved(id) && dao.item(id) != null) dao.insertShare(ShareEvent(token, id, System.currentTimeMillis()))
    }

    fun backup(out: OutputStream) = synchronized(lock) {
        LibraryBackup.write(database.openHelper.writableDatabase, blobDirectory, out)
    }

    fun restore(input: InputStream) = synchronized(lock) {
        LibraryBackup.restore(database.openHelper.writableDatabase, blobDirectory, input)
    }

    private fun readItems(filter: Selection, limit: Int? = null, offset: Int = 0): List<Item> {
        val paging = if (limit == null) "" else " LIMIT ? OFFSET ?"
        val args = if (limit == null) filter.args else filter.args + listOf(limit, offset)
        val sql = """SELECT i.*, (SELECT count(*) FROM share_events e WHERE e.itemId = i.id) AS shareCount,
            (SELECT max(sharedAt) FROM share_events e WHERE e.itemId = i.id) AS lastShared,
            (SELECT count(*) FROM items child WHERE child.parentId = i.id) AS remixCount
            FROM items i ${filter.where} ORDER BY ${filter.order}$paging"""
        val rows = dao.search(SimpleSQLiteQuery(sql, args.toTypedArray()))
        val ids = rows.map { it.row.id }.chunked(500)
        val filenames = ids.flatMap(dao::filenames).groupBy({ it.itemId }, { it.name })
        val facts = ids.flatMap(dao::facts).groupBy({ it.itemId }, { it.name })
        return rows.map { result ->
            val row = result.row
            Item(row.id, row.title, row.description, row.dateAdded, row.inbox, result.tags.sorted(),
                result.sources.sortedBy { it.id }.map { it.source }, row.hash?.let { File(blobDirectory, it) },
                row.mime, row.parentId, row.recipe, result.shareCount, result.lastShared, facts[row.id].orEmpty().sorted(),
                result.remixCount, filenames[row.id].orEmpty())
        }
    }

    private fun displayName(uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null
            }
        }.getOrNull()
    }

    private fun rememberSource(id: Long, source: Source) {
        if (source != Source() && dao.sources(id).none { it.source == source }) dao.insertSource(SourceRow(itemId = id, source = source))
    }

    private fun mergeLink(link: ItemRow, original: ItemRow) {
        dao.sources(link.id).forEach { rememberSource(original.id, it.source) }
        insertTags(original.id, dao.itemTags(link.id))
        dao.moveShares(link.id, original.id)
        dao.moveMembers(link.id, original.id)
        val title = original.title.ifBlank { link.title }
        val alternateTitle = link.title.takeIf { value ->
            value.isNotBlank() && value != title && dao.sources(original.id).none { it.source.title == value || it.source.url == value }
        }
        // Preserve a manually renamed link in the notes, without attributing the edit to a source app.
        val description = listOfNotNull(original.description, alternateTitle, link.description)
            .filter(String::isNotBlank).distinct().joinToString("\n\n")
        dao.updateItem(original.copy(title = title, description = description,
            dateAdded = minOf(original.dateAdded, link.dateAdded), inbox = original.inbox || link.inbox))
        dao.remove(link.id)
    }

    private fun insertTags(id: Long, names: Collection<String>) {
        dao.insertTags(normalizeTags(names).map { TagRow(id, it) })
    }

    private fun normalizeTags(names: Collection<String>) = names.map { it.trim().lowercase(Locale.ROOT) }.filter(String::isNotEmpty).toSet()

    private fun TagDomain.table() = when (this) {
        TagDomain.MANUAL -> "item_tags"
        TagDomain.AUTOMATIC -> "automatic_tags"
        TagDomain.BOTH -> "(SELECT itemId,name FROM item_tags UNION ALL SELECT itemId,name FROM automatic_tags)"
    }

    private fun deleteIfUnreferenced(hash: String) {
        if (dao.references(hash) == 0) {
            dao.removeIndex(hash)
            File(blobDirectory, hash).delete()
        }
    }

    /** Publish the immutable blob before committing its reference. Failed commits undo new files. */
    private fun <T> withBlob(input: InputStream, expectedMime: String?, action: (String, String) -> T): T {
        var staged: File? = null
        try {
            val hash = input.use { stream ->
                database.openHelper.writableDatabase // Recover abandoned files before staging this import.
                if (!blobDirectory.isDirectory && !blobDirectory.mkdirs()) throw IOException("Cannot create media directory")
                val temp = File.createTempFile("incoming-", ".part", blobDirectory)
                staged = temp
                temp.outputStream().use { output ->
                    val digest = copyAndHash(stream, output)
                    output.fd.sync()
                    digest
                }
            }
            val temp = requireNotNull(staged)
            val mime = detectMediaType(temp)
            require(expectedMime == null || expectedMime == mime) { "Rendered file type does not match" }
            val blob = File(blobDirectory, hash)
            val isNew = !blob.isFile
            if (isNew && !temp.renameTo(blob)) throw IOException("Cannot store media")
            try {
                if (isNew) syncDirectory(blobDirectory)
                return database.runInTransaction<T> { action(hash, mime) }
            } catch (failure: Exception) {
                if (isNew) deleteIfUnreferenced(hash)
                throw failure
            }
        } finally {
            staged?.delete()
        }
    }
}
