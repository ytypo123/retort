package app.reactiondrawer.transfer

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32

/** One uncompressed PNG iTXt chunk. Preserve the other chunks byte-for-byte. */
internal object PngMetadata {
    val signature = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
    const val MAX_TEXT = 128 * 1024
    private val keyword = "ReactionDrawer".toByteArray(Charsets.US_ASCII)
    private val header = keyword + ByteArray(5)
    private val textType = "iTXt".toByteArray(Charsets.US_ASCII)
    private const val MAX_CHUNK = 128 * 1024 * 1024
    private const val MAX_FILE = 512L * 1024 * 1024

    fun rewrite(input: InputStream, output: OutputStream, text: ByteArray? = null): ByteArray? {
        require(text == null || text.size <= MAX_TEXT)
        val source = DataInputStream(input.buffered())
        val target = DataOutputStream(output)
        require(ByteArray(signature.size).also(source::readFully).contentEquals(signature)) { "Invalid PNG signature" }
        target.write(signature)
        val buffer = ByteArray(32 * 1024)
        var found: ByteArray? = null
        var fileSize = signature.size.toLong()
        var first = true
        while (true) {
            val size = source.readInt()
            require(size in 0..MAX_CHUNK)
            fileSize += size + 12L
            require(fileSize <= MAX_FILE)
            val type = ByteArray(4).also(source::readFully)
            val name = type.toString(Charsets.US_ASCII)
            require(name.length == 4 && name.all { it in 'a'..'z' || it in 'A'..'Z' })
            if (first) require(name == "IHDR" && size == 13)
            first = false
            val crc = CRC32().apply { update(type) }
            val prefix = if (name == "iTXt" && size >= keyword.size + 1) {
                ByteArray(keyword.size + 1).also(source::readFully)
            } else ByteArray(0)
            crc.update(prefix)
            val own = prefix.contentEquals(keyword + byteArrayOf(0))
            if (own) {
                require(size <= header.size + MAX_TEXT && size >= header.size && found == null)
                val remainder = ByteArray(size - prefix.size).also(source::readFully)
                crc.update(remainder)
                require(remainder.take(4).all { it == 0.toByte() })
                found = remainder.copyOfRange(4, remainder.size)
            } else {
                if (name == "IEND") {
                    require(size == 0)
                    if (text != null) writeText(target, text)
                }
                target.writeInt(size)
                target.write(type)
                target.write(prefix)
                var remaining = size - prefix.size
                while (remaining > 0) {
                    val count = minOf(buffer.size, remaining)
                    source.readFully(buffer, 0, count)
                    target.write(buffer, 0, count)
                    crc.update(buffer, 0, count)
                    remaining -= count
                }
            }
            val checksum = source.readInt()
            require(checksum == crc.value.toInt()) { "Damaged PNG chunk" }
            if (!own) target.writeInt(checksum)
            if (name == "IEND") {
                require(source.read() == -1) { "Unexpected data after PNG end" }
                return found
            }
        }
    }

    private fun writeText(target: DataOutputStream, text: ByteArray) {
        target.writeInt(header.size + text.size)
        target.write(textType)
        target.write(header)
        target.write(text)
        target.writeInt(CRC32().apply { update(textType); update(header); update(text) }.value.toInt())
    }
}
