package app.reactiondrawer.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject

data class SavedSearch(
    val text: String = "",
    val include: Set<String> = emptySet(),
    val exclude: Set<String> = emptySet(),
    val sort: Sort = Sort.ADDED,
    val domain: TagDomain = TagDomain.BOTH,
    val imageText: Boolean = true,
    val inbox: Boolean = false
) {
    internal fun encode() = JSONObject().put("text", text).put("include", JSONArray(include.toList()))
        .put("exclude", JSONArray(exclude.toList())).put("sort", sort.name).put("domain", domain.name)
        .put("imageText", imageText).put("inbox", inbox).toString()

    internal companion object {
        fun decode(encoded: String): SavedSearch = JSONObject(encoded).let { data ->
            fun tags(key: String): Set<String> {
                val array = data.getJSONArray(key)
                require(array.length() <= 100)
                return (0 until array.length()).map(array::getString).toSet()
            }
            val text = data.getString("text")
            require(text.length <= 500)
            SavedSearch(text, tags("include"), tags("exclude"), Sort.valueOf(data.getString("sort")),
                TagDomain.valueOf(data.getString("domain")), data.getBoolean("imageText"), data.optBoolean("inbox"))
        }
    }
}

data class DrawerCollection(val id: Long, val name: String, val search: SavedSearch?)

@Entity(tableName = "collections")
internal data class CollectionRow(@PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String, val search: String?) {
    fun toCollection() = DrawerCollection(id, name, search?.let(SavedSearch::decode))
}

@Entity(tableName = "collection_members", primaryKeys = ["collectionId", "itemId"],
    foreignKeys = [
        ForeignKey(entity = CollectionRow::class, parentColumns = ["id"], childColumns = ["collectionId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = ItemRow::class, parentColumns = ["id"], childColumns = ["itemId"], onDelete = ForeignKey.CASCADE)
    ], indices = [Index("itemId")])
internal data class CollectionMember(val collectionId: Long, val itemId: Long)

// A negative aspect marks an imported image whose analysis has not run yet.
@Entity(tableName = "image_index")
internal data class IndexedImage(@PrimaryKey val hash: String, val recognized: String,
    val fingerprint: Long?, val aspect: Double)

@Entity(tableName = "dismissed_suggestions", foreignKeys = [
    ForeignKey(entity = ItemRow::class, parentColumns = ["id"], childColumns = ["itemId"], onDelete = ForeignKey.CASCADE)
])
internal data class DismissedSuggestion(@PrimaryKey val itemId: Long)

data class IndexTarget(val hash: String, val mime: String)
data class IndexProgress(val indexed: Int, val total: Int)
data class OrganizerSuggestions(val recognized: String, val tags: List<String>, val description: String?)
internal data class SimilarityRow(val itemId: Long, val recognized: String, val fingerprint: Long,
    val aspect: Double)

@Entity(tableName = "similarity_dismissals", primaryKeys = ["firstId", "secondId"],
    foreignKeys = [
        ForeignKey(entity = ItemRow::class, parentColumns = ["id"], childColumns = ["firstId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = ItemRow::class, parentColumns = ["id"], childColumns = ["secondId"], onDelete = ForeignKey.CASCADE)
    ], indices = [Index("secondId")])
internal data class SimilarityDismissal(val firstId: Long, val secondId: Long)

internal val migrateDrawerTo2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS collections (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, search TEXT)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS collection_members
            (collectionId INTEGER NOT NULL, itemId INTEGER NOT NULL, PRIMARY KEY(collectionId, itemId),
            FOREIGN KEY(collectionId) REFERENCES collections(id) ON UPDATE NO ACTION ON DELETE CASCADE,
            FOREIGN KEY(itemId) REFERENCES items(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_collection_members_itemId ON collection_members(itemId)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS image_index
            (hash TEXT NOT NULL PRIMARY KEY, recognized TEXT NOT NULL, fingerprint INTEGER, aspect REAL NOT NULL)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS dismissed_suggestions
            (itemId INTEGER NOT NULL PRIMARY KEY, FOREIGN KEY(itemId) REFERENCES items(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS similarity_dismissals
            (firstId INTEGER NOT NULL, secondId INTEGER NOT NULL, PRIMARY KEY(firstId, secondId),
            FOREIGN KEY(firstId) REFERENCES items(id) ON UPDATE NO ACTION ON DELETE CASCADE,
            FOREIGN KEY(secondId) REFERENCES items(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_similarity_dismissals_secondId ON similarity_dismissals(secondId)")
    }
}
