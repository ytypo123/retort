package app.reactiondrawer.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ContentStoreTest {
    private lateinit var database: DrawerDatabase
    private lateinit var root: File
    private lateinit var blobs: File
    private lateinit var library: Library

    @Before fun setUp() {
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, DrawerDatabase::class.java).allowMainThreadQueries().build()
        root = File(context.cacheDir, "content-test-" + UUID.randomUUID()).also { it.mkdir() }
        blobs = File(root, "blobs")
        library = Library(context, database, blobs)
    }

    @After fun tearDown() {
        database.close()
        root.deleteRecursively()
    }

    @Test fun concurrentImportsKeepOneOriginalAndAllProvenance() {
        val original = image("reaction.png", Color.BLUE)
        val gate = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(4)
        try {
            val results = (1..4).map { number ->
                pool.submit(Callable {
                    gate.await()
                    library.importImageResult(Uri.fromFile(original), Source(title = "Source $number"))
                })
            }
            gate.countDown()
            val decisions = results.map { it.get(30, TimeUnit.SECONDS) }
            assertEquals(1, decisions.count { it.disposition == ImportDisposition.ADDED })
            assertEquals(3, decisions.count { it.disposition == ImportDisposition.MATCHED })
            val ids = decisions.map { it.id }.toSet()
            assertEquals(1, ids.size)
            val item = library.get(ids.single())!!
            assertEquals(4, item.sources.size)
            assertEquals(1, blobs.listFiles()!!.size)
            assertArrayEquals(original.readBytes(), item.file!!.readBytes())
        } finally {
            gate.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun sha256SearchUsesExactCaseInsensitiveHashesAndKeepsRemixes() {
        val media = image("hash-match.png", Color.BLUE)
        val other = image("hash-other.png", Color.RED)
        val original = library.importImage(Uri.fromFile(media), Source())
        val unrelated = library.importImage(Uri.fromFile(other), Source())
        val variant = library.saveRemix(original, "Same bytes", "{}", media, "image/png")
        val hash = requireNotNull(library.get(original)?.file).name

        assertEquals(setOf(original, variant), library.searchPage(query = "SHA256:${hash.uppercase()}").items.map { it.id }.toSet())
        assertTrue(library.searchPage(query = "sha256:${hash.take(12)}").items.isEmpty())
        library.update(unrelated, "sha256:$hash", "", emptySet())
        assertEquals(setOf(original, variant), library.searchPage(query = "sha256:$hash").items.map { it.id }.toSet())
        library.remove(original, expectedRemixCount = 1)
        assertEquals(listOf(variant), library.searchPage(query = "sha256:$hash").items.map { it.id })
    }

    @Test fun invalidMediaLeavesNoPartialFileAndKeepsAttachmentTarget() {
        val link = library.importLink(Source(url = "https://example.org/post"))
        val garbage = File(root, "garbage.jpg").apply { writeText("not an image") }
        try {
            library.importImage(Uri.fromFile(garbage), Source(), link)
            fail("Invalid media accepted")
        } catch (_: IOException) {}
        assertNull(library.get(link)!!.file)
        assertEquals(0, blobs.listFiles()!!.size)
    }

    @Test fun remixesKeepIdentityAndCollectOnlyUnreferencedRenders() {
        val red = image("red.png", Color.RED)
        val blue = image("blue.png", Color.BLUE)
        val parent = library.importImage(Uri.fromFile(red), Source())
        val remix = library.saveRemix(parent, "Reply", "{}", red, "image/png")
        assertNotEquals(parent, remix)
        assertEquals(library.get(parent)!!.file, library.get(remix)!!.file)
        val edited = library.saveRemix(parent, "Blue", "{\"v\":2}", blue, "image/png", remix)
        assertEquals(remix, edited)
        assertArrayEquals(red.readBytes(), library.get(parent)!!.file!!.readBytes())
        val oldRender = library.get(remix)!!.file!!
        library.saveRemix(parent, "Red again", "{}", red, "image/png", remix)
        assertFalse(oldRender.exists())
        assertEquals(1, blobs.listFiles()!!.size)
    }

    @Test fun deletingAnOriginalRetainsRemixesAndPreservesSharedContent() {
        val red = image("red.png", Color.RED)
        val blue = image("blue.png", Color.BLUE)
        val parent = library.importImage(Uri.fromFile(red), Source())
        val standalone = library.importImage(Uri.fromFile(blue), Source())
        val child = library.saveRemix(parent, "Blue edit", "{}", blue, "image/png")
        assertEquals(1, library.get(parent)!!.remixCount)
        try {
            library.remove(parent, expectedRemixCount = 0)
            fail("Stale deletion confirmation was accepted")
        } catch (_: IllegalArgumentException) {}
        assertNotNull(library.get(parent))
        library.remove(parent, expectedRemixCount = 1)
        assertNull(library.get(parent))
        assertArrayEquals(blue.readBytes(), library.get(child)!!.file!!.readBytes())
        assertEquals(listOf(standalone, child).toSet(), library.search().map { it.id }.toSet())
        val reworked = library.saveRemix(child, "Another version", "{}", blue, "image/png")
        assertEquals(setOf(child), library.versions(library.get(reworked)!!).map { it.id }.toSet())
        val archive = java.io.ByteArrayOutputStream().also(library::backup).toByteArray()
        library.restore(archive.inputStream())
        assertNull(library.get(parent))
        assertNotNull(library.get(child))
        assertNotNull(library.get(reworked))
        assertArrayEquals(blue.readBytes(), library.get(standalone)!!.file!!.readBytes())
        assertEquals(1, blobs.listFiles()!!.size)
        library.removeAll(setOf(standalone, child))
        assertEquals(1, blobs.listFiles()!!.size)
        library.remove(reworked)
        assertEquals(0, blobs.listFiles()!!.size)
        assertEquals(0, database.openHelper.writableDatabase.query("SELECT * FROM removed_originals").use { it.count })
        assertTrue(red.isFile)
        assertTrue(blue.isFile)
    }

    @Test fun filterAndSortFifteenHundredItemsAcrossTagDomains() {
        val db = database.openHelper.writableDatabase
        database.runInTransaction {
            db.execSQL("""WITH RECURSIVE series(i) AS
                (SELECT 1 UNION ALL SELECT i+1 FROM series WHERE i < 1500)
                INSERT INTO items(id,title,description,dateAdded,inbox)
                SELECT i,'Reaction ' || i,'A thoughtful reply',i,i % 2 FROM series""")
            db.execSQL("""INSERT INTO sources(itemId,title,text,url,app)
                SELECT id,'Thread','A caption','https://example.org/' || id,'forum' FROM items""")
            db.execSQL("""INSERT INTO item_tags(itemId,name) SELECT id,'reaction:quiet' FROM items WHERE id % 3 = 0""")
            db.execSQL("""INSERT INTO share_events(token,itemId,sharedAt)
                SELECT 'event-' || id,id,id FROM items WHERE id % 6 = 0""")
        }
        val pageStart = SystemClock.elapsedRealtime()
        val first = library.searchPage(sort = Sort.SHARE_COUNT, limit = 60)
        val pageMs = SystemClock.elapsedRealtime() - pageStart
        val second = library.searchPage(sort = Sort.SHARE_COUNT, limit = 60, offset = 60)
        assertEquals(1500, first.total)
        assertEquals(first.total, second.total)
        assertEquals(60, first.items.size)
        assertEquals(60, second.items.size)
        val beyond = library.searchPage(sort = Sort.SHARE_COUNT, limit = 60, offset = 1501)
        assertTrue(beyond.items.isEmpty())
        assertEquals(1500, beyond.total)

        val allStart = SystemClock.elapsedRealtime()
        val all = library.search(sort = Sort.SHARE_COUNT)
        val allMs = SystemClock.elapsedRealtime() - allStart
        assertEquals(all.take(120).map { it.id }, (first.items + second.items).map { it.id })
        assertEquals(1500, all.size)
        assertEquals(1500L, all.first().id)
        assertEquals(250, all.count { it.shareCount == 1 })
        assertEquals("https://example.org/1", all.single { it.id == 1L }.sources.single().url)

        val filterStart = SystemClock.elapsedRealtime()
        val matches = library.search("thoughtful caption", include = setOf("reaction:quiet", "source:example.org"),
            exclude = setOf("kind:original"), sort = Sort.LAST_SHARED)
        val filterMs = SystemClock.elapsedRealtime() - filterStart
        val tail = library.searchPage("thoughtful caption", include = setOf("reaction:quiet", "source:example.org"),
            exclude = setOf("kind:original"), sort = Sort.LAST_SHARED, offset = 495)
        assertEquals(500, tail.total)
        assertEquals(matches.takeLast(5).map { it.id }, tail.items.map { it.id })
        assertEquals(500, matches.size)
        assertEquals(1500L, matches.first().id)
        assertEquals(6L, matches[249].id)
        assertTrue(library.search(include = setOf("source:example.org"), domain = TagDomain.MANUAL).isEmpty())
        assertTrue(library.search(include = setOf("reaction:quiet"), domain = TagDomain.AUTOMATIC).isEmpty())
        Log.i("DrawerPerformance", "1500-item library: first 60 and count ${pageMs}ms, load and share sort ${allMs}ms, compound search ${filterMs}ms")
    }

    private fun image(name: String, color: Int): File {
        val file = File(root, name)
        val bitmap = Bitmap.createBitmap(12, 9, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        return file
    }
}
