package app.reactiondrawer.transfer

import android.net.Uri
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.reactiondrawer.data.DrawerDatabase
import app.reactiondrawer.data.Library
import app.reactiondrawer.data.Source
import org.junit.After
import org.junit.Assert.*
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
class MediaTransferTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val scratch = File(context.cacheDir, "transfer-test-${UUID.randomUUID()}")
    private lateinit var sourceDb: DrawerDatabase
    private lateinit var recipientDb: DrawerDatabase
    private lateinit var sender: Library
    private lateinit var recipient: Library
    private lateinit var png: File
    private var id = 0L

    @Before fun setUp() {
        assertTrue(scratch.mkdir())
        sourceDb = Room.inMemoryDatabaseBuilder(context, DrawerDatabase::class.java).build()
        recipientDb = Room.inMemoryDatabaseBuilder(context, DrawerDatabase::class.java).build()
        sender = Library(context, sourceDb, File(scratch, "sender"))
        recipient = Library(context, recipientDb, File(scratch, "recipient"))
        png = File(scratch, "original.png")
        instrumentation.context.assets.open("verification/original.png").use { input ->
            png.outputStream().use { input.copyTo(it) }
        }
        id = sender.importImageResult(Uri.fromFile(png), Source("Post", "Original text", "https://example.org/post", "sender")).id
        sender.update(id, "Title", "Private paragraph", setOf("reaction:yes"))
    }

    @After fun cleanUp() {
        sourceDb.close()
        recipientDb.close()
        scratch.deleteRecursively()
    }

    @Test fun defaultExportIncludesOnlyTagsAndMergesAnExactDuplicate() {
        val existing = recipient.importImageResult(Uri.fromFile(png), Source()).id
        recipient.update(existing, "Local title", "Local description", setOf("personal"))
        val archive = write(TransferOptions())
        MediaTransfer.prepare(archive.inputStream(), scratch).use { prepared ->
            val entry = prepared.items.single()
            assertEquals(listOf("reaction:yes"), entry.metadata.tags)
            assertEquals("", entry.metadata.title)
            assertEquals("", entry.metadata.description)
            assertTrue(entry.metadata.sources.isEmpty())
            assertTrue(entry.metadata.filenames.isEmpty())
            assertEquals(0 to 1, recipient.importTransfer(prepared, TransferOptions()))
        }
        val current = requireNotNull(recipient.get(existing))
        assertEquals("Local title", current.title)
        assertEquals("Local description", current.description)
        assertEquals(listOf("personal", "reaction:yes"), current.tags)
        assertEquals(1, recipient.searchPage().total)
    }

    @Test fun taggedPngKeepsTheOriginalBytesAndRecipientCanDropFields() {
        val full = TransferOptions(tags = true, titleAndDescription = true, sources = true, filenames = true)
        val tagged = write(full, png = true)
        assertFalse(tagged.contentEquals(png.readBytes()))
        MediaTransfer.prepare(tagged.inputStream(), scratch).use { prepared ->
            val entry = prepared.items.single()
            assertArrayEquals(png.readBytes(), entry.file.readBytes())
            assertEquals("Private paragraph", entry.metadata.description)
            assertEquals("https://example.org/post", entry.metadata.sources.single().url)
            assertEquals(listOf("original.png"), entry.metadata.filenames)
            assertEquals(1 to 0, recipient.importTransfer(prepared, TransferOptions(titleAndDescription = true)))
        }
        val imported = recipient.searchPage().items.single()
        assertEquals("Private paragraph", imported.description)
        assertTrue(imported.sources.isEmpty())
        assertTrue(imported.filenames.isEmpty())
        assertEquals(requireNotNull(sender.get(id)).file?.name, imported.file?.name)
        val reexport = ByteArrayOutputStream()
        recipient.writeTransfer(listOf(imported.id), TransferOptions(), TransferFormat.PNG, reexport)
        MediaTransfer.prepare(reexport.toByteArray().inputStream(), scratch).use { prepared ->
            assertArrayEquals(png.readBytes(), prepared.items.single().file.readBytes())
            assertEquals("", prepared.items.single().metadata.description)
        }
    }

    @Test fun rejectsAlteredPayloadAndTaggedPngChecksumWithoutChangingLibrary() {
        val archive = write(TransferOptions())
        val corrupt = ByteArrayOutputStream()
        ZipInputStream(archive.inputStream()).use { input ->
            ZipOutputStream(corrupt).use { output ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    val bytes = input.readBytes()
                    if (entry.name.startsWith("media/")) bytes[bytes.lastIndex] = 1
                    output.putNextEntry(ZipEntry(entry.name))
                    output.write(bytes)
                    output.closeEntry()
                }
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            MediaTransfer.prepare(corrupt.toByteArray().inputStream(), scratch).close()
        }
        val tagged = write(TransferOptions(), png = true)
        tagged[tagged.lastIndex] = 1
        assertThrows(IllegalArgumentException::class.java) { MediaTransfer.prepare(tagged.inputStream(), scratch).close() }
        assertEquals(0, recipient.searchPage().total)
    }

    @Test fun taggedMp4PreservesVideoAudioAndDeduplicatesByTheOriginalHash() {
        val mp4 = videoFixture()
        val videoId = sender.importImageResult(Uri.fromFile(mp4), Source(url = "https://example.org/private")).id
        sender.update(videoId, "Video", "Private video description", setOf("reaction:video"))
        val recipientId = recipient.importImageResult(Uri.fromFile(mp4), Source()).id
        val tagged = File(scratch, "tagged.mp4")
        tagged.outputStream().use {
            sender.writeTransfer(listOf(videoId), TransferOptions(), TransferFormat.MP4, it)
        }
        assertTrue(tagged.length() > mp4.length())
        assertArrayEquals(mp4.readBytes(), tagged.readBytes().copyOf(mp4.length().toInt()))
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(tagged.path)
            val mimeTypes = (0 until extractor.trackCount).map { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) }
            assertTrue(mimeTypes.any { it?.startsWith("video/") == true })
            assertTrue(mimeTypes.any { it?.startsWith("audio/") == true })
        } finally { extractor.release() }

        tagged.inputStream().use { input ->
            MediaTransfer.prepare(input, scratch).use { prepared ->
                val entry = prepared.items.single()
                assertArrayEquals(mp4.readBytes(), entry.file.readBytes())
                assertEquals(requireNotNull(sender.get(videoId)?.file).name, entry.hash)
                assertEquals(listOf("reaction:video"), entry.metadata.tags)
                assertEquals("", entry.metadata.description)
                assertTrue(entry.metadata.sources.isEmpty())
                assertTrue(entry.metadata.filenames.isEmpty())
                assertEquals(0 to 1, recipient.importTransfer(prepared, TransferOptions()))
            }
        }
        assertEquals(listOf("reaction:video"), requireNotNull(recipient.get(recipientId)).tags)
    }

    @Test fun bundleRemovesEmbeddedMp4DataAndTaggedImportRejectsBrokenBoxes() {
        val mp4 = videoFixture()
        val videoId = sender.importImageResult(Uri.fromFile(mp4), Source()).id
        sender.update(videoId, "Video", "Do not include", setOf("private"))
        val tagged = File(scratch, "tagged.mp4")
        tagged.outputStream().use {
            sender.writeTransfer(listOf(videoId), TransferOptions(titleAndDescription = true), TransferFormat.MP4, it)
        }
        val rawId = sender.importImageResult(Uri.fromFile(tagged), Source()).id
        val archive = ByteArrayOutputStream().also {
            sender.writeTransfer(listOf(rawId), TransferOptions(tags = false), TransferFormat.ZIP, it)
        }
        MediaTransfer.prepare(archive.toByteArray().inputStream(), scratch).use { prepared ->
            val entry = prepared.items.single()
            assertArrayEquals(mp4.readBytes(), entry.file.readBytes())
            assertTrue(entry.metadata.tags.isEmpty())
            assertEquals("", entry.metadata.description)
        }
        assertThrows(IOException::class.java) {
            mp4.inputStream().use { MediaTransfer.prepare(it, scratch).close() }
        }
        val truncated = tagged.readBytes().dropLast(1).toByteArray()
        assertThrows(IllegalArgumentException::class.java) {
            MediaTransfer.prepare(truncated.inputStream(), scratch).close()
        }
    }

    private fun videoFixture(): File = File(scratch, "audio.mp4").also { file ->
        instrumentation.context.assets.open("verification/video-with-tone.mp4").use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
    }

    private fun write(options: TransferOptions, png: Boolean = false): ByteArray = ByteArrayOutputStream().also {
        sender.writeTransfer(listOf(id), options, if (png) TransferFormat.PNG else TransferFormat.ZIP, it)
    }.toByteArray()
}
