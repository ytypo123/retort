package app.reactiondrawer.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import org.json.JSONObject
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Crop coordinates use the EXIF-oriented source, before clockwise quarter turns and captioning. */
data class EditRecipe(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
    val turns: Int = 0,
    val caption: String = "",
    val captionAtTop: Boolean = false,
) {
    init {
        require(left in 0f..1f && right in 0f..1f && left < right)
        require(top in 0f..1f && bottom in 0f..1f && top < bottom)
        require(turns in 0..3 && caption.length <= CAPTION_LIMIT)
    }

    fun toJson(): String = JSONObject().apply {
        put("version", 1)
        put("left", left.toDouble())
        put("top", top.toDouble())
        put("right", right.toDouble())
        put("bottom", bottom.toDouble())
        put("turns", turns)
        put("caption", caption)
        put("captionAtTop", captionAtTop)
    }.toString()

    companion object {
        const val CAPTION_LIMIT = 160

        fun fromJson(text: String?): EditRecipe {
            if (text == null) return EditRecipe()
            val data = JSONObject(text)
            require(data.getInt("version") == 1)
            return EditRecipe(
                data.getDouble("left").toFloat(), data.getDouble("top").toFloat(),
                data.getDouble("right").toFloat(), data.getDouble("bottom").toFloat(),
                data.getInt("turns"), data.getString("caption"), data.getBoolean("captionAtTop")
            )
        }
    }
}

data class MediaInfo(val width: Int, val height: Int, val animated: Boolean)
data class ExportFile(val file: File, val mime: String)
enum class OutputFormat(val mime: String, val extension: String) {
    JPEG("image/jpeg", "jpg"), PNG("image/png", "png"), WEBP("image/webp", "webp")
}
sealed class ExportPreset {
    object Original : ExportPreset()
    object Messaging : ExportPreset()
    data class Custom(val format: OutputFormat, val maxEdge: Int, val quality: Int) : ExportPreset()
}

object MediaEditor {
    // Bound both working bitmaps even for panoramas and oversized inputs.
    const val MAX_EDGE = 2560
    private const val MAX_PIXELS = 4_000_000
    private const val MESSAGE_BYTES = 1_000_000L

    // ImageDecoder exposes the oriented dimensions and animation flag in its header callback.
    // Stop at the header so a large source is never fully decoded just to inspect it.
    private class Header(val info: MediaInfo) : RuntimeException(null, null, false, false)

    fun inspect(source: File): MediaInfo {
        try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { _, info, _ ->
                throw Header(MediaInfo(info.size.width, info.size.height, info.isAnimated))
            }.recycle()
        } catch (header: Header) {
            return header.info
        }
        throw IOException("Missing image header")
    }

    fun editable(source: File, mime: String): Boolean {
        if (!mime.startsWith("image/")) return false
        return try {
            !inspect(source).animated
        } catch (_: IOException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    /** First frame is for display only. A rendered export never silently flattens an animation. */
    fun thumbnail(source: File, edge: Int): Bitmap = decode(source, edge, allowAnimated = true)

    private fun decode(source: File, edge: Int, allowAnimated: Boolean): Bitmap {
        require(edge in 1..MAX_EDGE)
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { decoder, info, _ ->
            require(allowAnimated || !info.isAnimated) { "Animated source" }
            val (w, h) = info.size.let { it.width to it.height }
            val scale = minOf(
                1.0, edge.toDouble() / max(w, h),
                kotlin.math.sqrt(MAX_PIXELS.toDouble() / (w.toDouble() * h))
            )
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            decoder.setTargetSize(max(1, (w * scale).roundToInt()), max(1, (h * scale).roundToInt()))
        }
    }

    fun render(source: File, recipe: EditRecipe, maxEdge: Int): Bitmap {
        // Decode extra surrounding pixels for crops while retaining the same memory ceiling.
        val fraction = max(recipe.right - recipe.left, recipe.bottom - recipe.top)
        val decodeEdge = (maxEdge / fraction).coerceAtMost(MAX_EDGE.toFloat()).roundToInt()
        val decoded = decode(source, decodeEdge, allowAnimated = false)
        try {
            return renderBitmap(decoded, recipe, maxEdge)
        } finally {
            decoded.recycle()
        }
    }

    fun renderBitmap(decoded: Bitmap, recipe: EditRecipe, maxEdge: Int): Bitmap {
        require(maxEdge in 1..MAX_EDGE)
        val x = (recipe.left * decoded.width).roundToInt().coerceIn(0, decoded.width - 1)
        val y = (recipe.top * decoded.height).roundToInt().coerceIn(0, decoded.height - 1)
        val crop = Rect(x, y,
            (recipe.right * decoded.width).roundToInt().coerceIn(x + 1, decoded.width),
            (recipe.bottom * decoded.height).roundToInt().coerceIn(y + 1, decoded.height))
        val scale = min(1.0, maxEdge.toDouble() / max(crop.width(), crop.height()))
        val w = max(1, (crop.width() * scale).roundToInt())
        val h = max(1, (crop.height() * scale).roundToInt())
        val swap = recipe.turns % 2 != 0
        val result = Bitmap.createBitmap(if (swap) h else w, if (swap) w else h, Bitmap.Config.ARGB_8888)
        result.setHasAlpha(decoded.hasAlpha())
        val canvas = Canvas(result)
        canvas.save()
        canvas.translate(result.width / 2f, result.height / 2f)
        canvas.rotate(recipe.turns * 90f)
        canvas.drawBitmap(decoded, crop, RectF(-w / 2f, -h / 2f, w / 2f, h / 2f),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        canvas.restore()
        if (recipe.caption.isNotBlank()) drawCaption(canvas, result, recipe)
        return result
    }

    private fun drawCaption(canvas: Canvas, bitmap: Bitmap, recipe: EditRecipe) {
        val w = bitmap.width
        val h = bitmap.height
        val pad = min(w, h) * .055f
        val width = max(1, (w - 2f * pad).roundToInt())
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            textSize = max(1f, min(w, h) * .102f)
            color = Color.WHITE
        }
        fun layout() = StaticLayout.Builder.obtain(recipe.caption, 0, recipe.caption.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false).build()
        var text = layout()
        while (text.height > max(1f, h * .45f) && paint.textSize > 1f) {
            paint.textSize = max(1f, paint.textSize * .8f)
            text = layout()
        }
        canvas.save()
        canvas.translate((w - width) / 2f, if (recipe.captionAtTop) pad else (h - text.height - pad))
        paint.color = Color.BLACK
        paint.strokeWidth = max(.5f, paint.textSize * .12f)
        paint.strokeJoin = Paint.Join.ROUND
        paint.style = Paint.Style.STROKE
        text.draw(canvas)
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        text.draw(canvas)
        canvas.restore()
    }

    /** Original returns exactly the source. Callers own all files created in outputDir. */
    fun export(source: File, mime: String, preset: ExportPreset, outputDir: File): ExportFile {
        if (preset == ExportPreset.Original) return ExportFile(source, mime)
        require(mime.startsWith("image/"))
        val settings = preset as? ExportPreset.Custom
        val bitmap = decode(source, settings?.maxEdge ?: 1280, allowAnimated = false)
        try {
            if (settings != null) {
                require(settings.quality in 1..100)
                return write(bitmap, settings.format, settings.quality, outputDir)
            }
            val transparent = hasTransparentPixels(bitmap)
            val format = if (transparent) OutputFormat.PNG else OutputFormat.JPEG
            var current = bitmap
            try {
                while (true) {
                    val output = write(current, format, 84, outputDir)
                    if (output.file.length() <= MESSAGE_BYTES) return output
                    output.file.delete()
                    val smaller = Bitmap.createScaledBitmap(current, max(1, current.width * 3 / 4),
                        max(1, current.height * 3 / 4), true)
                    if (current !== bitmap) current.recycle()
                    current = smaller
                }
            } finally {
                if (current !== bitmap) current.recycle()
            }
        } finally {
            bitmap.recycle()
        }
    }

    /** Writes a new linked remix. The caller deletes the returned temp file after storing the item. */
    fun saveRemix(source: File, recipe: EditRecipe, outputDir: File): ExportFile {
        val bitmap = render(source, recipe, MAX_EDGE)
        return try {
            write(bitmap, OutputFormat.PNG, 100, outputDir)
        } finally {
            bitmap.recycle()
        }
    }

    private fun hasTransparentPixels(bitmap: Bitmap): Boolean {
        if (!bitmap.hasAlpha()) return false
        val row = IntArray(bitmap.width)
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(row, 0, row.size, 0, y, row.size, 1)
            if (row.any { (it ushr 24) != 255 }) return true
        }
        return false
    }

    @Suppress("DEPRECATION")
    private fun write(bitmap: Bitmap, format: OutputFormat, quality: Int, dir: File): ExportFile {
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("Cache unavailable")
        val target = File.createTempFile("reaction-", ".${format.extension}", dir)
        var complete = false
        var output = bitmap
        try {
            if (format == OutputFormat.JPEG && bitmap.hasAlpha()) {
                output = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
                Canvas(output).apply {
                    drawColor(Color.WHITE)
                    drawBitmap(bitmap, null, Rect(0, 0, output.width, output.height), null)
                }
            }
            val encoder = when (format) {
                OutputFormat.JPEG -> Bitmap.CompressFormat.JPEG
                OutputFormat.PNG -> Bitmap.CompressFormat.PNG
                OutputFormat.WEBP -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY
                    else Bitmap.CompressFormat.WEBP
            }
            target.outputStream().use {
                if (!output.compress(encoder, quality, it)) throw IOException("Image encoding failed")
            }
            complete = true
            return ExportFile(target, format.mime)
        } finally {
            if (output !== bitmap) output.recycle()
            if (!complete) target.delete()
        }
    }
}
