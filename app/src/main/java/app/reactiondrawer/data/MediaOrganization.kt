package app.reactiondrawer.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "filenames", primaryKeys = ["itemId", "name"], foreignKeys = [
    ForeignKey(entity = ItemRow::class, parentColumns = ["id"], childColumns = ["itemId"], onDelete = ForeignKey.CASCADE)
])
internal data class Filename(val itemId: Long, val name: String)

@Entity(tableName = "removed_originals", foreignKeys = [
    ForeignKey(entity = ItemRow::class, parentColumns = ["id"], childColumns = ["itemId"], onDelete = ForeignKey.CASCADE)
])
internal data class RemovedOriginal(@PrimaryKey val itemId: Long)

@Entity(tableName = "collection_rules", foreignKeys = [
    ForeignKey(entity = CollectionRow::class, parentColumns = ["id"], childColumns = ["collectionId"], onDelete = ForeignKey.CASCADE)
])
internal data class CollectionRule(@PrimaryKey val collectionId: Long, val tag: String)

internal val migrateDrawerTo3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE filenames (itemId INTEGER NOT NULL, name TEXT NOT NULL, PRIMARY KEY(itemId,name),
            FOREIGN KEY(itemId) REFERENCES items(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
        db.execSQL("""CREATE TABLE removed_originals (itemId INTEGER NOT NULL PRIMARY KEY,
            FOREIGN KEY(itemId) REFERENCES items(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
        db.execSQL("""CREATE TABLE collection_rules (collectionId INTEGER NOT NULL PRIMARY KEY, tag TEXT NOT NULL,
            FOREIGN KEY(collectionId) REFERENCES collections(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
    }
}
