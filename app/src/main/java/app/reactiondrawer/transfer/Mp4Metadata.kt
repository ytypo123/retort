package app.reactiondrawer.transfer

import java.io.DataOutputStream
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.UUID

/** A top-level ISO BMFF UUID box. Keeping it last preserves every original byte and offset. */
internal object Mp4Metadata {
    private const val UUID_BOX = 0x75756964
    private const val FILE_TYPE_BOX = 0x66747970
    private const val UUID_HEADER_SIZE = 24
    private const val MAX_METADATA = 128 * 1024
    const val MAX_FILE = 512L * 1024 * 1024
    const val MAX_TAGGED_FILE = MAX_FILE + UUID_HEADER_SIZE + MAX_METADATA
    private val identifier = UUID.fromString("9625d08e-ff87-45d7-8bcb-bf343227f329").let {
        ByteBuffer.allocate(16).putLong(it.mostSignificantBits).putLong(it.leastSignificantBits).array()
    }

    data class Container(val originalBytes: Long, val metadata: ByteArray?, val openEnded: Boolean)

    fun inspect(file: File, requireFileType: Boolean = true): Container = RandomAccessFile(file, "r").use { input ->
        val length = input.length()
        var start = 0L
        var hasFileType = false
        var openEnded = false
        var boxes = 0
        while (start < length) {
            require(++boxes <= 100_000 && length - start >= 8) { "Invalid MP4 box header" }
            input.seek(start)
            val size = input.readInt().toLong() and 0xffffffffL
            val type = input.readInt()
            val sizeOfBox = when (size) {
                0L -> length - start
                1L -> {
                    require(length - start >= 16)
                    input.readLong()
                }
                else -> size
            }
            val header = input.filePointer - start
            require(sizeOfBox in header..(length - start)) { "Invalid MP4 box size" }
            val end = start + sizeOfBox
            if (type == FILE_TYPE_BOX) {
                require(sizeOfBox - header >= 8)
                hasFileType = true
            }
            if (type == UUID_BOX) {
                require(sizeOfBox - header >= identifier.size)
                val boxId = ByteArray(identifier.size).also(input::readFully)
                if (boxId.contentEquals(identifier)) {
                    val payloadSize = end - input.filePointer
                    require(hasFileType && size != 0L && end == length && payloadSize in 1L..MAX_METADATA.toLong()) {
                        "Invalid tagged MP4 box"
                    }
                    return@use Container(start, ByteArray(payloadSize.toInt()).also(input::readFully), false)
                }
            }
            if (size == 0L) openEnded = true
            start = end
        }
        require(hasFileType || !requireFileType) { "Missing MP4 file type" }
        Container(length, null, openEnded)
    }

    fun write(file: File, output: OutputStream, metadata: ByteArray) {
        val container = inspect(file)
        require(!container.openEnded && container.originalBytes <= MAX_FILE && metadata.size in 1..MAX_METADATA) {
            "MP4 cannot accept a trailing metadata box"
        }
        copyOriginal(file, output, container.originalBytes)
        DataOutputStream(output).apply {
            writeInt(UUID_HEADER_SIZE + metadata.size)
            writeInt(UUID_BOX)
            write(identifier)
            write(metadata)
        }
    }

    fun copyOriginal(file: File, output: OutputStream, bytes: Long) {
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            var remaining = bytes
            while (remaining > 0) {
                val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                check(count > 0) { "Incomplete MP4" }
                output.write(buffer, 0, count)
                remaining -= count
            }
        }
    }
}
