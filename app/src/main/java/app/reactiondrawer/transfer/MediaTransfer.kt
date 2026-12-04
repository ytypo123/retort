package app.reactiondrawer.transfer

import app.reactiondrawer.data.Item
import app.reactiondrawer.data.Source
import app.reactiondrawer.data.copyAndHash
import app.reactiondrawer.data.detectMediaType
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

internal enum class TransferFormat(val mime: String, val filename: String) {
    ZIP("application/zip", "ReactionDrawer-transfer.zip"),
    PNG("image/png", "reaction-tagged.png"),
    MP4("video/mp4", "retort-tagged.mp4");

    companion object {
        fun embedded(mime: String?): TransferFormat? = when (mime) {
            PNG.mime -> PNG
            MP4.mime -> MP4
            else -> null
        }
    }
}

internal data class TransferOptions(val tags: Boolean = true, val titleAndDescription: Boolean = false,
    val sources: Boolean = false, val filenames: Boolean = false)

internal data class TransferMetadata(val title: String, val description: String, val tags: List<String>,
    val sources: List<Source>, val filenames: List<String>) {
    fun choose(options: TransferOptions) = copy(
        title = title.takeIf { options.titleAndDescription }.orEmpty(),
        description = description.takeIf { options.titleAndDescription }.orEmpty(),
        tags = if (options.tags) tags else emptyList(),
        sources = if (options.sources) sources else emptyList(),
        filenames = if (options.filenames) filenames else emptyList()
    )

    fun json(): JSONObject = JSONObject()
        .put("title", title.take(1000)).put("description", description.take(16_000))
        .put("tags", JSONArray(tags.take(300).map { it.take(256) }))
        .put("filenames", JSONArray(filenames.take(50).map { it.take(512) }))
        .put("sources", JSONArray(sources.take(20).map { source ->
            JSONObject().put("title", source.title.take(1000)).put("text", source.text.take(4000))
                .put("url", source.url.take(2048)).put("app", source.app.take(256))
        }))

    companion object {
        fun from(item: Item) = TransferMetadata(item.title, item.description, item.tags, item.sources, item.filenames)

        fun read(input: JSONObject): TransferMetadata {
            fun strings(key: String, max: Int, limit: Int): List<String> {
                val list = input.getJSONArray(key)
                require(list.length() <= max)
                return List(list.length()) { checked(list.get(it), limit) }
            }
            val sources = input.getJSONArray("sources")
            require(sources.length() <= 20)
            return TransferMetadata(checked(input.get("title"), 1000), checked(input.get("description"), 16_000),
                strings("tags", 300, 256), List(sources.length()) { index ->
                    val source = sources.getJSONObject(index)
                    Source(checked(source.get("title"), 1000), checked(source.get("text"), 4000),
                        checked(source.get("url"), 2048), checked(source.get("app"), 256))
                }, strings("filenames", 50, 512))
        }

        private fun checked(value: Any, limit: Int): String {
            require(value is String && value.length <= limit)
            return value
        }
    }
}

internal data class TransferItem(val hash: String, val mime: String, val file: File, val metadata: TransferMetadata)

internal class PreparedTransfer(val items: List<TransferItem>, private val staging: File) : Closeable {
    override fun close() { staging.deleteRecursively() }
}

internal object MediaTransfer {
    const val MAX_ITEMS = 200
    private const val MAX_BYTES = 512L * 1024 * 1024
    private const val MAX_MANIFEST = 2 * 1024 * 1024
    private const val MANIFEST = "transfer.json"
    private const val FORMAT = "org.reactiondrawer.transfer"
    private const val PNG_FORMAT = "org.reactiondrawer.png-metadata"
    private const val MP4_FORMAT = "org.retort.mp4-metadata"
    private val digest = Regex("[0-9a-f]{64}")

    fun writePng(item: Item, options: TransferOptions, output: OutputStream) {
        require(item.mime == "image/png")
        val metadata = TransferMetadata.from(item).choose(options).json()
        val text = JSONObject().put("format", PNG_FORMAT).put("version", 1).put("metadata", metadata)
            .toString().toByteArray(Charsets.UTF_8)
        requireNotNull(item.file).inputStream().use { PngMetadata.rewrite(it, output, text) }
    }

    fun writeMp4(item: Item, options: TransferOptions, output: OutputStream) {
        require(item.mime == TransferFormat.MP4.mime)
        val metadata = TransferMetadata.from(item).choose(options).json()
        val text = JSONObject().put("format", MP4_FORMAT).put("version", 1).put("metadata", metadata)
            .toString().toByteArray(Charsets.UTF_8)
        Mp4Metadata.write(requireNotNull(item.file), output, text)
    }

    fun writeBundle(items: List<Item>, options: TransferOptions, output: OutputStream, cache: File) {
        require(items.size in 1..MAX_ITEMS && items.all { it.file != null })
        val staging = stage(cache)
        try {
            val files = LinkedHashMap<String, Pair<String, File>>()
            val rows = JSONArray()
            var total = 0L
            val byOriginal = HashMap<String, Pair<String, File>>()
            for (item in items) {
                val source = requireNotNull(item.file)
                val type = requireNotNull(item.mime)
                val (hash, prepared) = byOriginal.getOrPut(source.name) {
                    require(digest.matches(source.name))
                    val taggedMp4 = if (type == TransferFormat.MP4.mime) {
                        Mp4Metadata.inspect(source, requireFileType = false).takeIf { it.metadata != null }
                    } else null
                    if (type != TransferFormat.PNG.mime && taggedMp4 == null) source.name to source else {
                        val clean = File(staging, source.name)
                        val sha = MessageDigest.getInstance("SHA-256")
                        DigestOutputStream(clean.outputStream().buffered(), sha).use { target ->
                            if (taggedMp4 != null) Mp4Metadata.copyOriginal(source, target, taggedMp4.originalBytes)
                            else source.inputStream().use { PngMetadata.rewrite(it, target) }
                        }
                        sha.digest().joinToString("") { "%02x".format(it) } to clean
                    }
                }
                if (hash !in files) {
                    total += prepared.length()
                    require(total <= MAX_BYTES)
                    files[hash] = type to prepared
                }
                rows.put(JSONObject().put("sha256", hash).put("mime", type)
                    .put("metadata", TransferMetadata.from(item).choose(options).json()))
            }
            val manifest = JSONObject().put("format", FORMAT).put("version", 1).put("items", rows)
                .toString().toByteArray(Charsets.UTF_8)
            require(manifest.size <= MAX_MANIFEST)
            ZipOutputStream(output.buffered()).use { zip ->
                zip.putNextEntry(ZipEntry(MANIFEST))
                zip.write(manifest)
                zip.closeEntry()
                zip.setLevel(java.util.zip.Deflater.NO_COMPRESSION)
                for ((hash, content) in files) {
                    zip.putNextEntry(ZipEntry("media/$hash"))
                    content.second.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        } finally { staging.deleteRecursively() }
    }

    fun prepare(input: InputStream, cache: File): PreparedTransfer {
        val staging = stage(cache)
        try {
            val stream = PushbackInputStream(input.buffered(), 8)
            val prefix = ByteArray(8)
            java.io.DataInputStream(stream).readFully(prefix)
            stream.unread(prefix)
            val items = if (prefix.contentEquals(PngMetadata.signature)) {
                val file = File(staging, "untagged.png")
                val text = file.outputStream().buffered().use { PngMetadata.rewrite(stream, it) }
                    ?: throw IOException("PNG has no Reaction Drawer metadata")
                val json = JSONObject(text.toString(Charsets.UTF_8))
                require(json.getString("format") == PNG_FORMAT && json.getInt("version") == 1)
                require(detectMediaType(file) == "image/png")
                val hash = file.inputStream().use { copyAndHash(it, DiscardBytes) }
                listOf(TransferItem(hash, "image/png", file, TransferMetadata.read(json.getJSONObject("metadata"))))
            } else if (prefix[0].toInt() == 'P'.code && prefix[1].toInt() == 'K'.code) {
                val file = File(staging, "incoming.zip")
                file.outputStream().buffered().use { copyBounded(stream, it, MAX_BYTES + 4_194_304) }
                readZip(file, staging).also { file.delete() }
            } else {
                val file = File(staging, "untagged.mp4")
                file.outputStream().buffered().use { copyBounded(stream, it, Mp4Metadata.MAX_TAGGED_FILE) }
                val container = Mp4Metadata.inspect(file)
                require(container.originalBytes <= Mp4Metadata.MAX_FILE)
                val text = container.metadata ?: throw IOException("MP4 has no Retort metadata")
                val json = JSONObject(text.toString(Charsets.UTF_8))
                require(json.getString("format") == MP4_FORMAT && json.getInt("version") == 1)
                val metadata = TransferMetadata.read(json.getJSONObject("metadata"))
                java.io.RandomAccessFile(file, "rw").use { it.setLength(container.originalBytes) }
                require(detectMediaType(file) == TransferFormat.MP4.mime)
                val hash = file.inputStream().use { copyAndHash(it, DiscardBytes) }
                listOf(TransferItem(hash, TransferFormat.MP4.mime, file, metadata))
            }
            return PreparedTransfer(items, staging)
        } catch (failure: Exception) {
            staging.deleteRecursively()
            throw failure
        }
    }

    private fun readZip(file: File, staging: File): List<TransferItem> = ZipFile(file).use { zip ->
        require(zip.size() in 2..MAX_ITEMS + 1)
        val named = zip.entries().asSequence().associateBy { it.name }
        require(named.size == zip.size())
        val manifest = named[MANIFEST] ?: throw IOException("Missing transfer manifest")
        require(!manifest.isDirectory && manifest.size in 1..MAX_MANIFEST.toLong())
        val buffer = java.io.ByteArrayOutputStream()
        zip.getInputStream(manifest).use { copyBounded(it, buffer, MAX_MANIFEST.toLong()) }
        verifyCrc(manifest, buffer.toByteArray())
        val json = JSONObject(buffer.toString("UTF-8"))
        require(json.getString("format") == FORMAT && json.getInt("version") == 1)
        val rows = json.getJSONArray("items")
        require(rows.length() in 1..MAX_ITEMS)
        var total = 0L
        val unpacked = HashMap<String, Pair<String, File>>()
        val items = List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            val hash = row.getString("sha256")
            require(digest.matches(hash))
            val type = row.getString("mime")
            val metadata = TransferMetadata.read(row.getJSONObject("metadata"))
            val (detected, media) = unpacked.getOrPut(hash) {
                val payload = named["media/$hash"] ?: throw IOException("Missing media")
                require(!payload.isDirectory && payload.size in 1..(MAX_BYTES - total))
                val target = File(staging, hash)
                val sha = MessageDigest.getInstance("SHA-256")
                val crc = java.util.zip.CRC32()
                val written = DigestOutputStream(target.outputStream().buffered(), sha).use { output ->
                    zip.getInputStream(payload).use { input ->
                        copyBounded(java.util.zip.CheckedInputStream(input, crc), output, MAX_BYTES - total)
                    }
                }
                require(written == payload.size && crc.value == payload.crc && sha.digest().joinToString("") { "%02x".format(it) } == hash)
                total += written
                detectMediaType(target) to target
            }
            require(detected == type)
            TransferItem(hash, type, media, metadata)
        }
        require(named.keys == unpacked.keys.map { "media/$it" }.toSet() + MANIFEST)
        items
    }

    private fun verifyCrc(entry: ZipEntry, bytes: ByteArray) {
        require(java.util.zip.CRC32().apply { update(bytes) }.value == entry.crc)
    }

    private fun copyBounded(input: InputStream, output: OutputStream, max: Long): Long {
        val buffer = ByteArray(64 * 1024)
        var count = 0L
        while (true) {
            val bytes = input.read(buffer)
            if (bytes < 0) return count
            count += bytes
            require(count <= max) { "Transfer is too large" }
            output.write(buffer, 0, bytes)
        }
    }

    private fun stage(cache: File): File {
        val parent = File(cache, "transfer-staging")
        require(parent.mkdirs() || parent.isDirectory)
        val expiry = System.currentTimeMillis() - java.util.concurrent.TimeUnit.DAYS.toMillis(1)
        parent.listFiles()?.filter { it.lastModified() < expiry }?.forEach(File::deleteRecursively)
        return File(parent, java.util.UUID.randomUUID().toString()).apply { check(mkdir()) }
    }

    private object DiscardBytes : OutputStream() {
        override fun write(b: Int) = Unit
        override fun write(b: ByteArray, off: Int, len: Int) = Unit
    }
}
