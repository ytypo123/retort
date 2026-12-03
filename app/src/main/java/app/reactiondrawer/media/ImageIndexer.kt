package app.reactiondrawer.media

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import app.reactiondrawer.data.IndexTarget
import app.reactiondrawer.data.IndexedImage
import java.io.File
import java.io.IOException

/** Bundled Latin-script recognition. Every operation runs on a worker thread. */
internal class ImageIndexer(context: Context) : AutoCloseable {
    private val recognizer = TessBaseAPI()

    init {
        try {
            val root = File(context.noBackupFilesDir, "ocr-v1")
            val models = File(root, "tessdata")
            check(models.mkdirs() || models.isDirectory)
            val model = File(models, "eng.traineddata")
            if (model.length() != 4_113_088L) {
                val stage = File.createTempFile("eng-", ".part", models)
                try {
                    context.assets.open("tessdata/eng.traineddata").use { input ->
                        stage.outputStream().use { input.copyTo(it) }
                    }
                    check(stage.renameTo(model))
                } finally {
                    stage.delete()
                }
            }
            check(recognizer.init(root.path, "eng", TessBaseAPI.OEM_LSTM_ONLY))
            recognizer.pageSegMode = TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT
        } catch (error: Exception) {
            recognizer.recycle()
            throw error
        }
    }

    fun analyze(target: IndexTarget, file: File): IndexedImage {
        val info = try {
            MediaEditor.inspect(file)
        } catch (_: IOException) {
            return IndexedImage(target.hash, "", null, 0.0)
        } catch (_: IllegalArgumentException) {
            return IndexedImage(target.hash, "", null, 0.0)
        }
        if (info.animated) return IndexedImage(target.hash, "", null, 0.0)

        val bitmap = try {
            MediaEditor.thumbnail(file, 1600)
        } catch (_: IOException) {
            return IndexedImage(target.hash, "", null, 0.0)
        }
        try {
            recognizer.setImage(bitmap)
            val text = recognizer.getUTF8Text().orEmpty()
            val hash = fingerprint(bitmap).takeIf { it != 0L && it != -1L }
            return IndexedImage(target.hash, text.trim().take(16_000), hash,
                info.width.toDouble() / info.height)
        } finally {
            recognizer.clear()
            bitmap.recycle()
        }
    }

    private fun fingerprint(bitmap: Bitmap): Long {
        val scaled = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
        val pixels = IntArray(72)
        scaled.getPixels(pixels, 0, 9, 0, 0, 9, 8)
        if (scaled !== bitmap) scaled.recycle()
        fun luminance(argb: Int): Int {
            val red = (argb shr 16) and 255
            val green = (argb shr 8) and 255
            val blue = argb and 255
            return (299 * red + 587 * green + 114 * blue) * (argb ushr 24)
        }
        var result = 0L
        for (y in 0 until 8) for (x in 0 until 8) {
            val index = 9 * y + x
            if (luminance(pixels[index]) > luminance(pixels[index + 1])) result = result or (1L shl (8 * y + x))
        }
        return result
    }

    override fun close() = recognizer.recycle()
}
