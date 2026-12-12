package app.cs2lineups.core

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Streaming JVM ZIP reader/writer for [PortableArchive] backups.
 * Validates paths, sizes, and entry counts before extracting any media files.
 */
object JvmPortableArchive {
    private const val BUFFER_SIZE = 32 * 1024

    private data class PreparedMediaExport(
        val entry: ArchiveMediaEntry,
        val file: File,
        val crc32: Long,
    )

    fun writeArchive(
        out: OutputStream,
        mapId: String,
        lineups: List<Lineup>,
        playlists: List<Playlist>,
        resolveMediaFile: (String) -> File?,
        exportedAtMs: Long = System.currentTimeMillis(),
    ): ArchiveExportSummary {
        val usedNames = HashSet<String>()
        val seenRefs = HashSet<String>()
        val prepared = mutableListOf<PreparedMediaExport>()
        var imageCount = 0
        var videoCount = 0

        fun maybeAddMedia(ref: String?, kind: String, fallbackExt: String) {
            if (ref == null || !ref.startsWith(PortableArchive.USER_PREFIX)) return
            if (!seenRefs.add(ref)) return
            val file = resolveMediaFile(ref)?.takeIf { it.exists() && it.isFile } ?: return
            val safeName = PortableArchive.safeArchiveMediaFilename(ref, fallbackExt, usedNames)
            val path = PortableArchive.MEDIA_DIR_PREFIX + safeName
            val (size, crc) = computeSizeAndCrc(file)
            prepared += PreparedMediaExport(
                entry = ArchiveMediaEntry(path = path, kind = kind, ref = ref, sizeBytes = size),
                file = file,
                crc32 = crc,
            )
            if (kind == "image") imageCount++ else videoCount++
        }

        for (l in lineups) {
            maybeAddMedia(l.image, "image", "img")
            maybeAddMedia(l.video, "video", "mp4")
        }

        val manifest = PortableArchiveManifest(
            format = PortableArchive.FORMAT_ID,
            schemaVersion = PortableArchive.CURRENT_SCHEMA_VERSION,
            map = mapId,
            exportedAtMs = exportedAtMs,
            lineups = lineups,
            playlists = playlists,
            media = prepared.map { it.entry },
        )
        val manifestBytes = PortableArchive.encodeManifest(manifest).toByteArray(Charsets.UTF_8)

        ZipOutputStream(out.buffered()).use { zos ->
            writeStoredBytes(zos, PortableArchive.MANIFEST_PATH, manifestBytes)
            for (item in prepared) {
                writeStoredFile(zos, item.entry.path, item.file, item.entry.sizeBytes, item.crc32)
            }
        }

        return ArchiveExportSummary(
            lineupCount = lineups.size,
            playlistCount = playlists.size,
            imageCount = imageCount,
            videoCount = videoCount,
        )
    }

    fun inspectArchive(
        openStream: () -> InputStream,
        maxManifestBytes: Long = PortableArchive.MAX_MANIFEST_BYTES,
        maxImageBytes: Long = PortableArchive.MAX_IMAGE_BYTES,
        maxVideoBytes: Long = PortableArchive.MAX_VIDEO_BYTES,
        maxTotalBytes: Long = PortableArchive.MAX_TOTAL_BYTES,
    ): ParsedPortableArchive {
        val entries = mutableListOf<ArchiveEntryMeta>()
        var manifestText: String? = null
        val maxSingleMedia = maxOf(maxImageBytes, maxVideoBytes)
        var totalBytes = 0L
        val scratch = ByteArray(BUFFER_SIZE)

        openStream().use { raw ->
            ZipInputStream(BufferedInputStream(raw)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    require(!entry.isDirectory) {
                        "Unexpected directory \"${entry.name}\" in backup archive."
                    }
                    PortableArchive.validateEntryPath(entry.name)?.let { throw IllegalArgumentException(it) }
                    require(entries.size < PortableArchive.MAX_ENTRIES) {
                        "Backup archive exceeds ${PortableArchive.MAX_ENTRIES} entries."
                    }

                    if (entry.name == PortableArchive.MANIFEST_PATH) {
                        val bytes = readBounded(zis, maxManifestBytes, "Backup manifest exceeds size limit.")
                        totalBytes += bytes.size
                        require(totalBytes <= maxTotalBytes) {
                            "Backup archive exceeds ${maxTotalBytes / (1024 * 1024)} MB limit."
                        }
                        entries += ArchiveEntryMeta(entry.name, bytes.size.toLong())
                        manifestText = bytes.toString(Charsets.UTF_8)
                    } else {
                        val actualSize = countBounded(zis, maxSingleMedia, totalBytes, maxTotalBytes, scratch, entry.name)
                        totalBytes += actualSize
                        entries += ArchiveEntryMeta(entry.name, actualSize)
                    }
                    zis.closeEntry()
                }
            }
        }

        val byPath = PortableArchive.validateArchiveEntries(
            entries = entries,
            maxManifestBytes = maxManifestBytes,
            maxImageBytes = maxImageBytes,
            maxVideoBytes = maxVideoBytes,
            maxTotalBytes = maxTotalBytes,
        )
        val manifest = PortableArchive.parseManifest(
            manifestText ?: throw IllegalArgumentException("Backup archive is missing ${PortableArchive.MANIFEST_PATH}."),
        )
        for (m in manifest.media) {
            val actual = byPath[m.path]?.uncompressedSize ?: m.sizeBytes
            val limit = if (m.kind == "image") maxImageBytes else maxVideoBytes
            require(m.sizeBytes <= limit && actual <= limit) {
                "Media entry \"${m.path}\" exceeds ${m.kind} size limit."
            }
        }
        return ParsedPortableArchive(manifest = manifest, entriesByPath = byPath)
    }

    /**
     * Extracts only the validated [mediaToImport] entries atomically to allocated destinations.
     * Deletes all newly written files if any entry fails partway through.
     */
    fun extractReferencedMedia(
        openStream: () -> InputStream,
        mediaToImport: List<PlannedMediaImport>,
        allocateDestination: (PlannedMediaImport) -> Pair<String, File>,
    ): Map<String, String> {
        if (mediaToImport.isEmpty()) return emptyMap()
        val wantedByPath = mediaToImport.associateBy { it.archivePath }
        val createdFiles = mutableListOf<File>()
        val remap = linkedMapOf<String, String>()
        val buf = ByteArray(BUFFER_SIZE)

        try {
            openStream().use { raw ->
                ZipInputStream(BufferedInputStream(raw)).use { zis ->
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        val plan = wantedByPath[entry.name]
                        if (plan != null && plan.sourceRef !in remap) {
                            val (newRef, dest) = allocateDestination(plan)
                            writeBoundedAtomically(zis, dest, plan.sizeBytes, buf)
                            createdFiles += dest
                            remap[plan.sourceRef] = newRef
                        }
                        zis.closeEntry()
                    }
                }
            }
            for (plan in mediaToImport) {
                require(plan.sourceRef in remap) {
                    "Expected media ${plan.archivePath} was missing during extraction."
                }
            }
            return remap
        } catch (t: Throwable) {
            for (f in createdFiles) runCatching { f.delete() }
            throw t
        }
    }

    private fun writeStoredBytes(zos: ZipOutputStream, path: String, bytes: ByteArray) {
        val crc = CRC32().apply { update(bytes) }.value
        val entry = ZipEntry(path).apply {
            method = ZipEntry.STORED
            size = bytes.size.toLong()
            compressedSize = bytes.size.toLong()
            this.crc = crc
        }
        zos.putNextEntry(entry)
        zos.write(bytes)
        zos.closeEntry()
    }

    private fun writeStoredFile(zos: ZipOutputStream, path: String, file: File, size: Long, crc: Long) {
        val entry = ZipEntry(path).apply {
            method = ZipEntry.STORED
            this.size = size
            compressedSize = size
            this.crc = crc
        }
        zos.putNextEntry(entry)
        val buf = ByteArray(BUFFER_SIZE)
        FileInputStream(file).use { fis ->
            while (true) {
                val n = fis.read(buf)
                if (n < 0) break
                zos.write(buf, 0, n)
            }
        }
        zos.closeEntry()
    }

    private fun computeSizeAndCrc(file: File): Pair<Long, Long> {
        val crc = CRC32()
        val buf = ByteArray(BUFFER_SIZE)
        var total = 0L
        FileInputStream(file).use { fis ->
            while (true) {
                val n = fis.read(buf)
                if (n < 0) break
                crc.update(buf, 0, n)
                total += n
            }
        }
        return total to crc.value
    }

    private fun readBounded(input: InputStream, maxBytes: Long, errorMsg: String): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(BUFFER_SIZE)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            require(total <= maxBytes) { errorMsg }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun countBounded(
        input: InputStream,
        maxSingleBytes: Long,
        totalSoFar: Long,
        maxTotalBytes: Long,
        buf: ByteArray,
        name: String,
    ): Long {
        var entryTotal = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            entryTotal += n
            require(entryTotal <= maxSingleBytes) { "Media entry \"$name\" exceeds size limit." }
            require(totalSoFar + entryTotal <= maxTotalBytes) { "Backup archive exceeds total size limit." }
        }
        return entryTotal
    }

    private fun writeBoundedAtomically(input: InputStream, dest: File, expectedSize: Long, buf: ByteArray) {
        val parent = dest.absoluteFile.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(parent, ".${dest.name}.${UUID.randomUUID()}.tmp")
        var written = 0L
        try {
            FileOutputStream(tmp).use { out ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    written += n
                    require(written <= expectedSize) { "Media entry ${dest.name} exceeded declared size." }
                    out.write(buf, 0, n)
                }
                require(written == expectedSize) { "Media entry ${dest.name} was truncated." }
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (t: Throwable) {
            runCatching { if (tmp.exists()) tmp.delete() }
            throw t
        } finally {
            if (tmp.exists()) runCatching { tmp.delete() }
        }
    }
}
