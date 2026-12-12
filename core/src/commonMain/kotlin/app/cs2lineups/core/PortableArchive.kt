package app.cs2lineups.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class ArchiveMediaEntry(
    val path: String,
    val kind: String,
    val ref: String,
    val sizeBytes: Long,
)

@Serializable
data class PortableArchiveManifest(
    val format: String = PortableArchive.FORMAT_ID,
    val schemaVersion: Int = PortableArchive.CURRENT_SCHEMA_VERSION,
    val map: String,
    val exportedAtMs: Long? = null,
    val lineups: List<Lineup> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val media: List<ArchiveMediaEntry> = emptyList(),
)

data class ArchiveEntryMeta(
    val path: String,
    val uncompressedSize: Long,
)

data class MissingMediaWarning(
    val lineupId: String,
    val lineupTitle: String,
    val kind: String,
    val ref: String,
    val reason: String,
)

data class PlaylistImportRejection(
    val index: Int,
    val id: String?,
    val name: String?,
    val reason: String,
)

data class PlannedPlaylistUpdate(
    val existing: Playlist,
    val updated: Playlist,
)

data class PlaylistPreview(
    val additions: List<Playlist>,
    val updates: List<PlannedPlaylistUpdate>,
    val unchanged: List<Playlist>,
    val rejected: List<PlaylistImportRejection>,
    val prunedLineupRefs: Int,
)

data class PlannedMediaImport(
    val archivePath: String,
    val kind: String,
    val sourceRef: String,
    val sizeBytes: Long,
)

data class ParsedPortableArchive(
    val manifest: PortableArchiveManifest,
    val entriesByPath: Map<String, ArchiveEntryMeta>,
)

data class ArchiveImportPreview(
    val lineupPreview: ImportPreview,
    val playlistPreview: PlaylistPreview,
    val mediaToImport: List<PlannedMediaImport>,
    val missingMedia: List<MissingMediaWarning>,
    val skippedVideosOnPlatform: Int = 0,
) {
    fun blockingReason(options: ImportOptions): String? {
        lineupPreview.blockingReason(options)?.let { return it }
        if (playlistPreview.rejected.isNotEmpty() && !options.skipRejected) {
            return "${playlistPreview.rejected.size} playlist${if (playlistPreview.rejected.size == 1) "" else "s"} failed validation: ${playlistPreview.rejected.first().reason}"
        }
        return null
    }

    fun canApply(options: ImportOptions): Boolean = blockingReason(options) == null

    fun willImportCount(options: ImportOptions): Int =
        lineupPreview.willImportCount(options) + playlistPreview.additions.size + playlistPreview.updates.size
}

data class ArchiveApplyResult(
    val lineupResult: ImportApplyResult,
    val resultingPlaylists: List<Playlist>,
    val addedPlaylists: Int,
    val updatedPlaylists: Int,
    val importedMediaCount: Int,
    val missingMediaCount: Int,
    val mediaRemap: Map<String, String>,
)

data class ArchiveExportSummary(
    val lineupCount: Int,
    val playlistCount: Int,
    val imageCount: Int,
    val videoCount: Int,
)

/**
 * Versioned portable backup format (`cs2-utility-backup` ZIP):
 * `manifest.json` (lineups, playlists, media index) + `media/<file>` screenshots/videos.
 */
object PortableArchive {
    const val FORMAT_ID = "cs2-utility-backup"
    const val CURRENT_SCHEMA_VERSION = 1
    const val MANIFEST_PATH = "manifest.json"
    const val MEDIA_DIR_PREFIX = "media/"
    const val USER_PREFIX = "user:"

    const val MAX_ENTRIES = 512
    const val MAX_MANIFEST_BYTES = 5L * 1024L * 1024L
    const val MAX_IMAGE_BYTES = 15L * 1024L * 1024L
    const val MAX_VIDEO_BYTES = 100L * 1024L * 1024L
    const val MAX_TOTAL_BYTES = 250L * 1024L * 1024L

    private val SAFE_MEDIA_FILENAME = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,119}$")
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    fun isZipHeader(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        return b0 == 0x50 && b1 == 0x4B && ((b2 == 0x03 && b3 == 0x04) || (b2 == 0x05 && b3 == 0x06))
    }

    /** Returns an actionable error string if [path] is unsafe or outside the archive spec, else null. */
    fun validateEntryPath(path: String): String? {
        if (path.isBlank()) return "Archive contains an entry with a blank path."
        if ('\u0000' in path) return "Archive path contains an illegal null character."
        if ('\\' in path || ':' in path || path.startsWith('/')) {
            return "Unsafe archive path \"$path\"."
        }
        val segments = path.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) {
            return "Unsafe archive path traversal in \"$path\"."
        }
        if (path == MANIFEST_PATH) return null
        if (segments.size == 2 && segments[0] == "media" && SAFE_MEDIA_FILENAME.matches(segments[1])) {
            return null
        }
        return "Unexpected archive entry \"$path\". Only manifest.json and media/<filename> are allowed."
    }

    fun validateArchiveEntries(
        entries: List<ArchiveEntryMeta>,
        maxManifestBytes: Long = MAX_MANIFEST_BYTES,
        maxImageBytes: Long = MAX_IMAGE_BYTES,
        maxVideoBytes: Long = MAX_VIDEO_BYTES,
        maxTotalBytes: Long = MAX_TOTAL_BYTES,
    ): Map<String, ArchiveEntryMeta> {
        require(entries.size <= MAX_ENTRIES) {
            "Backup archive has too many entries (${entries.size}; limit is $MAX_ENTRIES)."
        }
        val byPath = linkedMapOf<String, ArchiveEntryMeta>()
        var totalSize = 0L
        val maxSingleMedia = maxOf(maxImageBytes, maxVideoBytes)

        for (entry in entries) {
            validateEntryPath(entry.path)?.let { throw IllegalArgumentException(it) }
            require(entry.path !in byPath) { "Duplicate archive entry \"${entry.path}\"." }
            require(entry.uncompressedSize >= 0L) { "Negative file size for \"${entry.path}\"." }
            if (entry.path == MANIFEST_PATH) {
                require(entry.uncompressedSize <= maxManifestBytes) {
                    "Backup manifest exceeds ${maxManifestBytes / (1024 * 1024)} MB limit."
                }
            } else {
                require(entry.uncompressedSize <= maxSingleMedia) {
                    "Media entry \"${entry.path}\" exceeds ${maxSingleMedia / (1024 * 1024)} MB limit."
                }
            }
            totalSize += entry.uncompressedSize
            require(totalSize <= maxTotalBytes) {
                "Backup archive exceeds ${maxTotalBytes / (1024 * 1024)} MB uncompressed size limit."
            }
            byPath[entry.path] = entry
        }

        require(MANIFEST_PATH in byPath) { "Backup archive is missing $MANIFEST_PATH." }
        return byPath
    }

    fun encodeManifest(manifest: PortableArchiveManifest): String =
        json.encodeToString(PortableArchiveManifest.serializer(), manifest)

    fun parseManifest(text: String): PortableArchiveManifest {
        val manifest = runCatching { json.decodeFromString(PortableArchiveManifest.serializer(), text) }
            .getOrElse { throw IllegalArgumentException("Backup manifest is not valid JSON.") }
        require(manifest.format == FORMAT_ID) {
            "Unsupported backup format \"${manifest.format}\"."
        }
        require(manifest.schemaVersion in 1..CURRENT_SCHEMA_VERSION) {
            "This backup uses format version ${manifest.schemaVersion}; update the app to import it."
        }
        require(manifest.map.isNotBlank()) { "Backup manifest is missing a map identifier." }

        val seenPaths = HashSet<String>()
        val seenRefs = HashSet<String>()
        for (m in manifest.media) {
            require(m.kind == "image" || m.kind == "video") {
                "Unsupported media kind \"${m.kind}\" in backup manifest."
            }
            validateEntryPath(m.path)?.let { throw IllegalArgumentException(it) }
            require(m.path.startsWith(MEDIA_DIR_PREFIX)) { "Invalid media path \"${m.path}\" in manifest." }
            require(m.ref.startsWith(USER_PREFIX) && m.ref.length > USER_PREFIX.length) {
                "Invalid media reference \"${m.ref}\" in manifest."
            }
            require(m.sizeBytes >= 0L) { "Invalid size for media \"${m.path}\"." }
            require(seenPaths.add(m.path)) { "Duplicate media path \"${m.path}\" in manifest." }
            require(seenRefs.add(m.ref)) { "Duplicate media reference \"${m.ref}\" in manifest." }
        }
        return manifest
    }

    fun safeArchiveMediaFilename(ref: String, fallbackExt: String, usedNames: MutableSet<String>): String {
        val rawName = ref.removePrefix(USER_PREFIX)
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trimStart('.')
            .ifBlank { "media.$fallbackExt" }
        val base = rawName.take(100)
        if (SAFE_MEDIA_FILENAME.matches(base) && usedNames.add(base)) return base
        var n = 1
        while (true) {
            val candidate = "item_${n}_$base".take(120)
            if (SAFE_MEDIA_FILENAME.matches(candidate) && usedNames.add(candidate)) return candidate
            n++
        }
    }

    fun prepareArchiveImport(
        parsed: ParsedPortableArchive,
        targetMap: MapData,
        existingUserLineups: List<Lineup>,
        existingPlaylists: List<Playlist>,
        allowVideos: Boolean = true,
        maxImageBytes: Long = MAX_IMAGE_BYTES,
        maxVideoBytes: Long = MAX_VIDEO_BYTES,
        newId: () -> String,
    ): ArchiveImportPreview {
        val manifest = parsed.manifest
        val rawEntries = manifest.lineups.mapIndexed { idx, l -> RawImportEntry.Decoded(idx, l) }
        val basePreview = LineupExchange.prepareImport(
            parsed = ParsedImportFile(mapId = manifest.map, entries = rawEntries),
            targetMap = targetMap,
            existingUserLineups = existingUserLineups,
            confirmLegacyMap = false,
            newId = newId,
        )

        if (basePreview.mapStatus is ImportMapStatus.WrongMap) {
            return ArchiveImportPreview(
                lineupPreview = basePreview,
                playlistPreview = PlaylistPreview(emptyList(), emptyList(), emptyList(), emptyList(), 0),
                mediaToImport = emptyList(),
                missingMedia = emptyList(),
            )
        }

        val mediaByRef = manifest.media.associateBy { it.ref }
        val existingById = existingUserLineups.associateBy { it.id }
        val mediaPlanByPath = linkedMapOf<String, PlannedMediaImport>()
        val missingMedia = mutableListOf<MissingMediaWarning>()
        var skippedVideos = 0

        fun resolveLineupMedia(rawLineup: Lineup, candidate: Lineup, existing: Lineup?): Lineup {
            var resolvedImage = candidate.image
            val rawImage = rawLineup.image
            if (rawImage != null && rawImage.startsWith(USER_PREFIX)) {
                val planned = checkMediaRef(
                    lineup = rawLineup,
                    kind = "image",
                    ref = rawImage,
                    maxBytes = maxImageBytes,
                    mediaByRef = mediaByRef,
                    entriesByPath = parsed.entriesByPath,
                    missingOut = missingMedia,
                )
                if (planned != null) {
                    mediaPlanByPath[planned.archivePath] = planned
                    resolvedImage = rawImage
                } else {
                    resolvedImage = existing?.image?.takeIf { it.startsWith(USER_PREFIX) }
                }
            }

            var resolvedVideo = candidate.video
            val rawVideo = rawLineup.video
            if (rawVideo != null && rawVideo.startsWith(USER_PREFIX)) {
                if (!allowVideos) {
                    skippedVideos++
                    missingMedia += MissingMediaWarning(
                        lineupId = rawLineup.id,
                        lineupTitle = rawLineup.title.ifBlank { rawLineup.id },
                        kind = "video",
                        ref = rawVideo,
                        reason = "Personal video clips can't be imported on this platform; lineup imported without video.",
                    )
                    resolvedVideo = existing?.video?.takeIf { it.startsWith(USER_PREFIX) }
                } else {
                    val planned = checkMediaRef(
                        lineup = rawLineup,
                        kind = "video",
                        ref = rawVideo,
                        maxBytes = maxVideoBytes,
                        mediaByRef = mediaByRef,
                        entriesByPath = parsed.entriesByPath,
                        missingOut = missingMedia,
                    )
                    if (planned != null) {
                        mediaPlanByPath[planned.archivePath] = planned
                        resolvedVideo = rawVideo
                    } else {
                        resolvedVideo = existing?.video?.takeIf { it.startsWith(USER_PREFIX) }
                    }
                }
            }

            return candidate.copy(image = resolvedImage, video = resolvedVideo)
        }

        val updatedAdditions = basePreview.additions.map { add ->
            val raw = manifest.lineups[add.index]
            add.copy(lineup = resolveLineupMedia(raw, add.lineup, existing = null))
        }
        val updatedUpdates = mutableListOf<PlannedUpdate>()
        val updatedUnchanged = basePreview.unchanged.toMutableList()

        for (upd in basePreview.updates) {
            val raw = manifest.lineups[upd.index]
            val resolved = resolveLineupMedia(raw, upd.updated, existing = upd.existing)
            if (resolved == upd.existing) {
                updatedUnchanged += upd.existing
            } else {
                updatedUpdates += upd.copy(updated = resolved)
            }
        }
        val updatedConflicts = basePreview.conflicts.map { c ->
            val raw = manifest.lineups[c.index]
            c.copy(incoming = resolveLineupMedia(raw, c.incoming, existing = existingById[c.incoming.id]))
        }

        val lineupPreview = basePreview.copy(
            additions = updatedAdditions,
            updates = updatedUpdates,
            unchanged = updatedUnchanged,
            conflicts = updatedConflicts,
        )

        val idRemap = mutableMapOf<String, String>()
        for (a in lineupPreview.additions) idRemap[a.originalId] = a.lineup.id
        for (u in lineupPreview.updates) idRemap[u.updated.id] = u.updated.id
        for (u in lineupPreview.unchanged) idRemap[u.id] = u.id

        val knownLineupIds = buildSet {
            addAll(targetMap.lineups.map { it.id })
            addAll(existingUserLineups.map { it.id })
            addAll(lineupPreview.additions.map { it.lineup.id })
            addAll(lineupPreview.updates.map { it.updated.id })
        }

        val playlistPreview = preparePlaylistPreview(
            incomingPlaylists = manifest.playlists,
            existingPlaylists = existingPlaylists,
            knownLineupIds = knownLineupIds,
            idRemap = idRemap,
        )

        return ArchiveImportPreview(
            lineupPreview = lineupPreview,
            playlistPreview = playlistPreview,
            mediaToImport = mediaPlanByPath.values.toList(),
            missingMedia = missingMedia,
            skippedVideosOnPlatform = skippedVideos,
        )
    }

    fun applyArchiveImport(
        preview: ArchiveImportPreview,
        existingUserLineups: List<Lineup>,
        existingPlaylists: List<Playlist>,
        options: ImportOptions,
        extractedMediaMap: Map<String, String>,
        newId: () -> String,
    ): ArchiveApplyResult {
        preview.blockingReason(options)?.let { throw IllegalArgumentException(it) }

        val lineupRes = LineupExchange.applyImport(preview.lineupPreview, existingUserLineups, options, newId)
        val touchedIds = buildSet {
            addAll(preview.lineupPreview.additions.map { it.lineup.id })
            addAll(preview.lineupPreview.updates.map { it.updated.id })
            if (options.conflictResolution == ConflictResolution.KEEP_BOTH) {
                val existingIds = existingUserLineups.mapTo(HashSet()) { it.id }
                for (l in lineupRes.resultingLineups) {
                    if (l.id !in existingIds) add(l.id)
                }
            }
        }
        val existingById = existingUserLineups.associateBy { it.id }

        val remappedLineups = lineupRes.resultingLineups.map { l ->
            if (l.id !in touchedIds) {
                l
            } else {
                val prev = existingById[l.id]
                val nextImage = remapMediaRef(l.image, prev?.image, extractedMediaMap)
                val nextVideo = remapMediaRef(l.video, prev?.video, extractedMediaMap)
                l.copy(image = nextImage, video = nextVideo)
            }
        }

        val nextPlaylists = existingPlaylists.toMutableList()
        for (upd in preview.playlistPreview.updates) {
            val idx = nextPlaylists.indexOfFirst { it.id == upd.updated.id }
            if (idx >= 0) nextPlaylists[idx] = upd.updated else nextPlaylists += upd.updated
        }
        for (add in preview.playlistPreview.additions) {
            nextPlaylists += add
        }

        return ArchiveApplyResult(
            lineupResult = lineupRes.copy(resultingLineups = remappedLineups),
            resultingPlaylists = nextPlaylists.toList(),
            addedPlaylists = preview.playlistPreview.additions.size,
            updatedPlaylists = preview.playlistPreview.updates.size,
            importedMediaCount = extractedMediaMap.size,
            missingMediaCount = preview.missingMedia.size,
            mediaRemap = extractedMediaMap,
        )
    }

    private fun remapMediaRef(candidateRef: String?, previousRef: String?, extractedMediaMap: Map<String, String>): String? {
        if (candidateRef == null) return null
        if (!candidateRef.startsWith(USER_PREFIX)) return candidateRef
        extractedMediaMap[candidateRef]?.let { return it }
        if (candidateRef == previousRef) return previousRef
        return null
    }

    private fun checkMediaRef(
        lineup: Lineup,
        kind: String,
        ref: String,
        maxBytes: Long,
        mediaByRef: Map<String, ArchiveMediaEntry>,
        entriesByPath: Map<String, ArchiveEntryMeta>,
        missingOut: MutableList<MissingMediaWarning>,
    ): PlannedMediaImport? {
        val title = lineup.title.ifBlank { lineup.id }
        val desc = mediaByRef[ref]
        if (desc == null) {
            missingOut += MissingMediaWarning(lineup.id, title, kind, ref, "Not listed in backup media index.")
            return null
        }
        if (desc.kind != kind) {
            missingOut += MissingMediaWarning(lineup.id, title, kind, ref, "Mismatched media type (${desc.kind}).")
            return null
        }
        val entry = entriesByPath[desc.path]
        if (entry == null) {
            missingOut += MissingMediaWarning(lineup.id, title, kind, ref, "Media file ${desc.path} is missing from archive.")
            return null
        }
        if (entry.uncompressedSize != desc.sizeBytes) {
            missingOut += MissingMediaWarning(lineup.id, title, kind, ref, "Media file ${desc.path} size does not match manifest.")
            return null
        }
        if (entry.uncompressedSize > maxBytes) {
            missingOut += MissingMediaWarning(lineup.id, title, kind, ref, "Media file ${desc.path} exceeds size limit.")
            return null
        }
        return PlannedMediaImport(
            archivePath = desc.path,
            kind = kind,
            sourceRef = ref,
            sizeBytes = entry.uncompressedSize,
        )
    }

    private fun preparePlaylistPreview(
        incomingPlaylists: List<Playlist>,
        existingPlaylists: List<Playlist>,
        knownLineupIds: Set<String>,
        idRemap: Map<String, String>,
    ): PlaylistPreview {
        val existingById = existingPlaylists.associateBy { it.id }
        val seenIds = HashSet<String>()
        val additions = mutableListOf<Playlist>()
        val updates = mutableListOf<PlannedPlaylistUpdate>()
        val unchanged = mutableListOf<Playlist>()
        val rejected = mutableListOf<PlaylistImportRejection>()
        var prunedRefs = 0

        incomingPlaylists.forEachIndexed { index, raw ->
            when {
                raw.id.isBlank() -> rejected += PlaylistImportRejection(index, raw.id, raw.name, "Playlist has a blank ID.")
                raw.name.isBlank() -> rejected += PlaylistImportRejection(index, raw.id, raw.name, "Playlist \"${raw.id}\" has a blank name.")
                !seenIds.add(raw.id) -> rejected += PlaylistImportRejection(index, raw.id, raw.name, "Duplicate playlist ID \"${raw.id}\" in backup.")
                else -> {
                    val remappedIds = mutableListOf<String>()
                    val remappedOffsets = linkedMapOf<String, Double>()
                    for (lid in raw.lineupIds) {
                        val mappedId = idRemap[lid] ?: lid
                        if (mappedId in knownLineupIds) {
                            if (mappedId !in remappedIds) remappedIds += mappedId
                            val off = raw.offsets[lid] ?: raw.offsets[mappedId]
                            if (off != null && off.isFinite()) remappedOffsets[mappedId] = off
                        } else {
                            prunedRefs++
                        }
                    }
                    val cleaned = raw.copy(lineupIds = remappedIds, offsets = remappedOffsets)
                    val existing = existingById[cleaned.id]
                    when {
                        existing == null -> additions += cleaned
                        existing == cleaned -> unchanged += existing
                        else -> updates += PlannedPlaylistUpdate(existing = existing, updated = cleaned)
                    }
                }
            }
        }

        return PlaylistPreview(
            additions = additions,
            updates = updates,
            unchanged = unchanged,
            rejected = rejected,
            prunedLineupRefs = prunedRefs,
        )
    }
}
