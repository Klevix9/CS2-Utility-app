package app.cs2lineups.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PortableArchiveTest {
    private val dataDir = File(System.getProperty("dataDir"))
    private val dust2 = MapParser.parse(File(dataDir, "maps/de_dust2.json").readText())

    private var seq = 0
    private fun nextId(): String = "user-imp-${++seq}"

    private fun sampleLineup(
        id: String = "user-1",
        title: String = "Xbox smoke",
        image: String? = null,
        video: String? = null,
    ) = Lineup(
        id = id,
        title = title,
        grenade = Grenade.SMOKE,
        side = Side.T,
        from = WorldPos(-350.0, -820.0),
        fromName = "T spawn",
        target = WorldPos(-380.0, 1350.0),
        targetName = "Xbox",
        aim = Aim("Top of box"),
        image = image,
        video = video,
    )

    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("cs2-archive-test-").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `round trips archive with screenshots videos and playlists across jvm and multiplatform zip codecs`() = withTempDir { dir ->
        val imgFile = File(dir, "shot.img").apply { writeBytes(byteArrayOf(1, 2, 3, 4, 5)) }
        val vidFile = File(dir, "clip.mp4").apply { writeBytes(byteArrayOf(9, 8, 7, 6, 5, 4)) }
        val l1 = sampleLineup(id = "user-1", image = "user:shot.img", video = "user:clip.mp4")
        val pl = Playlist(id = "pl-1", name = "Mid exec", lineupIds = listOf("user-1"), offsets = mapOf("user-1" to -1.5))

        val baos = ByteArrayOutputStream()
        val summary = JvmPortableArchive.writeArchive(
            out = baos,
            mapId = "de_dust2",
            lineups = listOf(l1),
            playlists = listOf(pl),
            resolveMediaFile = { ref -> if (ref == "user:shot.img") imgFile else if (ref == "user:clip.mp4") vidFile else null },
        )
        assertEquals(1, summary.lineupCount)
        assertEquals(1, summary.playlistCount)
        assertEquals(1, summary.imageCount)
        assertEquals(1, summary.videoCount)

        val zipBytes = baos.toByteArray()
        assertTrue(PortableArchive.isZipHeader(zipBytes))

        // Cross-check with pure-Kotlin ZipCodec (used on Web)
        val index = ZipCodec.readIndex(zipBytes)
        val entryMetas = index.map { ArchiveEntryMeta(it.path, it.uncompressedSize) }
        val validatedMap = PortableArchive.validateArchiveEntries(entryMetas)
        val manifestBytes = ZipCodec.readStoredEntryBytes(zipBytes, index.first { it.path == PortableArchive.MANIFEST_PATH }, PortableArchive.MAX_MANIFEST_BYTES)
        val manifest = PortableArchive.parseManifest(manifestBytes.decodeToString())
        assertEquals(validatedMap.keys, index.map { it.path }.toSet())
        assertEquals(1, manifest.playlists.size)

        // Inspect and import via JvmPortableArchive into a fresh device
        val parsed = JvmPortableArchive.inspectArchive({ ByteArrayInputStream(zipBytes) })
        val preview = PortableArchive.prepareArchiveImport(parsed, dust2, emptyList(), emptyList(), allowVideos = true, newId = ::nextId)
        assertTrue(preview.missingMedia.isEmpty())
        assertEquals(2, preview.mediaToImport.size)
        assertEquals(1, preview.playlistPreview.additions.size)

        val destDir = File(dir, "dest").apply { mkdirs() }
        val remap = JvmPortableArchive.extractReferencedMedia({ ByteArrayInputStream(zipBytes) }, preview.mediaToImport) { plan ->
            val ext = if (plan.kind == "image") "img" else "mp4"
            val newName = "fresh_${plan.kind}.$ext"
            "user:$newName" to File(destDir, newName)
        }
        val applied = PortableArchive.applyArchiveImport(preview, emptyList(), emptyList(), ImportOptions(), remap, ::nextId)

        val imported = applied.lineupResult.resultingLineups.single()
        assertEquals("user:fresh_image.img", imported.image)
        assertEquals("user:fresh_video.mp4", imported.video)
        assertEquals(imgFile.readBytes().toList(), File(destDir, "fresh_image.img").readBytes().toList())
        assertEquals(vidFile.readBytes().toList(), File(destDir, "fresh_video.mp4").readBytes().toList())
        assertEquals(listOf(pl), applied.resultingPlaylists)
    }

    @Test
    fun `rejects unsafe archive paths before extracting anything`() {
        val badPaths = listOf(
            "../evil.txt",
            "media/../../evil.png",
            "/etc/passwd",
            "media/nested/shot.png",
            "media\\shot.png",
            "extra.txt",
        )
        for (badPath in badPaths) {
            val zip = ZipCodec.writeStore(
                listOf(
                    ZipEntryInput(PortableArchive.MANIFEST_PATH, PortableArchive.encodeManifest(PortableArchiveManifest(map = "de_dust2")).encodeToByteArray()),
                    ZipEntryInput(badPath, byteArrayOf(1, 2, 3)),
                ),
            )
            assertFailsWith<IllegalArgumentException>("Expected rejection for $badPath") {
                JvmPortableArchive.inspectArchive({ ByteArrayInputStream(zip) })
            }
            val index = ZipCodec.readIndex(zip)
            assertFailsWith<IllegalArgumentException>("Expected ZipCodec rejection for $badPath") {
                PortableArchive.validateArchiveEntries(index.map { ArchiveEntryMeta(it.path, it.uncompressedSize) })
            }
        }
    }

    @Test
    fun `enforces size limits and rejects zip bombs and unsupported versions`() {
        // Oversized compressed stream (zip bomb check against small limit)
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            val manifestBytes = PortableArchive.encodeManifest(
                PortableArchiveManifest(
                    map = "de_dust2",
                    lineups = listOf(sampleLineup(image = "user:big.img")),
                    media = listOf(ArchiveMediaEntry("media/big.img", "image", "user:big.img", 5000)),
                ),
            ).encodeToByteArray()
            zos.putNextEntry(ZipEntry(PortableArchive.MANIFEST_PATH))
            zos.write(manifestBytes)
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("media/big.img"))
            zos.write(ByteArray(5000))
            zos.closeEntry()
        }
        assertFailsWith<IllegalArgumentException> {
            JvmPortableArchive.inspectArchive({ ByteArrayInputStream(baos.toByteArray()) }, maxImageBytes = 1024L)
        }

        // Unsupported future schemaVersion
        val futureZip = ZipCodec.writeStore(
            listOf(
                ZipEntryInput(
                    PortableArchive.MANIFEST_PATH,
                    PortableArchive.encodeManifest(PortableArchiveManifest(schemaVersion = 99, map = "de_dust2")).encodeToByteArray(),
                ),
            ),
        )
        assertFailsWith<IllegalArgumentException> {
            JvmPortableArchive.inspectArchive({ ByteArrayInputStream(futureZip) })
        }
    }

    @Test
    fun `rejects wrong map archive`() {
        val zip = ZipCodec.writeStore(
            listOf(
                ZipEntryInput(
                    PortableArchive.MANIFEST_PATH,
                    PortableArchive.encodeManifest(PortableArchiveManifest(map = "de_mirage", lineups = listOf(sampleLineup()))).encodeToByteArray(),
                ),
            ),
        )
        val parsed = JvmPortableArchive.inspectArchive({ ByteArrayInputStream(zip) })
        val preview = PortableArchive.prepareArchiveImport(parsed, dust2, emptyList(), emptyList(), newId = ::nextId)
        assertIs<ImportMapStatus.WrongMap>(preview.lineupPreview.mapStatus)
        assertFailsWith<IllegalArgumentException> {
            PortableArchive.applyArchiveImport(preview, emptyList(), emptyList(), ImportOptions(), emptyMap(), ::nextId)
        }
    }

    @Test
    fun `handles missing media gracefully while extracting available media`() = withTempDir { dir ->
        val presentImg = byteArrayOf(7, 7, 7)
        val lineupWithMissing = sampleLineup(id = "user-1", image = "user:missing.img", video = "user:present.mp4")
        val manifest = PortableArchiveManifest(
            map = "de_dust2",
            lineups = listOf(lineupWithMissing),
            media = listOf(ArchiveMediaEntry("media/present.mp4", "video", "user:present.mp4", presentImg.size.toLong())),
        )
        val zip = ZipCodec.writeStore(
            listOf(
                ZipEntryInput(PortableArchive.MANIFEST_PATH, PortableArchive.encodeManifest(manifest).encodeToByteArray()),
                ZipEntryInput("media/present.mp4", presentImg),
            ),
        )

        val parsed = JvmPortableArchive.inspectArchive({ ByteArrayInputStream(zip) })
        val preview = PortableArchive.prepareArchiveImport(parsed, dust2, emptyList(), emptyList(), allowVideos = true, newId = ::nextId)
        assertEquals(1, preview.missingMedia.size)
        assertEquals("user:missing.img", preview.missingMedia.single().ref)
        assertEquals(1, preview.mediaToImport.size)

        val remap = JvmPortableArchive.extractReferencedMedia({ ByteArrayInputStream(zip) }, preview.mediaToImport) {
            "user:new-vid.mp4" to File(dir, "new-vid.mp4")
        }
        val applied = PortableArchive.applyArchiveImport(preview, emptyList(), emptyList(), ImportOptions(), remap, ::nextId)
        val saved = applied.lineupResult.resultingLineups.single()
        assertNull(saved.image)
        assertEquals("user:new-vid.mp4", saved.video)
    }

    @Test
    fun `remaps renamed lineups inside playlists, prunes dangling refs, and handles web video skip`() {
        val customIdLineup = sampleLineup(id = "custom-id", video = "user:clip.mp4")
        val pl = Playlist(
            id = "pl-1",
            name = "A execute",
            lineupIds = listOf("custom-id", "nonexistent-id"),
            offsets = mapOf("custom-id" to -1.0, "nonexistent-id" to 2.0),
        )
        val manifest = PortableArchiveManifest(
            map = "de_dust2",
            lineups = listOf(customIdLineup),
            playlists = listOf(pl),
            media = listOf(ArchiveMediaEntry("media/clip.mp4", "video", "user:clip.mp4", 4)),
        )
        val zip = ZipCodec.writeStore(
            listOf(
                ZipEntryInput(PortableArchive.MANIFEST_PATH, PortableArchive.encodeManifest(manifest).encodeToByteArray()),
                ZipEntryInput("media/clip.mp4", byteArrayOf(1, 2, 3, 4)),
            ),
        )
        val parsed = JvmPortableArchive.inspectArchive({ ByteArrayInputStream(zip) })
        val preview = PortableArchive.prepareArchiveImport(parsed, dust2, emptyList(), emptyList(), allowVideos = false, newId = ::nextId)

        assertEquals(1, preview.skippedVideosOnPlatform)
        assertEquals(1, preview.playlistPreview.prunedLineupRefs)
        val applied = PortableArchive.applyArchiveImport(preview, emptyList(), emptyList(), ImportOptions(), emptyMap(), ::nextId)
        val newLineupId = applied.lineupResult.resultingLineups.single().id
        assertNotEquals("custom-id", newLineupId)
        assertNull(applied.lineupResult.resultingLineups.single().video)
        assertEquals(listOf(newLineupId), applied.resultingPlaylists.single().lineupIds)
        assertEquals(mapOf(newLineupId to -1.0), applied.resultingPlaylists.single().offsets)
    }

    @Test
    fun `failed media extraction cleans up partial files and leaves destination clean`() = withTempDir { dir ->
        val manifest = PortableArchiveManifest(
            map = "de_dust2",
            lineups = listOf(sampleLineup(id = "user-1", image = "user:a.img", video = "user:b.mp4")),
            media = listOf(
                ArchiveMediaEntry("media/a.img", "image", "user:a.img", 3),
                ArchiveMediaEntry("media/b.mp4", "video", "user:b.mp4", 99),
            ),
        )
        // Archive omits media/b.mp4 even though manifest claimed it (or truncated during extraction)
        val zip = ZipCodec.writeStore(
            listOf(
                ZipEntryInput(PortableArchive.MANIFEST_PATH, PortableArchive.encodeManifest(manifest).encodeToByteArray()),
                ZipEntryInput("media/a.img", byteArrayOf(1, 2, 3)),
            ),
        )
        val plans = listOf(
            PlannedMediaImport("media/a.img", "image", "user:a.img", 3),
            PlannedMediaImport("media/b.mp4", "video", "user:b.mp4", 99),
        )

        assertFailsWith<IllegalArgumentException> {
            JvmPortableArchive.extractReferencedMedia({ ByteArrayInputStream(zip) }, plans) { plan ->
                plan.sourceRef to File(dir, plan.archivePath.removePrefix("media/"))
            }
        }
        assertTrue(dir.listFiles()!!.isEmpty())
    }
}
