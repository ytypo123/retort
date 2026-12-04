package app.reactiondrawer.verification

import android.content.Intent
import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.reactiondrawer.data.DrawerDatabase
import app.reactiondrawer.data.Library
import app.reactiondrawer.data.Sort
import app.reactiondrawer.data.Source
import app.reactiondrawer.data.TagDomain
import app.reactiondrawer.media.EditRecipe
import app.reactiondrawer.media.ExportPreset
import app.reactiondrawer.media.MediaEditor
import app.reactiondrawer.transfer.Incoming
import app.reactiondrawer.transfer.Transfers
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LibraryWorkflowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val root = File(context.cacheDir, "workflow-${UUID.randomUUID()}")
    private val databases = mutableListOf<DrawerDatabase>()
    private lateinit var library: Library

    @Before fun setUp() {
        check(root.mkdirs())
        library = newLibrary("originals")
    }

    @After fun tearDown() {
        databases.forEach { it.close() }
        root.deleteRecursively()
    }

    private fun newLibrary(folder: String): Library {
        val db = Room.inMemoryDatabaseBuilder(context, DrawerDatabase::class.java).build()
        databases.add(db)
        return Library(context, db, File(root, folder))
    }

    private fun fixture(name: String): File = File(root, name).also { file ->
        instrumentation.context.assets.open("verification/$name").use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
    }

    @Test fun duplicateAttachmentMergesContextAndKeepsTagDomainsSeparate() {
        val original = fixture("original.png")
        val attachment = Uri.fromFile(original)
        val first = Source(title = "Quiet applause", app = "camera")
        val id = library.importImage(attachment, first)
        library.update(id, first.title, "Use when a friend solves the puzzle.", setOf("reaction:applause"))
        val post = Source("The reveal", "Shared after the finale", "https://www.reddit.com/r/example/42", "reddit")
        val link = Transfers.importIncoming(library, Incoming(emptyList(), post)).ids.single()
        assertEquals(link, library.importLink(post))
        library.update(link, post.title, "Save for next season", setOf("show:finale"))
        library.recordShare(link, "before-attachment")
        val attached = Transfers.importIncoming(library, Incoming(listOf(attachment), Source()), link)
        assertEquals(0, attached.failed)
        assertEquals(listOf(id), attached.ids)
        assertNull(library.get(link))
        assertEquals(id, library.importImage(attachment, first))
        val merged = requireNotNull(library.get(id))
        assertArrayEquals(original.readBytes(), requireNotNull(merged.file).readBytes())
        assertTrue(merged.sources.containsAll(listOf(first, post)))
        assertEquals(1, merged.sources.count { it == first })
        assertTrue(merged.description.contains("next season"))
        assertEquals(setOf("reaction:applause", "show:finale"), merged.tags.toSet())
        assertTrue(merged.automaticTags.containsAll(listOf("kind:original", "format:png", "source:www.reddit.com")))
        assertTrue(merged.dateAdded > 0L)
        assertEquals(1, merged.shareCount)
        assertNotNull(merged.lastShared)
        val beforeReview = library.search(inboxOnly = true)
        assertEquals(listOf(id), beforeReview.map { it.id })
        assertEquals(id, library.search("puzzle reveal", include = setOf("reaction:applause", "format:png")).single().id)
        assertTrue(library.search(include = setOf("format:png"), domain = TagDomain.MANUAL).isEmpty())
        assertTrue(library.search(include = setOf("show:finale"), domain = TagDomain.AUTOMATIC).isEmpty())
        assertEquals(id, library.search("format:png", domain = TagDomain.AUTOMATIC).single().id)
        assertTrue(library.search(exclude = setOf("show:finale")).isEmpty())
        library.review(setOf(id))
        assertTrue(library.search(inboxOnly = true).isEmpty())
    }

    @Test fun mixedImportPreservesAnimatedAndVideoBytesForSharing() {
        val names = linkedMapOf("animated.gif" to "image/gif", "animated.webp" to "image/webp", "video.mp4" to "video/mp4")
        val files = names.keys.map(::fixture)
        val broken = File(root, "unreadable.png").apply { writeText("This is not an image.") }
        val report = Transfers.importIncoming(library, Incoming((files + broken).map(Uri::fromFile), Source(title = "Received")))
        assertEquals(1, report.failed)
        assertEquals(3, report.ids.toSet().size)
        library.addTags(report.ids.toSet(), setOf("received"))
        for ((index, id) in report.ids.withIndex()) {
            val expected = files[index]
            val item = requireNotNull(library.get(id))
            val mime = requireNotNull(item.mime)
            val blob = requireNotNull(item.file)
            assertEquals(names[expected.name], mime)
            assertTrue(item.tags.contains("received"))
            assertArrayEquals(expected.readBytes(), blob.readBytes())
            assertFalse(MediaEditor.editable(blob, mime))
            val output = MediaEditor.export(blob, mime, ExportPreset.Original, root)
            val chooser = Transfers.share(context, id, output.file, output.mime)
            @Suppress("DEPRECATION") val send = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
            val uri = requireNotNull(send.clipData?.getItemAt(0)?.uri)
            assertEquals("content", uri.scheme)
            assertEquals(mime, send.type)
            context.contentResolver.openInputStream(uri)!!.use { assertArrayEquals(expected.readBytes(), it.readBytes()) }
            assertEquals(0, library.get(id)?.shareCount)
        }
        assertEquals(3, library.search(include = setOf("received")).size)
    }

    @Test fun linkedRemixAndShareHistorySurviveRestoreToFreshLibrary() {
        val original = fixture("original.png")
        val id = library.importImage(Uri.fromFile(original), Source(title = "Original"))
        library.update(id, "Original", "Keep the entire frame", setOf("character:toast"))
        val recipe = EditRecipe(right = .5f, turns = 1, caption = "Wait")
        val output = MediaEditor.saveRemix(requireNotNull(library.get(id)?.file), recipe, root)
        val remixId = library.saveRemix(id, "Wait for it", recipe.toJson(), output.file, output.mime)
        val second = recipe.copy(caption = "Now!")
        val revised = MediaEditor.saveRemix(original, second, root)
        assertEquals(remixId, library.saveRemix(id, "Now!", second.toJson(), revised.file, revised.mime, remixId))
        library.review(setOf(remixId))
        library.recordShare(remixId, "one-chooser")
        library.recordShare(remixId, "one-chooser")
        library.recordShare(remixId, "another-chooser")
        val before = requireNotNull(library.get(remixId))
        val backup = ByteArrayOutputStream().also(library::backup).toByteArray()
        val restored = newLibrary("restored")
        restored.restore(backup.inputStream())
        val child = requireNotNull(restored.get(remixId))
        val parent = requireNotNull(restored.get(id))
        assertEquals(id, child.parentId)
        assertEquals(second, EditRecipe.fromJson(child.recipe))
        assertEquals("Now!", child.title)
        assertEquals(before.dateAdded, child.dateAdded)
        assertEquals(before.tags, child.tags)
        assertEquals(before.sources, child.sources)
        assertFalse(child.inbox)
        assertEquals(2, child.shareCount)
        assertNotNull(child.lastShared)
        assertEquals(before.lastShared, child.lastShared)
        assertEquals(remixId, restored.search(sort = Sort.SHARE_COUNT).first().id)
        assertEquals(remixId, restored.search(sort = Sort.LAST_SHARED).first().id)
        assertArrayEquals(original.readBytes(), requireNotNull(parent.file).readBytes())
        val rendered = requireNotNull(child.file)
        assertArrayEquals(revised.file.readBytes(), rendered.readBytes())
        val info = MediaEditor.inspect(rendered)
        assertEquals(40, info.width)
        assertEquals(32, info.height)
        val messaging = MediaEditor.export(rendered, requireNotNull(child.mime), ExportPreset.Messaging, root)
        assertEquals("image/jpeg", messaging.mime)
        assertTrue(messaging.file.length() in 1..1_000_000L)
    }
}
