package app.reactiondrawer.data

import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteStatement
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Portable archives contain UTF-8 library.json and one media/<sha256> entry per original. */
internal object LibraryBackup {
    private const val MANIFEST = "library.json"
    private const val FORMAT = "app.reactiondrawer.backup"
    private const val MEDIA = "media/"
    private val sha256 = Regex("[0-9a-f]{64}")

    // Fixed schema keeps SQL identifiers and file paths independent of archive input.
    private data class Table(val name: String, val columns: List<String>, val orderBy: String)
    private val versionOne = listOf(
        Table("items", listOf("id", "title", "description", "dateAdded", "inbox", "hash", "mime", "parentId", "recipe"), "id"),
        Table("sources", listOf("id", "itemId", "title", "text", "url", "app"), "id"),
        Table("item_tags", listOf("itemId", "name"), "itemId,name"),
        Table("share_events", listOf("token", "itemId", "sharedAt"), "token")
    )
    private val versionTwo = versionOne + listOf(
        Table("collections", listOf("id", "name", "search"), "id"),
        Table("collection_members", listOf("collectionId", "itemId"), "collectionId,itemId"),
        Table("dismissed_suggestions", listOf("itemId"), "itemId"),
        Table("similarity_dismissals", listOf("firstId", "secondId"), "firstId,secondId")
    )
    private val tables = versionTwo + listOf(
        Table("filenames", listOf("itemId", "name"), "itemId,name"),
        Table("removed_originals", listOf("itemId"), "itemId"),
        Table("collection_rules", listOf("collectionId", "tag"), "collectionId")
    )
    private val integerColumns = setOf("id", "dateAdded", "inbox", "parentId", "itemId", "sharedAt", "collectionId", "firstId", "secondId")
    private val nullableColumns = setOf("hash", "mime", "parentId", "recipe", "search")

    /** The caller serializes library operations. This method closes the destination stream. */
    fun write(db: SupportSQLiteDatabase, blobs: File, output: OutputStream) {
        ZipOutputStream(output.buffered()).use { zip ->
            db.beginTransactionNonExclusive()
            try {
                zip.putNextEntry(ZipEntry(MANIFEST))
                val writer = JsonWriter(zip.writer(Charsets.UTF_8))
                writer.beginObject().name("format").value(FORMAT).name("version").value(3L)
                writer.name("tables").beginObject()
                for (table in tables) {
                    writer.name(table.name).beginArray()
                    db.query("SELECT ${table.columns.joinToString(",")} FROM ${table.name} ORDER BY ${table.orderBy}").use { rows ->
                        while (rows.moveToNext()) {
                            writer.beginObject()
                            table.columns.forEachIndexed { index, column ->
                                writer.name(column)
                                when {
                                    rows.isNull(index) -> writer.nullValue()
                                    column in integerColumns -> writer.value(rows.getLong(index))
                                    else -> writer.value(rows.getString(index))
                                }
                            }
                            writer.endObject()
                        }
                    }
                    writer.endArray()
                }
                writer.endObject().endObject()
                writer.flush()
                zip.closeEntry()

                // Media have already been encoded. Avoid spending battery recompressing them.
                zip.setLevel(Deflater.NO_COMPRESSION)
                for (hash in referencedHashes(db)) {
                    zip.putNextEntry(ZipEntry(MEDIA + hash))
                    val actual = File(blobs, hash).inputStream().use { copyAndHash(it, zip) }
                    validate(actual == hash, "Original failed its SHA-256 check")
                    zip.closeEntry()
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    /** A local seekable copy permits CRC checks and rejects incomplete ZIP directories. */
    fun restore(db: SupportSQLiteDatabase, blobs: File, input: InputStream) {
        if (!blobs.isDirectory && !blobs.mkdirs()) throw IOException("Cannot create media directory")
        val stage = File(blobs, ".restore-${UUID.randomUUID()}")
        if (!stage.mkdir()) throw IOException("Cannot create restore staging directory")
        try {
            val source = File(stage, "archive.zip")
            source.outputStream().buffered().use { output -> input.copyTo(output) }
            ZipFile(source).use { zip ->
                val media = mutableSetOf<String>()
                var manifest: ZipEntry? = null
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.name == MANIFEST) {
                        validate(manifest == null, "Duplicate manifest")
                        manifest = entry
                    } else {
                        val hash = entry.name.removePrefix(MEDIA)
                        validate(entry.name.startsWith(MEDIA) && sha256.matches(hash), "Unknown archive entry")
                        validate(media.add(hash), "Duplicate media entry")
                        readChecked(zip, entry) { stream ->
                            File(stage, hash).outputStream().use { file ->
                                validate(copyAndHash(stream, file) == hash, "Media failed its SHA-256 check")
                                file.fd.sync()
                            }
                        }
                    }
                }
                val metadata = manifest ?: throw IOException("Missing manifest")
                replace(db, blobs, stage, media) {
                    readChecked(zip, metadata) { stream ->
                        JsonReader(stream.reader(Charsets.UTF_8)).use { readManifest(db, it) }
                    }
                }
            }
        } finally {
            stage.deleteRecursively()
        }
    }

    private fun readChecked(zip: ZipFile, entry: ZipEntry, read: (InputStream) -> Unit) {
        val crc = CRC32()
        CheckedInputStream(zip.getInputStream(entry), crc).use { stream -> read(stream) }
        validate(entry.crc == crc.value, "Archive entry failed its CRC check")
    }

    private fun replace(db: SupportSQLiteDatabase, blobs: File, stage: File, media: Set<String>, load: () -> Unit) {
        val added = mutableListOf<File>()
        try {
            db.beginTransaction()
            try {
                db.execSQL("PRAGMA defer_foreign_keys=ON")
                for (table in tables.asReversed()) db.execSQL("DELETE FROM ${table.name}")
                load()
                db.execSQL("DELETE FROM image_index WHERE hash NOT IN (SELECT hash FROM items WHERE hash IS NOT NULL)")
                db.query("""SELECT 1 FROM collection_members m JOIN collections c ON c.id = m.collectionId
                    WHERE c.search IS NOT NULL LIMIT 1""").use {
                    validate(!it.moveToFirst(), "Smart collections cannot contain manual members")
                }
                db.query("""SELECT 1 FROM removed_originals r JOIN items i ON i.id = r.itemId
                    WHERE i.hash IS NOT NULL OR i.parentId IS NOT NULL OR i.inbox != 0
                    OR NOT EXISTS (SELECT 1 FROM items child WHERE child.parentId = i.id) LIMIT 1""").use {
                    validate(!it.moveToFirst(), "Invalid removed original")
                }
                db.query("""SELECT 1 FROM collection_rules r JOIN collections c ON c.id = r.collectionId
                    WHERE c.search IS NOT NULL LIMIT 1""").use {
                    validate(!it.moveToFirst(), "Invalid manual collection rule")
                }
                db.query("PRAGMA foreign_key_check").use { validate(!it.moveToFirst(), "Broken item reference") }
                db.query("""SELECT i.id FROM items i LEFT JOIN items parent ON parent.id = i.parentId
                    WHERE (i.hash IS NULL) != (i.mime IS NULL)
                      OR (i.parentId IS NULL) != (i.recipe IS NULL)
                      OR (i.parentId IS NOT NULL AND (i.hash IS NULL OR i.mime NOT LIKE 'image/%'
                          OR ((parent.hash IS NULL OR parent.mime NOT LIKE 'image/%')
                            AND parent.id NOT IN (SELECT itemId FROM removed_originals))
                          OR parent.parentId IS NOT NULL))
                    LIMIT 1""").use { validate(!it.moveToFirst(), "Invalid original or remix reference") }
                db.query("""SELECT hash FROM items WHERE parentId IS NULL AND hash IS NOT NULL
                    GROUP BY hash HAVING COUNT(*) > 1 LIMIT 1""").use {
                    validate(!it.moveToFirst(), "Duplicate original")
                }
                validate(referencedHashes(db) == media, "Manifest and media entries disagree")

                // Commit files first so committed rows can always open their contents. On
                // Android rename within this private directory atomically publishes each file.
                for (hash in media) {
                    val destination = File(blobs, hash)
                    val existed = destination.exists()
                    if (!File(stage, hash).renameTo(destination)) throw IOException("Cannot install restored media")
                    if (!existed) added.add(destination)
                }
                if (media.isNotEmpty()) syncDirectory(blobs)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (failure: Exception) {
            // Existing files bearing these names have identical content by definition.
            added.forEach { it.delete() }
            throw failure
        }
        // Only collect content-addressed files once the replacement rows are durable.
        blobs.listFiles()?.forEach { file ->
            if (file.isFile && sha256.matches(file.name) && file.name !in media) file.delete()
        }
    }

    private fun readManifest(db: SupportSQLiteDatabase, reader: JsonReader) {
        val fields = mutableSetOf<String>()
        var version: String? = null
        var present: Set<String>? = null
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            validate(fields.add(name), "Duplicate manifest field")
            when (name) {
                "format" -> validate(reader.peek() == JsonToken.STRING && reader.nextString() == FORMAT, "Unknown backup format")
                "version" -> if (reader.peek() == JsonToken.NUMBER) version = reader.nextString()
                    else throw IOException("Unsupported backup version")
                "tables" -> present = readTables(db, reader)
                else -> throw IOException("Unknown manifest field")
            }
        }
        reader.endObject()
        val required = when (version) {
            "1" -> versionOne
            "2" -> versionTwo
            "3" -> tables
            else -> throw IOException("Unsupported backup version")
        }
        validate(present == required.map { it.name }.toSet(), "Incomplete table set")
        validate(fields.size == 3 && reader.peek() == JsonToken.END_DOCUMENT, "Incomplete or trailing manifest data")
    }

    private fun readTables(db: SupportSQLiteDatabase, reader: JsonReader): Set<String> {
        val seen = mutableSetOf<String>()
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            val table = tables.singleOrNull { it.name == name } ?: throw IOException("Unknown table")
            validate(seen.add(name), "Duplicate table")
            val parameters = table.columns.joinToString(",") { "?" }
            val sql = "INSERT INTO ${table.name} (${table.columns.joinToString(",")}) VALUES ($parameters)"
            db.compileStatement(sql).use { statement ->
                reader.beginArray()
                while (reader.hasNext()) readRow(reader, table, statement)
                reader.endArray()
            }
        }
        reader.endObject()
        return seen
    }

    private fun readRow(reader: JsonReader, table: Table, statement: SupportSQLiteStatement) {
        statement.clearBindings()
        val seen = mutableSetOf<String>()
        reader.beginObject()
        while (reader.hasNext()) {
            val column = reader.nextName()
            val index = table.columns.indexOf(column) + 1
            validate(index > 0 && seen.add(column), "Unknown or duplicate row field")
            when {
                reader.peek() == JsonToken.NULL -> {
                    validate(column in nullableColumns, "Missing required value")
                    reader.nextNull()
                    statement.bindNull(index)
                }
                column in integerColumns -> {
                    validate(reader.peek() == JsonToken.NUMBER, "Expected an integer")
                    val value = reader.nextString().toLongOrNull() ?: throw IOException("Invalid integer")
                    when (column) {
                        "inbox" -> validate(value == 0L || value == 1L, "Invalid inbox flag")
                        "id", "itemId", "parentId", "collectionId", "firstId", "secondId" -> validate(value > 0L, "Invalid identifier")
                    }
                    statement.bindLong(index, value)
                }
                else -> {
                    validate(reader.peek() == JsonToken.STRING, "Expected a string")
                    val value = reader.nextString()
                    when (column) {
                        "hash" -> validate(sha256.matches(value), "Invalid media digest")
                        "mime" -> validate((value.startsWith("image/") || value.startsWith("video/"))
                            && value.length > 6 && value.none { it.isWhitespace() }, "Invalid media type")
                        "search" -> SavedSearch.decode(value)
                        "name" -> if (table.name == "collections") validate(value.isNotBlank() && value.length <= 100, "Invalid collection name")
                        "token" -> validate(value.isNotBlank(), "Empty share token")
                    }
                    statement.bindString(index, value)
                }
            }
        }
        reader.endObject()
        validate(seen.size == table.columns.size, "Incomplete row")
        statement.executeInsert()
    }

    private fun referencedHashes(db: SupportSQLiteDatabase): Set<String> {
        val hashes = mutableSetOf<String>()
        db.query("SELECT DISTINCT hash FROM items WHERE hash IS NOT NULL ORDER BY hash").use { cursor ->
            while (cursor.moveToNext()) {
                val hash = cursor.getString(0)
                validate(sha256.matches(hash), "Invalid media digest")
                hashes.add(hash)
            }
        }
        return hashes
    }

    private fun validate(condition: Boolean, message: String) {
        if (!condition) throw IOException(message)
    }
}
