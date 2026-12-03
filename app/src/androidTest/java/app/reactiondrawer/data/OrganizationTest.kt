package app.reactiondrawer.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.reactiondrawer.media.ImageIndexer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class OrganizationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(context.cacheDir, "organize-${UUID.randomUUID()}")
    private val databases = mutableListOf<DrawerDatabase>()
    private lateinit var library: Library

    @Before fun prepare() {
        assertTrue(root.mkdirs())
        library = library("first")
    }

    @After fun cleanUp() {
        databases.forEach { it.close() }
        root.deleteRecursively()
    }

    private fun library(name: String): Library {
        val database = Room.inMemoryDatabaseBuilder(context, DrawerDatabase::class.java).build()
        databases.add(database)
        return Library(context, database, File(root, name))
    }

    @Test fun manualAndSmartCollectionsRoundTripAndStayIndependent() {
        val episode = library.importLink(Source(title = "That episode"))
        val other = library.importLink(Source(title = "Unknown episode"))
        val favorites = library.createCollection("Favorites", members = setOf(episode))
        val manual = library.createCollection("Group chat")
        library.changeMembers(manual, setOf(episode, other), add = true)
        val smart = library.createCollection("TV Shows", SavedSearch(include = setOf("series:*"),
            exclude = setOf("hidden:*"), sort = Sort.LAST_SHARED, domain = TagDomain.MANUAL, imageText = false))
        assertEquals(0, library.searchPage(collectionId = smart).total)
        library.addTags(setOf(episode), setOf("series:example"))
        library.addTags(setOf(other), setOf("series:another", "hidden:work"))
        assertEquals(episode, library.searchPage(collectionId = smart, query = "That").items.single().id)
        val restored = library("restored")
        val bytes = ByteArrayOutputStream().also(library::backup).toByteArray()
        restored.restore(bytes.inputStream())
        assertEquals(library.collections(), restored.collections())
        assertEquals(2, restored.searchPage(collectionId = manual).total)
        restored.changeMembers(favorites, setOf(episode), add = false)
        assertNotNull(restored.get(episode))
        assertEquals(1, restored.searchPage(collectionId = smart).total)
        restored.deleteCollection(manual)
        assertNotNull(restored.get(other))
    }

    @Test fun restoreVersionOneBackupClearsCollectionsAndPreservesMetadata() {
        val id = library.importLink(Source(title = "Archived", url = "https://example.org/old"))
        library.update(id, "Archived", "A note from v0.1", setOf("reaction:surprise"))
        library.recordShare(id, "old-share")
        val bytes = ByteArrayOutputStream().also(library::backup).toByteArray()
        val v1Bytes = ByteArrayOutputStream()
        ZipInputStream(bytes.inputStream()).use { input ->
            ZipOutputStream(v1Bytes).use { output ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    output.putNextEntry(ZipEntry(entry.name))
                    if (entry.name == "library.json") {
                        val manifest = JSONObject(input.readBytes().toString(Charsets.UTF_8))
                        manifest.put("version", 1)
                        val tables = manifest.getJSONObject("tables")
                        listOf("collections", "collection_members", "dismissed_suggestions", "similarity_dismissals")
                            .forEach(tables::remove)
                        output.write(manifest.toString().toByteArray())
                    } else input.copyTo(output)
                    output.closeEntry()
                }
            }
        }
        library.createCollection("Discarded when restoring", members = setOf(id))
        library.restore(v1Bytes.toByteArray().inputStream())
        assertTrue(library.collections().isEmpty())
        val restored = requireNotNull(library.get(id))
        assertEquals("A note from v0.1", restored.description)
        assertEquals(listOf("reaction:surprise"), restored.tags)
        assertEquals(1, restored.shareCount)
    }

    @Test fun bundledRecognitionFeedsSearchAndReviewWithoutEditingMetadata() {
        val file = caption("caption.png", "KEEP LOOKING")
        val id = library.importImage(Uri.fromFile(file), Source(title = "Mystery"))
        val other = library.importLink(Source(title = "Reference"))
        library.addTags(setOf(other), setOf("reaction:looking"))
        val target = library.pendingImages().single()
        ImageIndexer(context).use { library.saveImageIndex(it.analyze(target, library.imageFile(target))) }
        assertEquals(id, library.searchPage(query = "keep looking").items.single().id)
        assertTrue(library.searchPage(query = "keep looking", imageText = false).items.isEmpty())
        val item = requireNotNull(library.get(id))
        val suggestions = requireNotNull(library.suggestions(item))
        assertEquals(listOf("reaction:looking"), suggestions.tags)
        assertTrue(item.description.isEmpty())
        assertTrue(item.tags.isEmpty())
        library.applySuggestions(id, "Watch for it", suggestions.tags.toSet())
        assertEquals("Watch for it", library.get(id)?.description)
        assertNull(library.suggestions(library.get(id)!!))
    }

    @Test fun candidateWithDifferentCaptionStaysOutOfVariantReview() {
        val ids = listOf("Original", "Recompressed", "Other caption").mapIndexed { i, name ->
            val file = caption("image-$i.png", name)
            library.importImage(Uri.fromFile(file), Source(title = name))
        }
        for ((index, id) in ids.withIndex()) {
            library.saveImageIndex(IndexedImage(library.get(id)!!.file!!.name,
                if (index == 2) "Other words" else "Same words", 0x133717771133277L + index, 1.5))
        }
        val base = library.get(ids[0])!!
        assertEquals(listOf(ids[1]), library.similarItems(base).map(Item::id))
        library.groupVariants("Variants", ids[0], ids[1])
        assertTrue(library.similarItems(base).isEmpty())
        val group = library.collections().single()
        assertEquals(ids.take(2).toSet(), library.searchPage(collectionId = group.id).items.map(Item::id).toSet())
    }

    private fun caption(name: String, text: String): File {
        val bmp = Bitmap.createBitmap(950, 330, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply {
            drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 85f
                typeface = Typeface.DEFAULT_BOLD
            }
            drawText(text, 35f, 190f, paint)
        }
        val file = File(root, name)
        file.outputStream().use { assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bmp.recycle()
        return file
    }
}
