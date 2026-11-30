package dev.edulpn.cardscanner.data.backup

import okio.BufferedSink
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.Source

/**
 * Writes a zip file whose entries are stored uncompressed. Okio reads zip files but doesn't write them, and a backup
 * needs nothing more: SQLite files are small, and a plain copy of the database inside the zip is easy to check by
 * hand. Each entry's size and CRC-32 must be known before it is written, so nothing is buffered. No zip64: entries
 * and the whole file stay under 4 GiB.
 */
internal class StoredZipWriter(private val sink: BufferedSink) {
    private class Entry(val name: ByteString, val crc: Long, val size: Long, val offset: Long)

    private val entries = mutableListOf<Entry>()
    private var offset = 0L

    /** Appends an entry of exactly [size] bytes read from [content], whose CRC-32 is [crc]. */
    fun entry(name: String, size: Long, crc: Long, content: Source) {
        val encodedName = name.encodeUtf8()
        require(size <= MAX_BYTES && offset + size <= MAX_BYTES) { "$name is too large for a backup file." }
        entries += Entry(encodedName, crc, size, offset)
        sink.writeIntLe(LOCAL_HEADER_SIGNATURE)
        writeCommonFields(encodedName, crc, size)
        sink.writeShortLe(0) // extra field length
        sink.write(encodedName)
        val written = sink.writeAll(content)
        check(written == size) { "$name changed size while it was being written." }
        offset += LOCAL_HEADER_BYTES + encodedName.size + size
    }

    /** Writes the central directory. Call once, after the last entry. */
    fun finish() {
        val directoryStart = offset
        var directoryBytes = 0L
        entries.forEach { entry ->
            sink.writeIntLe(CENTRAL_HEADER_SIGNATURE)
            sink.writeShortLe(ZIP_VERSION) // version made by
            writeCommonFields(entry.name, entry.crc, entry.size)
            sink.writeShortLe(0) // extra field length
            sink.writeShortLe(0) // comment length
            sink.writeShortLe(0) // disk number
            sink.writeShortLe(0) // internal attributes
            sink.writeIntLe(0) // external attributes
            sink.writeIntLe(entry.offset.toInt())
            sink.write(entry.name)
            directoryBytes += CENTRAL_HEADER_BYTES + entry.name.size
        }
        sink.writeIntLe(END_SIGNATURE)
        sink.writeShortLe(0) // this disk
        sink.writeShortLe(0) // disk with the directory
        sink.writeShortLe(entries.size)
        sink.writeShortLe(entries.size)
        sink.writeIntLe(directoryBytes.toInt())
        sink.writeIntLe(directoryStart.toInt())
        sink.writeShortLe(0) // comment length
        sink.flush()
    }

    /** The fields the local header and the central directory share, from "version needed" to "name length". */
    private fun writeCommonFields(name: ByteString, crc: Long, size: Long) {
        sink.writeShortLe(ZIP_VERSION) // version needed to extract
        sink.writeShortLe(UTF8_NAMES)
        sink.writeShortLe(METHOD_STORED)
        sink.writeShortLe(0) // time: midnight
        sink.writeShortLe(DOS_DATE_1980_01_01) // a fixed date, so equal contents give equal files
        sink.writeIntLe(crc.toInt())
        sink.writeIntLe(size.toInt()) // compressed size
        sink.writeIntLe(size.toInt()) // uncompressed size
        sink.writeShortLe(name.size)
    }

    private companion object {
        const val LOCAL_HEADER_SIGNATURE = 0x04034b50
        const val CENTRAL_HEADER_SIGNATURE = 0x02014b50
        const val END_SIGNATURE = 0x06054b50
        const val ZIP_VERSION = 20
        const val UTF8_NAMES = 0x0800
        const val METHOD_STORED = 0
        const val DOS_DATE_1980_01_01 = 0x21
        const val LOCAL_HEADER_BYTES = 30L
        const val CENTRAL_HEADER_BYTES = 46L
        const val MAX_BYTES = 0xFFFFFFFEL
    }
}
