package app.reactiondrawer.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.os.SystemClock
import com.squareup.gifencoder.GifEncoder
import com.squareup.gifencoder.ImageOptions
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

internal data class ClipInfo(val width: Int, val height: Int, val durationMs: Long, val gif: Boolean)
internal data class ClipExport(val startMs: Long, val endMs: Long, val edge: Int, val fps: Int)

internal object AnimationConverter {
    const val MAX_CLIP_MS = 10_000L
    private const val AVC = "video/avc"
    @Suppress("DEPRECATION")
    private const val PLANAR = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar
    @Suppress("DEPRECATION")
    private const val SEMIPLANAR = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar

    fun inspect(source: File, mime: String): ClipInfo = frames(source, mime).use { it.info }

    suspend fun convert(source: File, mime: String, options: ClipExport, directory: File): ExportFile {
        require(options.edge in 160..640 && options.fps in 5..15)
        require(options.startMs >= 0 && options.endMs > options.startMs && options.endMs - options.startMs <= MAX_CLIP_MS)
        return frames(source, mime).use { input ->
            require(options.endMs <= input.info.durationMs)
            val scale = minOf(1f, options.edge.toFloat() / maxOf(input.info.width, input.info.height))
            val contentWidth = (input.info.width * scale).roundToInt().coerceAtLeast(1)
            val contentHeight = (input.info.height * scale).roundToInt().coerceAtLeast(1)
            // Keep the aspect ratio while allowing hardware encoders that require macroblock alignment.
            fun aligned(value: Int) = if (input.info.gif) ((value + 15) / 16 * 16).coerceAtLeast(32) else value
            val width = aligned(contentWidth)
            val height = aligned(contentHeight)
            val count = ((options.endMs - options.startMs) * options.fps + 999) / 1000
            val frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            var output: File? = null
            try {
                if (!directory.mkdirs() && !directory.isDirectory) throw IOException("Could not create export folder")
                val file = File.createTempFile("clip-", if (input.info.gif) ".mp4" else ".gif", directory)
                output = file
                val canvas = Canvas(frame)
                val pixels = IntArray(width * height)
                suspend fun readFrame(index: Int) {
                    coroutineContext.ensureActive()
                    canvas.drawColor(Color.WHITE)
                    val save = canvas.save()
                    canvas.translate((width - contentWidth) / 2f, (height - contentHeight) / 2f)
                    input.draw(options.startMs + index * 1000L / options.fps, canvas, contentWidth, contentHeight)
                    canvas.restoreToCount(save)
                    frame.getPixels(pixels, 0, width, 0, 0, width, height)
                }
                if (input.info.gif) encodeMp4(file, width, height, options.fps, count.toInt(), pixels, ::readFrame)
                else file.outputStream().buffered().use { stream ->
                    val encoder = GifEncoder(stream, width, height, 0)
                    for (index in 0 until count.toInt()) {
                        readFrame(index)
                        val delay = if (index == count.toInt() - 1)
                            options.endMs - options.startMs - index * 1000L / options.fps
                        else (index + 1) * 1000L / options.fps - index * 1000L / options.fps
                        for (i in pixels.indices) pixels[i] = pixels[i] and 0x00ffffff
                        encoder.addImage(pixels, width, ImageOptions().setDelay(delay.coerceAtLeast(10L), TimeUnit.MILLISECONDS))
                    }
                    encoder.finishEncoding()
                }
                require(file.length() > 0L)
                ExportFile(file, if (input.info.gif) "video/mp4" else "image/gif")
            } catch (failure: Exception) {
                output?.delete()
                throw failure
            } finally {
                frame.recycle()
            }
        }
    }

    private interface Frames : AutoCloseable {
        val info: ClipInfo
        fun draw(timeMs: Long, canvas: Canvas, width: Int, height: Int)
    }

    private fun frames(source: File, mime: String): Frames = when (mime) {
        "image/gif" -> gif(source)
        "video/mp4" -> video(source)
        else -> throw IOException("Unsupported animation conversion")
    }

    @Suppress("DEPRECATION")
    private fun gif(source: File): Frames {
        val header = MediaEditor.inspect(source)
        require(header.width.toLong() * header.height <= 12_000_000L && source.length() <= 48L * 1024 * 1024)
        val movie = Movie.decodeFile(source.path) ?: throw IOException("Could not decode GIF")
        require(movie.width() > 0 && movie.height() > 0)
        return object : Frames {
            override val info = ClipInfo(movie.width(), movie.height(), movie.duration().toLong().takeIf { it > 0 } ?: 1000, true)
            override fun draw(timeMs: Long, canvas: Canvas, width: Int, height: Int) {
                movie.setTime(timeMs.toInt())
                val save = canvas.save()
                canvas.scale(width.toFloat() / info.width, height.toFloat() / info.height)
                movie.draw(canvas, 0f, 0f)
                canvas.restoreToCount(save)
            }
            override fun close() = Unit
        }
    }

    private fun video(source: File): Frames {
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(source.path)
            val width = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            val sideways = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) in listOf("90", "270")
            require(width > 0 && height > 0 && duration > 0)
            return object : Frames {
                override val info = ClipInfo(if (sideways) height else width, if (sideways) width else height, duration, false)
                override fun draw(timeMs: Long, canvas: Canvas, width: Int, height: Int) {
                    val frame = reader.getScaledFrameAtTime(timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST, width, height)
                        ?: throw IOException("Could not read video frame")
                    try {
                        canvas.drawBitmap(frame, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
                    } finally { frame.recycle() }
                }
                override fun close() = reader.release()
            }
        } catch (failure: Exception) {
            reader.release()
            throw failure
        }
    }

    private suspend fun encodeMp4(output: File, width: Int, height: Int, fps: Int, frames: Int,
        pixels: IntArray, readFrame: suspend (Int) -> Unit) {
        val codecFormat = MediaFormat.createVideoFormat(AVC, width, height).apply {
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_BIT_RATE, (width * height * fps * 2).coerceIn(160_000, 2_500_000))
        }
        val (encoder, color) = chooseEncoder(codecFormat, width, height, fps)
        var muxer: MediaMuxer? = null
        var track = -1
        var started = false
        var completed = false
        try {
            val writer = MediaMuxer(output.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = writer
            codecFormat.setInteger(MediaFormat.KEY_COLOR_FORMAT, color)
            encoder.configure(codecFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            val bytes = ByteArray(width * height * 3 / 2)
            val info = MediaCodec.BufferInfo()
            var supplied = 0
            var inputDone = false
            var lastProgress = SystemClock.elapsedRealtime()
            while (!completed) {
                coroutineContext.ensureActive()
                if (SystemClock.elapsedRealtime() - lastProgress > 15_000L) throw IOException("Video encoder stalled")
                if (!inputDone) {
                    val index = encoder.dequeueInputBuffer(2_000)
                    if (index >= 0) {
                        val timestamp = supplied * 1_000_000L / fps
                        val length = if (supplied == frames) 0 else {
                            readFrame(supplied)
                            toYuv(pixels, bytes, width, height, color == SEMIPLANAR)
                            val buffer = requireNotNull(encoder.getInputBuffer(index))
                            buffer.clear()
                            buffer.put(bytes)
                            bytes.size
                        }
                        inputDone = length == 0
                        encoder.queueInputBuffer(index, 0, length, timestamp,
                            if (inputDone) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        supplied++
                        lastProgress = SystemClock.elapsedRealtime()
                    }
                }
                when (val index = encoder.dequeueOutputBuffer(info, 5_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        check(!started)
                        track = writer.addTrack(encoder.outputFormat)
                        writer.start()
                        started = true
                        lastProgress = SystemClock.elapsedRealtime()
                    }
                    else -> if (index >= 0) {
                        try {
                            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                val buffer = requireNotNull(encoder.getOutputBuffer(index))
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                check(started)
                                writer.writeSampleData(track, buffer, info)
                            }
                            completed = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            lastProgress = SystemClock.elapsedRealtime()
                        } finally { encoder.releaseOutputBuffer(index, false) }
                    }
                }
            }
            check(started)
            writer.stop()
            started = false
        } finally {
            try { encoder.release() } finally {
                if (started) runCatching { muxer?.stop() }
                muxer?.release()
            }
        }
    }

    private fun chooseEncoder(format: MediaFormat, width: Int, height: Int, fps: Int): Pair<MediaCodec, Int> {
        for (info in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder && AVC in it.supportedTypes }) {
            val capabilities = info.getCapabilitiesForType(AVC)
            val video = capabilities.videoCapabilities ?: continue
            if (!video.areSizeAndRateSupported(width, height, fps.toDouble())) continue
            for (color in listOf(PLANAR, SEMIPLANAR)) {
                if (color !in capabilities.colorFormats) continue
                format.setInteger(MediaFormat.KEY_COLOR_FORMAT, color)
                if (capabilities.isFormatSupported(format)) {
                    try { return MediaCodec.createByCodecName(info.name) to color } catch (_: IOException) { continue }
                }
            }
        }
        throw IOException("This device has no compatible H.264 encoder for the requested size")
    }

    /** BT.601 limited-range luma, with chroma averaged over each 2×2 block. */
    private fun toYuv(rgb: IntArray, out: ByteArray, width: Int, height: Int, interleaved: Boolean) {
        val luma = width * height
        var uv = 0
        for (y in 0 until height step 2) for (x in 0 until width step 2) {
            var rSum = 0
            var gSum = 0
            var bSum = 0
            for (dy in 0..1) for (dx in 0..1) {
                val index = (y + dy) * width + x + dx
                val pixel = rgb[index]
                val r = (pixel shr 16) and 255
                val g = (pixel shr 8) and 255
                val b = pixel and 255
                out[index] = (((66*r + 129*g + 25*b + 128) shr 8) + 16).toByte()
                rSum += r; gSum += g; bSum += b
            }
            val u = (((-38*rSum - 74*gSum + 112*bSum + 512) shr 10) + 128).toByte()
            val v = (((112*rSum - 94*gSum - 18*bSum + 512) shr 10) + 128).toByte()
            if (interleaved) {
                out[luma + uv * 2] = u
                out[luma + uv * 2 + 1] = v
            } else {
                out[luma + uv] = u
                out[luma + luma / 4 + uv] = v
            }
            uv++
        }
    }
}
