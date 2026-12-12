package app.cs2lineups.core

data class ZipEntryInput(
    val path: String,
    val bytes: ByteArray,
)

data class ZipIndexEntry(
    val path: String,
    val compressionMethod: Int,
    val crc32: Long,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val localHeaderOffset: Long,
)

/**
 * Pure Kotlin Multiplatform PKWARE ZIP codec (STORE writer + strict Central Directory reader).
 * Keeps archive inspection and Web backup export/import free of platform ZIP dependencies.
 */
object ZipCodec {
    private const val LOCAL_HEADER_SIG = 0x04034B50
    private const val CENTRAL_HEADER_SIG = 0x02014B50
    private const val EOCD_SIG = 0x06054B50
    private const val FLAG_UTF8 = 0x0800
    private const val FLAG_ENCRYPTED = 0x0001
    private const val METHOD_STORE = 0
    const val METHOD_DEFLATE = 8

    private val CRC_TABLE = LongArray(256) { i ->
        var c = i.toLong()
        repeat(8) {
            c = if ((c and 1L) != 0L) (0xEDB88320L xor (c ushr 1)) else (c ushr 1)
        }
        c
    }

    fun crc32(bytes: ByteArray): Long {
        var c = 0xFFFFFFFFL
        for (b in bytes) {
            c = CRC_TABLE[((c xor (b.toLong() and 0xFFL)) and 0xFFL).toInt()] xor (c ushr 8)
        }
        return c xor 0xFFFFFFFFL
    }

    fun writeStore(entries: List<ZipEntryInput>): ByteArray {
        val encoded = entries.map { entry ->
            val nameBytes = entry.path.encodeToByteArray()
            Triple(nameBytes, entry.bytes, crc32(entry.bytes))
        }
        val localTotal = encoded.sumOf { (name, data, _) -> 30L + name.size + data.size }
        val centralTotal = encoded.sumOf { (name, _, _) -> 46L + name.size }
        val totalSize = localTotal + centralTotal + 22L
        require(totalSize <= Int.MAX_VALUE) { "Archive exceeds maximum in-memory size." }

        val out = ByteArray(totalSize.toInt())
        var pos = 0
        val offsets = IntArray(encoded.size)

        for ((i, item) in encoded.withIndex()) {
            val (name, data, crc) = item
            offsets[i] = pos
            pos = putU32(out, pos, LOCAL_HEADER_SIG.toLong())
            pos = putU16(out, pos, 20)
            pos = putU16(out, pos, FLAG_UTF8)
            pos = putU16(out, pos, METHOD_STORE)
            pos = putU16(out, pos, 0)
            pos = putU16(out, pos, 0)
            pos = putU32(out, pos, crc)
            pos = putU32(out, pos, data.size.toLong())
            pos = putU32(out, pos, data.size.toLong())
            pos = putU16(out, pos, name.size)
            pos = putU16(out, pos, 0)
            name.copyInto(out, pos); pos += name.size
            data.copyInto(out, pos); pos += data.size
        }

        val cdStart = pos
        for ((i, item) in encoded.withIndex()) {
            val (name, data, crc) = item
            pos = putU32(out, pos, CENTRAL_HEADER_SIG.toLong())
            pos = putU16(out, pos, 20)
            pos = putU16(out, pos, 20)
            pos = putU16(out, pos, FLAG_UTF8)
            pos = putU16(out, pos, METHOD_STORE)
            pos = putU16(out, pos, 0)
            pos = putU16(out, pos, 0)
            pos = putU32(out, pos, crc)
            pos = putU32(out, pos, data.size.toLong())
            pos = putU32(out, pos, data.size.toLong())
            pos = putU16(out, pos, name.size)
            pos = putU16(out, pos, 0)
            pos = putU16(out, pos, 0)
            pos = putU16(out, pos, 0)
            pos = putU16(out, pos, 0)
            pos = putU32(out, pos, 0L)
            pos = putU32(out, pos, offsets[i].toLong())
            name.copyInto(out, pos); pos += name.size
        }
        val cdSize = pos - cdStart

        pos = putU32(out, pos, EOCD_SIG.toLong())
        pos = putU16(out, pos, 0)
        pos = putU16(out, pos, 0)
        pos = putU16(out, pos, encoded.size)
        pos = putU16(out, pos, encoded.size)
        pos = putU32(out, pos, cdSize.toLong())
        pos = putU32(out, pos, cdStart.toLong())
        putU16(out, pos, 0)
        return out
    }

    fun readIndex(bytes: ByteArray, maxEntries: Int = PortableArchive.MAX_ENTRIES): List<ZipIndexEntry> {
        require(bytes.size >= 22) { "Archive is truncated or not a ZIP file." }
        val minOffset = maxOf(0, bytes.size - 22 - 65535)
        var eocdOffset = -1
        for (i in (bytes.size - 22) downTo minOffset) {
            if (u32(bytes, i) == EOCD_SIG.toLong() && u16(bytes, i + 20) == bytes.size - (i + 22)) {
                eocdOffset = i
                break
            }
        }
        require(eocdOffset >= 0) { "Not a valid ZIP archive (missing end-of-central-directory record)." }

        val diskNo = u16(bytes, eocdOffset + 4)
        val cdDisk = u16(bytes, eocdOffset + 6)
        val diskEntries = u16(bytes, eocdOffset + 8)
        val totalEntries = u16(bytes, eocdOffset + 10)
        val cdSize = u32(bytes, eocdOffset + 12)
        val cdOffset = u32(bytes, eocdOffset + 16)

        require(diskNo == 0 && cdDisk == 0 && diskEntries == totalEntries) { "Multi-disk or Zip64 archives are not supported." }
        require(totalEntries <= maxEntries) { "Archive contains too many entries ($totalEntries > $maxEntries)." }
        require(cdOffset >= 0 && cdSize >= 0 && cdOffset + cdSize <= eocdOffset) { "Archive central directory bounds are invalid." }

        val entries = ArrayList<ZipIndexEntry>(totalEntries)
        var p = cdOffset.toInt()
        val cdEnd = (cdOffset + cdSize).toInt()
        repeat(totalEntries) {
            require(p + 46 <= cdEnd) { "Truncated ZIP central directory entry." }
            require(u32(bytes, p) == CENTRAL_HEADER_SIG.toLong()) { "Corrupted ZIP central directory header." }
            val gpFlag = u16(bytes, p + 8)
            require((gpFlag and FLAG_ENCRYPTED) == 0) { "Encrypted ZIP archives are not supported." }
            val method = u16(bytes, p + 10)
            val crc = u32(bytes, p + 16)
            val compSize = u32(bytes, p + 20)
            val uncompSize = u32(bytes, p + 24)
            val nameLen = u16(bytes, p + 28)
            val extraLen = u16(bytes, p + 30)
            val commentLen = u16(bytes, p + 32)
            val localOffset = u32(bytes, p + 42)
            require(p + 46 + nameLen + extraLen + commentLen <= cdEnd) { "ZIP central directory entry extends past archive end." }
            val path = bytes.decodeToString(p + 46, p + 46 + nameLen)
            entries += ZipIndexEntry(
                path = path,
                compressionMethod = method,
                crc32 = crc,
                compressedSize = compSize,
                uncompressedSize = uncompSize,
                localHeaderOffset = localOffset,
            )
            p += 46 + nameLen + extraLen + commentLen
        }
        return entries
    }

    fun readStoredEntryBytes(archiveBytes: ByteArray, entry: ZipIndexEntry, maxBytes: Long): ByteArray {
        require(entry.compressionMethod == METHOD_STORE) { "Entry ${entry.path} is compressed (method ${entry.compressionMethod})." }
        require(entry.uncompressedSize in 0..maxBytes) { "Entry ${entry.path} exceeds size limit ($maxBytes bytes)." }
        require(entry.compressedSize == entry.uncompressedSize) { "Entry ${entry.path} has mismatched stored sizes." }
        val payload = readPayloadSlice(archiveBytes, entry, maxBytes)
        require(crc32(payload) == entry.crc32) { "Entry ${entry.path} failed CRC-32 integrity check." }
        return payload
    }

    fun readRawCompressedPayload(archiveBytes: ByteArray, entry: ZipIndexEntry, maxCompressedBytes: Long): ByteArray {
        require(entry.compressionMethod == METHOD_DEFLATE) { "Entry ${entry.path} is not deflate-compressed." }
        require(entry.compressedSize in 0..maxCompressedBytes) { "Entry ${entry.path} compressed payload exceeds limit." }
        return readPayloadSlice(archiveBytes, entry, maxCompressedBytes)
    }

    private fun readPayloadSlice(archiveBytes: ByteArray, entry: ZipIndexEntry, maxSliceBytes: Long): ByteArray {
        val lo = entry.localHeaderOffset
        require(lo in 0..(archiveBytes.size - 30)) { "Invalid local header offset for ${entry.path}." }
        val off = lo.toInt()
        require(u32(archiveBytes, off) == LOCAL_HEADER_SIG.toLong()) { "Corrupted local header for ${entry.path}." }
        val nameLen = u16(archiveBytes, off + 26)
        val extraLen = u16(archiveBytes, off + 28)
        val dataStart = lo + 30L + nameLen + extraLen
        val size = entry.compressedSize
        require(size in 0..maxSliceBytes && dataStart + size <= archiveBytes.size) {
            "Entry ${entry.path} payload is truncated or exceeds limit."
        }
        return archiveBytes.copyOfRange(dataStart.toInt(), (dataStart + size).toInt())
    }

    private fun u16(b: ByteArray, i: Int): Int =
        (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, i: Int): Long =
        (b[i].toLong() and 0xFFL) or
            ((b[i + 1].toLong() and 0xFFL) shl 8) or
            ((b[i + 2].toLong() and 0xFFL) shl 16) or
            ((b[i + 3].toLong() and 0xFFL) shl 24)

    private fun putU16(b: ByteArray, i: Int, v: Int): Int {
        b[i] = (v and 0xFF).toByte()
        b[i + 1] = ((v ushr 8) and 0xFF).toByte()
        return i + 2
    }

    private fun putU32(b: ByteArray, i: Int, v: Long): Int {
        b[i] = (v and 0xFFL).toByte()
        b[i + 1] = ((v ushr 8) and 0xFFL).toByte()
        b[i + 2] = ((v ushr 16) and 0xFFL).toByte()
        b[i + 3] = ((v ushr 24) and 0xFFL).toByte()
        return i + 4
    }
}
