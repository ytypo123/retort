package app.reactiondrawer.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaEditorTest {
    private lateinit var folder: File

    @Before fun setup() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        folder = File(cache, "media-test-${System.nanoTime()}").apply { mkdirs() }
    }

    @After fun cleanup() { folder.deleteRecursively() }

    @Test fun exifOrientationPrecedesCroppingAndExplicitRotation() {
        val file = File(folder, "portrait.jpg")
        val bitmap = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply { color = Color.BLUE }
        Canvas(bitmap).apply {
            drawColor(Color.RED)
            drawRect(40f, 0f, 80f, 40f, paint)
        }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        bitmap.recycle()
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }

        val info = MediaEditor.inspect(file)
        assertEquals(40, info.width)
        assertEquals(80, info.height)
        val upright = MediaEditor.render(file, EditRecipe(), 80)
        assertTrue(Color.red(upright.getPixel(20, 10)) > 200)
        assertTrue(Color.blue(upright.getPixel(20, 70)) > 200)
        upright.recycle()
        val top = MediaEditor.render(file, EditRecipe(bottom = .25f, turns = 1), 80)
        assertEquals(20, top.width)
        assertEquals(40, top.height)
        assertTrue(Color.red(top.getPixel(10, 20)) > 200)
        top.recycle()
    }

    @Test fun transparentMessagingExportFitsBudgetAndExplicitJpegFlattensToWhite() {
        val source = File(folder, "noise.png")
        val bitmap = Bitmap.createBitmap(1100, 1100, Bitmap.Config.ARGB_8888)
        val row = IntArray(bitmap.width)
        val random = Random(7023)
        for (y in 0 until bitmap.height) {
            for (x in row.indices) {
                row[x] = if (x < 80) Color.TRANSPARENT else random.nextInt() or (255 shl 24)
            }
            bitmap.setPixels(row, 0, row.size, 0, y, row.size, 1)
        }
        source.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val originalBytes = source.readBytes()

        val message = MediaEditor.export(source, "image/png", ExportPreset.Messaging, folder)
        assertEquals("image/png", message.mime)
        assertTrue(message.file.length() in 1..1_000_000L)
        assertTrue(MediaEditor.inspect(message.file).width < 1100)
        val png = MediaEditor.thumbnail(message.file, 640)
        assertEquals(0, Color.alpha(png.getPixel(2, 10)))
        png.recycle()

        val jpeg = MediaEditor.export(source, "image/png", ExportPreset.Custom(OutputFormat.JPEG, 640, 85), folder)
        assertEquals("image/jpeg", jpeg.mime)
        val flattened = MediaEditor.thumbnail(jpeg.file, 640)
        assertEquals(640, flattened.width)
        val background = flattened.getPixel(4, 8)
        assertTrue(Color.red(background) > 245 && Color.green(background) > 245 && Color.blue(background) > 245)
        flattened.recycle()
        val webp = MediaEditor.export(source, "image/png", ExportPreset.Custom(OutputFormat.WEBP, 640, 70), folder)
        assertEquals("image/webp", webp.mime)
        assertEquals(640, MediaEditor.inspect(webp.file).width)
        assertTrue(originalBytes.contentEquals(source.readBytes()))
    }
}
