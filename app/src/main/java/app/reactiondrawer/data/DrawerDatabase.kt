package app.reactiondrawer.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.DatabaseView
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Relation
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.sqlite.db.SupportSQLiteQuery
import java.io.File

data class Source(val title: String = "", val text: String = "", val url: String = "", val app: String = "")

data class Item(
    val id: Long,
    val title: String,
    val description: String,
    val dateAdded: Long,
    val inbox: Boolean,
    val tags: List<String>,
    val sources: List<Source>,
    val file: File?,
    val mime: String?,
    val parentId: Long?,
    val recipe: String?,
    val shareCount: Int,
    val lastShared: Long?,
    val automaticTags: List<String>,
    val remixCount: Int
)

data class LibraryPage(val items: List<Item>, val total: Int)

enum class ImportDisposition { ADDED, MATCHED, ATTACHED }
data class ImportDecision(val id: Long, val disposition: ImportDisposition)

enum class Sort { ADDED, LAST_SHARED, SHARE_COUNT }
enum class TagDomain { BOTH, MANUAL, AUTOMATIC }

@Entity(
    tableName = "items",
    foreignKeys = [ForeignKey(entity = ItemRow::class, parentColumns = ["id"], childColumns = ["parentId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("parentId"), Index("hash"), Index("dateAdded"), Index("inbox")]
)
internal data class ItemRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val description: String = "",
    val dateAdded: Long,
    val inbox: Boolean = true,
    val hash: String? = null,
    val mime: String? = null,
    val parentId: Long? = null,
    val recipe: String? = null
)

@Entity(
    tableName = "sources",
    foreignKeys = [ForeignKey(entity = ItemRow::class, parentColumns = ["id"], childColumns = ["itemId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("itemId"), Index("url")]
)
internal data class SourceRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val itemId: Long,
    @Embedded val source: Source
)

@Entity(
    tableName = "item_tags",
    primaryKeys = ["itemId", "name"],
    foreignKeys = [ForeignKey(entity = ItemRow::class, parentColumns = ["id"], childColumns = ["itemId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("name")]
)
internal data class TagRow(val itemId: Long, val name: String)

@Entity(
    tableName = "share_events",
    foreignKeys = [ForeignKey(entity = ItemRow::class, parentColumns = ["id"], childColumns = ["itemId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("itemId")]
)
internal data class ShareEvent(@PrimaryKey val token: String, val itemId: Long, val sharedAt: Long)

// The view derives searchable file facts from the same metadata used to display an item.
// Split the authority from scheme, path, query, and fragment; never fetch the source URL.
internal const val FILE_FACTS_SQL = """SELECT id AS itemId, 'kind:' || CASE
      WHEN parentId IS NOT NULL THEN 'remix'
      WHEN hash IS NOT NULL THEN 'original'
      WHEN EXISTS (SELECT 1 FROM sources s WHERE s.itemId = items.id AND s.url != '') THEN 'link'
      ELSE 'note' END AS name FROM items
    UNION SELECT id AS itemId, 'format:' || lower(substr(mime, instr(mime, '/') + 1)) AS name
      FROM items WHERE mime IS NOT NULL
    UNION SELECT id AS itemId, 'type:' || lower(substr(mime, 1, instr(mime, '/') - 1)) AS name
      FROM items WHERE mime IS NOT NULL
    UNION SELECT itemId, 'source:' || lower(substr(rest, 1, instr(rest || '/', '/') - 1)) AS name
      FROM (SELECT itemId, replace(replace(substr(url, instr(url, '://') + 3), '?','/'),'#','/') AS rest
        FROM sources WHERE lower(url) LIKE 'https://%' OR lower(url) LIKE 'http://%')
      WHERE rest != '' AND rest NOT LIKE '/%'"""

@DatabaseView(viewName = "automatic_tags", value = FILE_FACTS_SQL)
internal data class FileFact(val itemId: Long, val name: String)

internal data class ItemResult(
    @Embedded val row: ItemRow,
    val shareCount: Int,
    val lastShared: Long?,
    val remixCount: Int,
    @Relation(parentColumn = "id", entityColumn = "itemId", entity = TagRow::class, projection = ["name"])
    val tags: List<String>,
    @Relation(parentColumn = "id", entityColumn = "itemId") val sources: List<SourceRow>
)

@Dao
internal interface CatalogDao {
    @Query("SELECT * FROM collections ORDER BY name COLLATE NOCASE, id") fun collections(): List<CollectionRow>
    @Query("SELECT * FROM collections WHERE id = :id") fun collection(id: Long): CollectionRow?
    @Insert fun insertCollection(collection: CollectionRow): Long
    @Query("UPDATE collections SET name = :name WHERE id = :id") fun renameCollection(id: Long, name: String)
    @Query("DELETE FROM collections WHERE id = :id") fun deleteCollection(id: Long)
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun addMembers(members: List<CollectionMember>)
    @Query("DELETE FROM collection_members WHERE collectionId = :collectionId AND itemId IN (:ids)")
    fun removeMembers(collectionId: Long, ids: List<Long>)
    @Query("INSERT OR IGNORE INTO collection_members(collectionId,itemId) SELECT collectionId,:toId FROM collection_members WHERE itemId = :fromId")
    fun moveMembers(fromId: Long, toId: Long)

    @Query("""SELECT i.hash, min(i.mime) AS mime FROM items i
        WHERE i.mime LIKE 'image/%'
        AND (i.dateAdded >= :minDate OR i.hash IN (SELECT hash FROM image_index WHERE aspect < 0))
        AND i.hash NOT IN (SELECT hash FROM image_index WHERE aspect >= 0)
        GROUP BY i.hash ORDER BY max(i.dateAdded) DESC, i.hash LIMIT :limit""")
    fun pendingIndex(minDate: Long, limit: Int): List<IndexTarget>
    @Query("SELECT count(DISTINCT hash) FROM items WHERE mime LIKE 'image/%'") fun imageTotal(): Int
    @Query("SELECT count(*) FROM image_index WHERE aspect >= 0 AND hash IN (SELECT hash FROM items)") fun indexedTotal(): Int
    @Query("SELECT * FROM image_index WHERE hash = :hash") fun indexed(hash: String): IndexedImage?
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun queueIndex(result: IndexedImage)
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun saveIndex(result: IndexedImage)
    @Query("DELETE FROM image_index WHERE hash = :hash") fun removeIndex(hash: String)
    @Query("SELECT EXISTS(SELECT 1 FROM dismissed_suggestions WHERE itemId = :itemId)")
    fun suggestionDismissed(itemId: Long): Boolean
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun dismissSuggestion(value: DismissedSuggestion)
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun dismissSimilarity(value: SimilarityDismissal)
    @Query("""SELECT i.id AS itemId, ix.recognized, ix.fingerprint, ix.aspect FROM items i
        JOIN image_index ix ON ix.hash = i.hash
        WHERE i.id != :id AND ix.hash != :hash AND ix.fingerprint IS NOT NULL
        AND NOT EXISTS (SELECT 1 FROM similarity_dismissals d
            WHERE d.firstId = min(:id,i.id) AND d.secondId = max(:id,i.id))""")
    fun similarityCandidates(id: Long, hash: String): List<SimilarityRow>

    @Insert fun insertItem(item: ItemRow): Long
    @Update fun updateItem(item: ItemRow)
    @Insert fun insertSource(source: SourceRow)
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun insertTags(tags: List<TagRow>)
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun insertShare(share: ShareEvent)
    @Query("SELECT * FROM items WHERE id = :id") fun item(id: Long): ItemRow?
    @Query("SELECT * FROM items WHERE hash = :hash AND parentId IS NULL ORDER BY id LIMIT 1")
    fun original(hash: String): ItemRow?
    @Query("""SELECT items.* FROM items JOIN sources ON sources.itemId = items.id
              WHERE sources.url = :url AND items.parentId IS NULL
              ORDER BY items.hash IS NULL DESC, items.id LIMIT 1""")
    fun byUrl(url: String): ItemRow?
    @Query("SELECT * FROM sources WHERE itemId = :id ORDER BY id") fun sources(id: Long): List<SourceRow>
    @Query("SELECT name FROM item_tags WHERE itemId = :id") fun itemTags(id: Long): List<String>
    @Query("DELETE FROM item_tags WHERE itemId = :id") fun clearTags(id: Long)
    @Query("UPDATE items SET inbox = 0 WHERE id IN (:ids)") fun review(ids: List<Long>)
    @Query("UPDATE share_events SET itemId = :toId WHERE itemId = :fromId") fun moveShares(fromId: Long, toId: Long)
    @Query("SELECT DISTINCT hash FROM items WHERE hash IS NOT NULL AND (id = :id OR parentId = :id)")
    fun deletionHashes(id: Long): List<String>
    @Query("SELECT count(*) FROM items WHERE parentId = :id") fun remixCount(id: Long): Int
    @Query("DELETE FROM items WHERE id = :id") fun remove(id: Long)
    @Query("SELECT COUNT(*) FROM items WHERE hash = :hash") fun references(hash: String): Int
    @Transaction @RawQuery fun search(query: SupportSQLiteQuery): List<ItemResult>
    @RawQuery fun tagNames(query: SupportSQLiteQuery): List<String>
    @RawQuery fun countItems(query: SupportSQLiteQuery): Int

    // Restrict both inputs before computing the union. Older Android SQLite versions can
    // materialize the entire automatic_tags view even for a one-item detail screen.
    @Query("""WITH selected(id) AS (SELECT id FROM main.items WHERE id IN (:ids)),
        items AS (SELECT * FROM main.items WHERE id IN (SELECT id FROM selected)),
        sources AS (SELECT * FROM main.sources WHERE itemId IN (SELECT id FROM selected)) """ + FILE_FACTS_SQL)
    fun facts(ids: List<Long>): List<FileFact>
}

@Database(entities = [ItemRow::class, SourceRow::class, TagRow::class, ShareEvent::class, CollectionRow::class,
    CollectionMember::class, IndexedImage::class, DismissedSuggestion::class, SimilarityDismissal::class],
    views = [FileFact::class], version = 2, exportSchema = true)
internal abstract class DrawerDatabase : RoomDatabase() {
    abstract fun catalog(): CatalogDao
}
