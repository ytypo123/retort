package app.reactiondrawer.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class UpgradeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun existingVersionOneAndTwoDatabasesMigrateInPlace() {
        for (version in listOf(1, 2)) {
            val databaseName = "upgrade-${UUID.randomUUID()}.db"
            val path = context.getDatabasePath(databaseName)
            path.parentFile?.mkdirs()
            val schema = instrumentation.context.assets.open("app.reactiondrawer.data.DrawerDatabase/$version.json")
                .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
            try {
                SQLiteDatabase.openOrCreateDatabase(path, null).use { old ->
                    val entities = schema.getJSONArray("entities")
                    for (i in 0 until entities.length()) {
                        val entity = entities.getJSONObject(i)
                        val name = entity.getString("tableName")
                        old.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", name))
                        val indices = entity.optJSONArray("indices") ?: continue
                        for (j in 0 until indices.length()) {
                            old.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", name))
                        }
                    }
                    val views = schema.getJSONArray("views")
                    for (i in 0 until views.length()) {
                        val view = views.getJSONObject(i)
                        old.execSQL(view.getString("createSql").replace("\${VIEW_NAME}", view.getString("viewName")))
                    }
                    val setup = schema.getJSONArray("setupQueries")
                    for (i in 0 until setup.length()) old.execSQL(setup.getString(i))
                    old.version = version
                    val source = ContentValues().apply {
                        put("id", 7L); put("title", "A saved note"); put("description", "Keep this")
                        put("dateAdded", 12345L); put("inbox", 1)
                    }
                    old.insertOrThrow("items", null, source)
                    old.execSQL("INSERT INTO item_tags(itemId,name) VALUES(7,'series:test')")
                    old.execSQL("INSERT INTO share_events(token,itemId,sharedAt) VALUES('old-event',7,12346)")
                    if (version == 2) {
                        old.execSQL("INSERT INTO collections(id,name,search) VALUES(5,'My saved set',NULL)")
                        old.execSQL("INSERT INTO collection_members(collectionId,itemId) VALUES(5,7)")
                    }
                }
                val database = Room.databaseBuilder(context, DrawerDatabase::class.java, databaseName)
                    .addMigrations(migrateDrawerTo2, migrateDrawerTo3).build()
                try {
                    val library = Library(context, database, File(context.cacheDir, "unused"))
                    val item = requireNotNull(library.get(7L))
                    assertEquals("Keep this", item.description)
                    assertEquals(listOf("series:test"), item.tags)
                    assertEquals(1, item.shareCount)
                    if (version == 2) assertEquals(item.id, library.searchPage(collectionId = 5).items.single().id)
                    assertEquals(3, database.openHelper.writableDatabase.version)
                } finally { database.close() }
            } finally { context.deleteDatabase(databaseName) }
        }
    }
}
