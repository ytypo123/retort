package app.reactiondrawer.media

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AnimationConverterTest {
    @Test fun convertsGifToSilentH264AndClipsMp4ToAnimatedGif() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val scratch = File(instrumentation.targetContext.cacheDir, "converter-${UUID.randomUUID()}").apply { mkdir() }
        try {
            val gif = File(scratch, "animated.gif")
            instrumentation.context.assets.open("verification/animated.gif").use { input ->
                gif.outputStream().use { input.copyTo(it) }
            }
            val info = AnimationConverter.inspect(gif, "image/gif")
            val duration = minOf(900, info.durationMs)
            val mp4 = AnimationConverter.convert(gif, "image/gif", ClipExport(0, duration, 320, 12), scratch)
            assertEquals("video/mp4", mp4.mime)
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(mp4.file.path)
                assertEquals(1, extractor.trackCount)
                val track = extractor.getTrackFormat(0)
                assertEquals("video/avc", track.getString(MediaFormat.KEY_MIME))
                assertEquals(64, track.getInteger(MediaFormat.KEY_WIDTH))
                assertEquals(48, track.getInteger(MediaFormat.KEY_HEIGHT))
            } finally { extractor.release() }

            val video = AnimationConverter.inspect(mp4.file, "video/mp4")
            assertTrue(video.durationMs >= duration - 100)
            val start = 25L
            val end = minOf(video.durationMs, 525L)
            val converted = AnimationConverter.convert(mp4.file, "video/mp4",
                ClipExport(start, end, 320, 15), scratch)
            assertEquals("image/gif", converted.mime)
            assertTrue(MediaEditor.inspect(converted.file).animated)
            val finalDuration = AnimationConverter.inspect(converted.file, converted.mime).durationMs
            assertTrue("Unexpected GIF duration: $finalDuration", finalDuration in (end - start - 90)..(end - start + 125))

            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(mp4.file.path)
                val first = requireNotNull(reader.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST))
                val last = requireNotNull(reader.getFrameAtTime((video.durationMs - 25) * 1000, MediaMetadataRetriever.OPTION_CLOSEST))
                try { assertFalse("Export must contain changing frames", first.sameAs(last)) }
                finally { first.recycle(); last.recycle() }
            } finally { reader.release() }
        } finally { scratch.deleteRecursively() }
    }
}
