package app.reactiondrawer.data

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class LibraryBackupTest {
    private lateinit var room: DrawerDatabase
    private lateinit var db: SupportSQLiteDatabase
    private lateinit var blobs: File
    private lateinit var hash: String
    private val media = byteArrayOf(0, 1, 2, 3, 0, 5)

    @Before fun seedLibrary() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        room = Room.inMemoryDatabaseBuilder(context, DrawerDatabase::class.java).allowMainThreadQueries().build()
        db = room.openHelper.writableDatabase
        blobs = File(context.cacheDir, "backup-test-${UUID.randomUUID()}")
        assertTrue(blobs.mkdir())
        val file = File(blobs, "fixture")
        hash = file.outputStream().use { copyAndHash(media.inputStream(), it) }
        assertTrue(file.renameTo(File(blobs, hash)))

        val insert = "INSERT INTO items (id,title,description,dateAdded,inbox,hash,mime,parentId,recipe) VALUES"
        db.execSQL("$insert (1,'First','Long description',123,0,?,'image/gif',NULL,NULL)", arrayOf(hash))
        db.execSQL("$insert (2,'Remix','Variant',456,1,?,'image/gif',1,'original size')", arrayOf(hash))
        db.execSQL("$insert (3,'Link','Note',789,1,NULL,NULL,NULL,NULL)")
        db.execSQL("INSERT INTO sources (id,itemId,title,text,url,app) VALUES (11,3,'Subject','Caption','https://example.org/post','sender')")
        db.execSQL("INSERT INTO item_tags (itemId,name) VALUES (1,'reaction:yes')")
        db.execSQL("INSERT INTO share_events (token,itemId,sharedAt) VALUES ('share-token',2,987)")
    }

    @After fun cleanup() {
        room.close()
        blobs.deleteRecursively()
    }

    @Test fun roundTripRestoresEveryTableAndOneCopyOfSharedBytes() {
        val archive = backup()
        val expected = entries(archive)
        assertEquals(setOf("library.json", "media/$hash"), expected.keys)
        assertArrayEquals(media, expected.getValue("media/$hash"))
        db.execSQL("DELETE FROM items")
        assertTrue(File(blobs, hash).delete())
        val obsolete = File(blobs, "f".repeat(64)).apply { writeText("obsolete") }

        restore(archive)

        assertArrayEquals(media, File(blobs, hash).readBytes())
        assertFalse(obsolete.exists())
        assertArrayEquals(expected.getValue("library.json"), entries(backup()).getValue("library.json"))
    }

    @Test fun validationFailuresLeaveCurrentLibraryIntact() {
        val original = entries(backup())
        val manifest = original.getValue("library.json")
        db.execSQL("UPDATE items SET title='newer title' WHERE id=1")
        val current = entries(backup()).getValue("library.json")

        fun altered(change: (JSONObject) -> Unit): ByteArray {
            val json = JSONObject(manifest.toString(Charsets.UTF_8))
            change(json.getJSONObject("tables"))
            return zip(original + ("library.json" to json.toString().toByteArray()))
        }

        val badArchives = listOf(
            zip(original + ("media/$hash" to byteArrayOf(6, 7, 8))),
            zip(original - "media/$hash"),
            zip(original + ("documents/extra" to byteArrayOf())),
            altered { it.getJSONArray("sources").getJSONObject(0).put("itemId", 41) },
            altered { it.getJSONArray("items").getJSONObject(0).put("parentId", 2) },
            altered { it.getJSONArray("items").getJSONObject(2).put("mime", "video/mp4") },
            altered { it.getJSONArray("items").getJSONObject(2).put("id", 0) },
            altered { it.getJSONArray("items").getJSONObject(1).put("parentId", JSONObject.NULL).put("recipe", JSONObject.NULL) },
            zip(original + ("library.json" to String(manifest).replace("\"version\":1", "\"version\":9").toByteArray())),
            zip(original).copyOf(20)
        )
        for (bad in badArchives) {
            assertThrows(IOException::class.java) { restore(bad) }
            assertArrayEquals(current, entries(backup()).getValue("library.json"))
            assertArrayEquals(media, File(blobs, hash).readBytes())
            assertEquals(setOf(hash), blobs.list()!!.toSet())
        }
    }

    @Test fun publicationFailureRollsBackRowsAndNewlyInstalledFiles() {
        val second = File(blobs, "second")
        val secondHash = second.outputStream().use { copyAndHash(byteArrayOf(19).inputStream(), it) }
        assertTrue(second.renameTo(File(blobs, secondHash)))
        db.execSQL("""INSERT INTO items (id,title,description,dateAdded,inbox,hash,mime)
            VALUES (4,'Second','',1000,1,?,'image/png')""", arrayOf(secondHash))
        val archive = backup()
        val ordered = listOf(hash, secondHash).sorted()
        db.execSQL("DELETE FROM items WHERE id != 3")
        assertTrue(File(blobs, hash).delete())
        assertTrue(File(blobs, secondHash).delete())
        val current = entries(backup()).getValue("library.json")

        // Force the final rename to fail after installing the first verified file.
        val blocked = File(blobs, ordered.last())
        assertTrue(blocked.mkdir())
        val marker = File(blocked, "marker").apply { writeText("keep") }
        assertThrows(IOException::class.java) { restore(archive) }
        assertFalse(File(blobs, ordered.first()).exists())
        assertEquals("keep", marker.readText())
        assertArrayEquals(current, entries(backup()).getValue("library.json"))
        assertEquals(setOf(blocked.name), blobs.list()!!.toSet())
    }

    private fun backup(): ByteArray = ByteArrayOutputStream().also { LibraryBackup.write(db, blobs, it) }.toByteArray()
    private fun restore(bytes: ByteArray) = LibraryBackup.restore(db, blobs, bytes.inputStream())

    private fun entries(bytes: ByteArray): Map<String, ByteArray> {
        val result = mutableMapOf<String, ByteArray>()
        ZipInputStream(bytes.inputStream()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                result[entry.name] = input.readBytes()
            }
        }
        return result
    }

    private fun zip(entries: Map<String, ByteArray>): ByteArray {
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer).use { output ->
            for ((name, contents) in entries) {
                output.putNextEntry(ZipEntry(name))
                output.write(contents)
                output.closeEntry()
            }
        }
        return buffer.toByteArray()
    }
}
