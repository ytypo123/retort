package app.reactiondrawer.data

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale

internal fun copyAndHash(input: InputStream, output: OutputStream): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val count = input.read(buffer)
        if (count == -1) break
        digest.update(buffer, 0, count)
        output.write(buffer, 0, count)
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

internal fun detectMediaType(file: File): String {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outMimeType?.startsWith("image/") == true) {
        return bounds.outMimeType.lowercase(Locale.ROOT)
    }
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(file.path)
        val type = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
        val video = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
        if (video == "yes" && type?.startsWith("video/") == true) return type.lowercase(Locale.ROOT)
    } catch (e: RuntimeException) {
        throw IOException("Unsupported or unreadable media", e)
    } finally {
        retriever.release()
    }
    throw IOException("Unsupported or unreadable media")
}

internal fun syncDirectory(directory: File) {
    val descriptor = Os.open(directory.path, OsConstants.O_RDONLY, 0)
    try {
        Os.fsync(descriptor)
    } finally {
        Os.close(descriptor)
    }
}
