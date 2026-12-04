package app.reactiondrawer.transfer

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.os.SystemClock
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.reactiondrawer.data.DrawerDatabase
import app.reactiondrawer.data.Library
import app.reactiondrawer.data.Source
import java.io.File
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Suppress("DEPRECATION")
class TransfersTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun mixedShareDeduplicatesStreamsAndKeepsPostContext() {
        val photo = Uri.parse("content://photos.example/one")
        val video = Uri.parse("content://videos.example/two")
        val post = "https://www.reddit.com/r/reactions/comments/abc/"
        val text = "The perfect response ($post)."
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(photo, video))
            putExtra(Intent.EXTRA_TEXT, text)
            putExtra(Intent.EXTRA_SUBJECT, "My reaction")
            clipData = ClipData.newRawUri("", photo).apply { addItem(ClipData.Item(text)) }
        }
        val result = Transfers.parseShare(context, intent, "com.reddit.frontpage")
        assertEquals(listOf(photo, video), result.uris)
        assertEquals(0, result.rejected)
        assertEquals(Source("My reaction", text, post, "com.reddit.frontpage"), result.source)
    }

    @Test fun filePickerAcceptsImagesAndVideoAndCollapsesDuplicateResultUris() {
        val picker = Transfers.picker()
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.action)
        assertTrue(picker.hasCategory(Intent.CATEGORY_OPENABLE))
        assertArrayEquals(arrayOf("image/*", "video/*"), picker.getStringArrayExtra(Intent.EXTRA_MIME_TYPES))
        assertTrue(picker.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        assertFalse(Transfers.picker(false).getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, true))
        val one = Uri.parse("content://files.example/one")
        val two = Uri.parse("content://files.example/two")
        val result = Intent().setData(one).apply {
            clipData = ClipData.newRawUri("", one).apply { addItem(ClipData.Item(two)) }
        }
        assertEquals(listOf(one, two), Transfers.fromPicker(context, result).uris)
    }

    @Test fun supportsLinkOnlyAndPlainTextAndSkipsPrivateFilePaths() {
        val link = "https://en.wikipedia.org/wiki/Smile_(film)"
        val linkShare = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "See ($link).")
        assertEquals(link, Transfers.parseShare(context, linkShare, "").source.url)
        val plain = Transfers.parseShare(context, Intent(Intent.ACTION_SEND)
            .putExtra(Intent.EXTRA_TEXT, "save for later"), "")
        assertEquals("save for later", plain.source.text)
        assertTrue(plain.source.url.isEmpty())
        assertTrue(plain.uris.isEmpty())
        val reject = Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM,
            arrayListOf(Uri.parse("file:///data/local/private.jpg"), Uri.parse("content://0@${context.packageName}.shares/outgoing/sample")))
        val unsafe = Transfers.parseShare(context, reject, "")
        assertEquals(2, unsafe.rejected)
        assertTrue(unsafe.uris.isEmpty())
    }

    @Test fun preservesUrlsInHtmlWhenVisibleTextContainsOnlyTheCaption() {
        val link = "https://example.com/post/12"
        val intent = Intent(Intent.ACTION_SEND)
            .putExtra(Intent.EXTRA_TEXT, "Read the thread")
            .putExtra(Intent.EXTRA_HTML_TEXT, "<a href=\"$link\">Read the thread</a>")
        val result = Transfers.parseShare(context, intent, "")
        assertEquals("Read the thread", result.source.text)
        assertEquals(link, result.source.url)
    }

    @Test fun importFeedbackCountsEachFileAndLinkDecisionOnce() {
        val dir = File(context.cacheDir, "import-report-${UUID.randomUUID()}")
        check(dir.mkdirs())
        val database = Room.inMemoryDatabaseBuilder(context, DrawerDatabase::class.java).build()
        try {
            val library = Library(context, database, File(dir, "blobs"))
            val first = File(dir, "first.png")
            InstrumentationRegistry.getInstrumentation().context.assets.open("verification/original.png").use { input ->
                first.outputStream().use { input.copyTo(it) }
            }
            val duplicate = first.copyTo(File(dir, "other-name.png"))
            val uris = listOf(first, duplicate, File(dir, "missing.png")).map(Uri::fromFile)
            val batch = Transfers.importIncoming(library, Incoming(uris, Source()))
            assertEquals(1, batch.added)
            assertEquals(1, batch.matched)
            assertEquals(0, batch.attached)
            assertEquals(1, batch.failed)
            val originalId = batch.ids.first()
            assertEquals(listOf(originalId, originalId), batch.ids)

            val link = Incoming(emptyList(), Source(url = "https://example.org/feedback"))
            val created = Transfers.importIncoming(library, link)
            assertEquals(1, created.added)
            val repeated = Transfers.importIncoming(library, link)
            assertEquals(1, repeated.matched)
            assertEquals(0, repeated.added)
            assertEquals(created.ids, repeated.ids)
            val merged = Transfers.importIncoming(library, Incoming(listOf(uris.first()), Source()), created.ids.single())
            assertEquals(1, merged.attached)
            assertEquals(0, merged.added)
            assertEquals(0, merged.matched)
            assertEquals(0, merged.failed)
            assertEquals(listOf(originalId), merged.ids)
        } finally {
            database.close()
            dir.deleteRecursively()
        }
    }

    @Test fun chooserGrantsReadAccessToASnapshotOnly() {
        val tmp = File.createTempFile("original", ".gif", context.cacheDir)
        val original = "GIF89a".toByteArray()
        try {
            tmp.writeBytes(original)
            val chooser = Transfers.share(context, 1, tmp, "image/gif")
            val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
            val uri = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
            assertEquals(Intent.ACTION_CHOOSER, chooser.action)
            assertEquals("image/gif", send.type)
            assertEquals(uri, send.clipData!!.getItemAt(0).uri)
            assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            assertFalse(send.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0)
            assertEquals("${context.packageName}.shares", uri.authority)
            assertEquals("outgoing", uri.pathSegments.first())
            tmp.writeBytes(byteArrayOf())
            assertArrayEquals(original, context.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
        } finally {
            tmp.delete()
        }
    }

    @Test fun selectionCallbackRecordsOneSharePerChooser() {
        val library = Library(context)
        val id = library.importLink(Source(text = "share test ${UUID.randomUUID()}"))
        try {
            val chooser = Transfers.shareText(context, id, "share test")
            assertEquals(0, library.get(id)!!.shareCount)
            val callback = chooser.getParcelableExtra<IntentSender>(Intent.EXTRA_CHOSEN_COMPONENT_INTENT_SENDER)!!
            val choice = Intent().putExtra(Intent.EXTRA_CHOSEN_COMPONENT, ComponentName("example.chat", "example.chat.Share"))
            callback.sendIntent(context, 0, choice, null, null)
            val deadline = SystemClock.elapsedRealtime() + 5000
            while (library.get(id)!!.shareCount == 0 && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(50)
            }
            assertEquals(1, library.get(id)!!.shareCount)
            assertNotNull(library.get(id)!!.lastShared)
            try {
                callback.sendIntent(context, 0, choice, null, null)
                throw AssertionError("The one-shot callback was reusable")
            } catch (_: IntentSender.SendIntentException) {
                // The chooser already consumed this callback.
            }
            assertEquals(1, library.get(id)!!.shareCount)
        } finally {
            library.remove(id)
        }
    }
}
