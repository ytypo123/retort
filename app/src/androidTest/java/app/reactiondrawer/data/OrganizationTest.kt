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

    @Test fun exampleViewScopesSearchWithoutChangingLibraryMembership() {
        val example = library.importLink(Source(title = "Coffee example"))
        val regular = library.importLink(Source(title = "Coffee for the chat"))
        val anime = library.importLink(Source(title = "Anime coffee"))
        library.addTags(setOf(example), setOf(EXAMPLE_LIBRARY_TAG))
        library.addTags(setOf(anime), setOf("theme:anime"))
        val animeView = library.createCollection("Weeb", SavedSearch(include = setOf("theme:anime"), domain = TagDomain.MANUAL))
        val normalView = library.createCollection("Normie", SavedSearch(exclude = setOf(EXAMPLE_LIBRARY_TAG, "theme:anime"),
            domain = TagDomain.MANUAL))

        assertEquals(example, library.searchPage(query = "coffee", domain = TagDomain.AUTOMATIC, exampleOnly = true).items.single().id)
        assertEquals(0, library.searchPage(query = "chat", exampleOnly = true).total)
        assertEquals(anime, library.searchPage(query = "coffee", collectionId = animeView).items.single().id)
        assertEquals(regular, library.searchPage(query = "coffee", collectionId = normalView).items.single().id)
        assertEquals(setOf(example, regular, anime), library.searchPage(query = "coffee").items.map { it.id }.toSet())

        library.update(example, "Coffee example", "", emptySet())
        assertEquals(0, library.searchPage(exampleOnly = true).total)
        assertEquals(3, library.searchPage().total)
    }

    @Test fun manualCollectionCanAlsoIncludeTagsAndFilenamesSurviveDeduplication() {
        val local = caption("Weekend.png", "Same content")
        val another = File(root, "From chat.png").also { local.copyTo(it) }
        val id = library.importImage(Uri.fromFile(local), Source(title = "User-facing title"))
        assertEquals(id, library.importImage(Uri.fromFile(another), Source(title = "Another context")))
        assertEquals(setOf("Weekend.png", "From chat.png"), library.get(id)!!.filenames.toSet())
        val pinned = library.importLink(Source(title = "Pinned"))
        val collection = library.createCollection("Hybrid", members = setOf(pinned))
        library.setCollectionRule(collection, "series:*")
        assertEquals(1, library.searchPage(collectionId = collection).total)
        library.addTags(setOf(id), setOf("series:test"))
        assertEquals(2, library.searchPage(collectionId = collection).total)
        assertEquals(id, library.searchPage(query = "filename:weekend").items.single().id)
        val restored = library("hybrid-backup")
        restored.restore(ByteArrayOutputStream().also(library::backup).toByteArray().inputStream())
        assertEquals(2, restored.searchPage(collectionId = collection).total)
        assertEquals(library.get(id)!!.filenames, restored.get(id)!!.filenames)
        restored.setCollectionRule(collection, "")
        assertEquals(pinned, restored.searchPage(collectionId = collection).items.single().id)
    }

    @Test fun restoreVersionOneAndTwoBackupsWithMetadata() {
        val id = library.importLink(Source(title = "Archived", url = "https://example.org/old"))
        library.update(id, "Archived", "A note from v0.1", setOf("reaction:surprise"))
        library.recordShare(id, "old-share")
        val group = library.createCollection("Saved v0.2 collection", members = setOf(id))
        val bytes = ByteArrayOutputStream().also(library::backup).toByteArray()

        for (version in listOf(1, 2)) {
            val older = ByteArrayOutputStream()
            ZipInputStream(bytes.inputStream()).use { input ->
                ZipOutputStream(older).use { output ->
                    while (true) {
                        val entry = input.nextEntry ?: break
                        output.putNextEntry(ZipEntry(entry.name))
                        if (entry.name == "library.json") {
                            val manifest = JSONObject(input.readBytes().toString(Charsets.UTF_8))
                            manifest.put("version", version)
                            val tables = manifest.getJSONObject("tables")
                            val v3Only = listOf("filenames", "removed_originals", "collection_rules")
                            val v2Only = listOf("collections", "collection_members", "dismissed_suggestions", "similarity_dismissals")
                            (v3Only + if (version == 1) v2Only else emptyList()).forEach(tables::remove)
                            output.write(manifest.toString().toByteArray())
                        } else input.copyTo(output)
                        output.closeEntry()
                    }
                }
            }
            val restored = library("legacy-$version")
            restored.restore(older.toByteArray().inputStream())
            if (version == 1) assertTrue(restored.collections().isEmpty())
            else assertEquals(id, restored.searchPage(collectionId = group).items.single().id)
            val item = requireNotNull(restored.get(id))
            assertEquals("A note from v0.1", item.description)
            assertEquals(listOf("reaction:surprise"), item.tags)
            assertEquals(1, item.shareCount)
        }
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
