package app.cs2lineups.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray

/** File format for sharing lineups between players (and for adding them to the bundled data). */
@Serializable
data class LineupFile(val map: String, val lineups: List<Lineup>)

/** Result of parsing an import JSON file before map-specific validation. */
data class ParsedImportFile(
    val mapId: String?,
    val entries: List<RawImportEntry>,
) {
    val lineups: List<Lineup>
        get() = entries.filterIsInstance<RawImportEntry.Decoded>().map { it.lineup }
}

/** One raw item inside a decoded import file. */
sealed interface RawImportEntry {
    val index: Int

    data class Decoded(override val index: Int, val lineup: Lineup) : RawImportEntry

    data class Malformed(
        override val index: Int,
        val id: String?,
        val title: String?,
        val reason: String,
    ) : RawImportEntry
}

/** Whether the file's map identifier matches the destination map. */
sealed interface ImportMapStatus {
    data object Matched : ImportMapStatus

    data class WrongMap(
        val fileMapId: String,
        val fileMapName: String,
        val targetMapId: String,
        val targetMapName: String,
    ) : ImportMapStatus {
        val message: String
            get() = if (fileMapName != fileMapId) {
                "This file is for $fileMapName ($fileMapId), not $targetMapName. Switch to $fileMapName before importing."
            } else {
                "This file is for map \"$fileMapId\", not $targetMapName."
            }
    }

    data object LegacyNeedsConfirmation : ImportMapStatus

    data object LegacyConfirmed : ImportMapStatus
}

data class PlannedAddition(
    val index: Int,
    val originalId: String,
    val lineup: Lineup,
)

data class PlannedUpdate(
    val index: Int,
    val existing: Lineup,
    val updated: Lineup,
)

enum class RejectionCode {
    MALFORMED_ENTRY,
    BLANK_ID,
    INVALID_FROM_COORDINATES,
    INVALID_TARGET_COORDINATES,
    INVALID_NUMERIC_VALUE,
    DUPLICATE_ID_IN_FILE,
    INVALID_REPLACES_REFERENCE,
}

data class ImportRejection(
    val index: Int,
    val id: String?,
    val title: String?,
    val code: RejectionCode,
    val reason: String,
)

enum class ConflictCode {
    BUNDLED_ID_COLLISION,
    REPLACEMENT_ALREADY_TAKEN,
    DUPLICATE_REPLACEMENT_IN_FILE,
}

data class ImportConflict(
    val index: Int,
    val incoming: Lineup,
    val code: ConflictCode,
    val reason: String,
    val existingId: String? = null,
    val existingTitle: String? = null,
)

enum class ConflictResolution {
    /** Do not import when any conflict exists. */
    ABORT,
    /** Keep existing data and skip conflicting entries. */
    SKIP,
    /** Import conflicting entries as separate copies with fresh IDs / cleared replacement links. */
    KEEP_BOTH,
}

data class ImportOptions(
    val confirmLegacyMap: Boolean = false,
    val conflictResolution: ConflictResolution = ConflictResolution.ABORT,
    val skipRejected: Boolean = false,
)

/** Full validation and diff preview for importing [ParsedImportFile] into a target map. */
data class ImportPreview(
    val targetMapId: String,
    val targetMapName: String,
    val fileMapId: String?,
    val mapStatus: ImportMapStatus,
    val totalEntries: Int,
    val additions: List<PlannedAddition>,
    val updates: List<PlannedUpdate>,
    val unchanged: List<Lineup>,
    val conflicts: List<ImportConflict>,
    val rejected: List<ImportRejection>,
) {
    fun blockingReason(options: ImportOptions): String? = when {
        mapStatus is ImportMapStatus.WrongMap -> mapStatus.message
        mapStatus is ImportMapStatus.LegacyNeedsConfirmation && !options.confirmLegacyMap ->
            "Legacy file has no map identifier. Choose the target map and confirm before importing."
        rejected.isNotEmpty() && !options.skipRejected ->
            "${rejected.size} entr${if (rejected.size == 1) "y" else "ies"} failed validation: ${rejected.first().reason}"
        conflicts.isNotEmpty() && options.conflictResolution == ConflictResolution.ABORT ->
            "${conflicts.size} conflict${if (conflicts.size == 1) "" else "s"} found: ${conflicts.first().reason}"
        else -> null
    }

    fun canApply(options: ImportOptions): Boolean = blockingReason(options) == null

    fun willImportCount(options: ImportOptions): Int =
        additions.size + updates.size + if (options.conflictResolution == ConflictResolution.KEEP_BOTH) conflicts.size else 0
}

data class ImportApplyResult(
    val resultingLineups: List<Lineup>,
    val addedCount: Int,
    val updatedCount: Int,
    val unchangedCount: Int,
    val resolvedConflictCount: Int,
    val skippedConflictCount: Int,
    val skippedRejectedCount: Int,
) {
    val importedCount: Int
        get() = addedCount + updatedCount + resolvedConflictCount
}

object LineupExchange {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = false }

    fun encode(mapId: String, lineups: List<Lineup>): String =
        json.encodeToString(LineupFile.serializer(), LineupFile(mapId, lineups))

    /**
     * Reads lineups and optional map identifier from an exported file, a full map file, or a bare list.
     * Throws [IllegalArgumentException] when the text holds none of those.
     */
    fun decode(text: String): ParsedImportFile {
        val root = runCatching { json.parseToJsonElement(text) }
            .getOrElse { throw IllegalArgumentException("Not a lineup file") }

        val mapId: String?
        val list: JsonArray
        when (root) {
            is JsonArray -> {
                mapId = null
                list = root
            }
            is JsonObject -> {
                val explicitMap = readOptionalString(root["map"], "Invalid map identifier in file.")
                    ?.trim()?.takeIf { it.isNotEmpty() }
                val fallbackId = readOptionalString(root["id"], "Invalid map identifier in file.")
                    ?.trim()?.takeIf { it.isNotEmpty() }
                if (explicitMap != null && fallbackId != null && explicitMap != fallbackId) {
                    throw IllegalArgumentException("Conflicting map identifiers in file: $explicitMap vs $fallbackId.")
                }
                mapId = explicitMap ?: fallbackId
                list = root["lineups"]?.let { elem ->
                    runCatching { elem.jsonArray }.getOrNull()
                } ?: throw IllegalArgumentException("No lineups in file")
            }
            else -> throw IllegalArgumentException("Not a lineup file")
        }

        val entries = list.mapIndexed { index, element ->
            if (element !is JsonObject) {
                RawImportEntry.Malformed(index, null, null, "Entry #${index + 1} is not a lineup object.")
            } else {
                try {
                    RawImportEntry.Decoded(index, json.decodeFromJsonElement(Lineup.serializer(), element))
                } catch (t: Throwable) {
                    val rawId = (element["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    val rawTitle = (element["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    val detail = t.message?.substringBefore('\n')?.take(140) ?: "Malformed lineup entry."
                    RawImportEntry.Malformed(index, rawId, rawTitle, "Entry #${index + 1}: $detail")
                }
            }
        }

        if (list.isNotEmpty() && entries.all { it is RawImportEntry.Malformed } && list.none { it is JsonObject }) {
            throw IllegalArgumentException("Not a lineup file")
        }

        return ParsedImportFile(mapId = mapId, entries = entries)
    }

    /**
     * Validates decoded entries against [targetMap] and [existingUserLineups] without mutating state.
     */
    fun prepareImport(
        parsed: ParsedImportFile,
        targetMap: MapData,
        existingUserLineups: List<Lineup>,
        confirmLegacyMap: Boolean = false,
        newId: () -> String,
    ): ImportPreview {
        val targetMapName = targetMap.displayName.ifBlank { Maps.displayName(targetMap.id) }
        val fileMapId = parsed.mapId
        if (fileMapId != null && fileMapId != targetMap.id) {
            return ImportPreview(
                targetMapId = targetMap.id,
                targetMapName = targetMapName,
                fileMapId = fileMapId,
                mapStatus = ImportMapStatus.WrongMap(
                    fileMapId = fileMapId,
                    fileMapName = Maps.displayName(fileMapId),
                    targetMapId = targetMap.id,
                    targetMapName = targetMapName,
                ),
                totalEntries = parsed.entries.size,
                additions = emptyList(),
                updates = emptyList(),
                unchanged = emptyList(),
                conflicts = emptyList(),
                rejected = emptyList(),
            )
        }

        val mapStatus = when {
            fileMapId != null -> ImportMapStatus.Matched
            confirmLegacyMap -> ImportMapStatus.LegacyConfirmed
            else -> ImportMapStatus.LegacyNeedsConfirmation
        }

        val proj = RadarProjection(targetMap.radar)
        val bundledById = targetMap.lineups.associateBy { it.id }
        val existingById = existingUserLineups.associateBy { it.id }
        val existingByReplaces = existingUserLineups
            .filter { !it.replaces.isNullOrBlank() }
            .associateBy { it.replaces!! }

        val idCounts = parsed.entries
            .filterIsInstance<RawImportEntry.Decoded>()
            .map { it.lineup.id }
            .filter { it.isNotBlank() }
            .groupingBy { it }
            .eachCount()

        val rejected = mutableListOf<ImportRejection>()
        val validEntries = mutableListOf<RawImportEntry.Decoded>()

        for (entry in parsed.entries) {
            when (entry) {
                is RawImportEntry.Malformed -> {
                    rejected += ImportRejection(
                        index = entry.index,
                        id = entry.id,
                        title = entry.title,
                        code = RejectionCode.MALFORMED_ENTRY,
                        reason = entry.reason,
                    )
                }
                is RawImportEntry.Decoded -> {
                    val rejection = validateEntry(entry.index, entry.lineup, idCounts, proj, bundledById, targetMapName)
                    if (rejection != null) {
                        rejected += rejection
                    } else {
                        validEntries += entry
                    }
                }
            }
        }

        val replacementCounts = validEntries
            .mapNotNull { it.lineup.replaces }
            .groupingBy { it }
            .eachCount()

        val additions = mutableListOf<PlannedAddition>()
        val updates = mutableListOf<PlannedUpdate>()
        val unchanged = mutableListOf<Lineup>()
        val conflicts = mutableListOf<ImportConflict>()

        val usedIds = (existingById.keys + bundledById.keys).toMutableSet()

        for ((index, raw) in validEntries) {
            val bundledCollision = bundledById[raw.id]
            if (bundledCollision != null) {
                conflicts += ImportConflict(
                    index = index,
                    incoming = sanitizeForImport(raw, existing = null),
                    code = ConflictCode.BUNDLED_ID_COLLISION,
                    reason = "ID \"${raw.id}\" collides with bundled lineup \"${bundledCollision.title}\".",
                    existingId = bundledCollision.id,
                    existingTitle = bundledCollision.title,
                )
                continue
            }

            val existing = existingById[raw.id]
            val sanitized = sanitizeForImport(raw, existing = existing)
            val replacesId = sanitized.replaces

            if (replacesId != null && (replacementCounts[replacesId] ?: 0) > 1) {
                conflicts += ImportConflict(
                    index = index,
                    incoming = sanitized,
                    code = ConflictCode.DUPLICATE_REPLACEMENT_IN_FILE,
                    reason = "Multiple entries in this file claim to replace \"$replacesId\".",
                    existingId = replacesId,
                    existingTitle = bundledById[replacesId]?.title,
                )
                continue
            }

            if (replacesId != null) {
                val existingOwner = existingByReplaces[replacesId]
                if (existingOwner != null && existingOwner.id != sanitized.id) {
                    conflicts += ImportConflict(
                        index = index,
                        incoming = sanitized,
                        code = ConflictCode.REPLACEMENT_ALREADY_TAKEN,
                        reason = "Placeholder \"$replacesId\" is already replaced by your lineup \"${existingOwner.title}\".",
                        existingId = existingOwner.id,
                        existingTitle = existingOwner.title,
                    )
                    continue
                }
            }

            if (existing != null) {
                if (sanitized == existing) {
                    unchanged += existing
                } else {
                    updates += PlannedUpdate(index = index, existing = existing, updated = sanitized)
                }
            } else {
                val assignedId = if (sanitized.id.startsWith("user-") && sanitized.id !in usedIds) {
                    sanitized.id
                } else {
                    uniqueNewId(usedIds, newId)
                }
                usedIds += assignedId
                additions += PlannedAddition(
                    index = index,
                    originalId = sanitized.id,
                    lineup = sanitized.copy(id = assignedId),
                )
            }
        }

        return ImportPreview(
            targetMapId = targetMap.id,
            targetMapName = targetMapName,
            fileMapId = fileMapId,
            mapStatus = mapStatus,
            totalEntries = parsed.entries.size,
            additions = additions,
            updates = updates,
            unchanged = unchanged,
            conflicts = conflicts,
            rejected = rejected,
        )
    }

    /**
     * Produces the updated lineup list when [preview] is allowed under [options], or throws
     * [IllegalArgumentException] without returning partial results.
     */
    fun applyImport(
        preview: ImportPreview,
        existingUserLineups: List<Lineup>,
        options: ImportOptions = ImportOptions(),
        newId: () -> String,
    ): ImportApplyResult {
        preview.blockingReason(options)?.let { throw IllegalArgumentException(it) }

        val result = existingUserLineups.toMutableList()
        val usedIds = result.map { it.id }.toMutableSet()
        val claimedReplaces = result.mapNotNull { it.replaces }.toMutableSet()

        for (update in preview.updates) {
            val idx = result.indexOfFirst { it.id == update.updated.id }
            if (idx >= 0) {
                result[idx] = update.updated
                update.updated.replaces?.let { claimedReplaces += it }
            } else {
                result.add(update.updated)
                usedIds += update.updated.id
                update.updated.replaces?.let { claimedReplaces += it }
            }
        }

        for (addition in preview.additions) {
            val finalId = if (addition.lineup.id !in usedIds) addition.lineup.id else uniqueNewId(usedIds, newId)
            usedIds += finalId
            val finalLineup = addition.lineup.copy(id = finalId)
            result.add(finalLineup)
            finalLineup.replaces?.let { claimedReplaces += it }
        }

        var resolvedConflictCount = 0
        var skippedConflictCount = 0
        for (conflict in preview.conflicts) {
            when (options.conflictResolution) {
                ConflictResolution.ABORT -> throw IllegalArgumentException(conflict.reason)
                ConflictResolution.SKIP -> skippedConflictCount++
                ConflictResolution.KEEP_BOTH -> {
                    val incoming = conflict.incoming
                    val assignedId = when {
                        conflict.code == ConflictCode.BUNDLED_ID_COLLISION -> uniqueNewId(usedIds, newId)
                        incoming.id.startsWith("user-") && incoming.id !in usedIds -> incoming.id
                        else -> uniqueNewId(usedIds, newId)
                    }
                    usedIds += assignedId
                    val clearReplaces = when (conflict.code) {
                        ConflictCode.REPLACEMENT_ALREADY_TAKEN,
                        ConflictCode.DUPLICATE_REPLACEMENT_IN_FILE -> true
                        ConflictCode.BUNDLED_ID_COLLISION -> incoming.replaces != null && incoming.replaces in claimedReplaces
                    }
                    val resolved = incoming.copy(
                        id = assignedId,
                        replaces = if (clearReplaces) null else incoming.replaces,
                    )
                    result.add(resolved)
                    resolved.replaces?.let { claimedReplaces += it }
                    resolvedConflictCount++
                }
            }
        }

        return ImportApplyResult(
            resultingLineups = result.toList(),
            addedCount = preview.additions.size,
            updatedCount = preview.updates.size,
            unchangedCount = preview.unchanged.size,
            resolvedConflictCount = resolvedConflictCount,
            skippedConflictCount = skippedConflictCount,
            skippedRejectedCount = if (options.skipRejected) preview.rejected.size else 0,
        )
    }

    private fun readOptionalString(element: kotlinx.serialization.json.JsonElement?, errorMessage: String): String? {
        if (element == null || element is JsonNull) return null
        val primitive = element as? JsonPrimitive ?: throw IllegalArgumentException(errorMessage)
        if (!primitive.isString) throw IllegalArgumentException(errorMessage)
        return primitive.content
    }

    private fun validateEntry(
        index: Int,
        l: Lineup,
        idCounts: Map<String, Int>,
        proj: RadarProjection,
        bundledById: Map<String, Lineup>,
        targetMapName: String,
    ): ImportRejection? {
        val label = l.title.ifBlank { l.id.ifBlank { "#${index + 1}" } }
        if (l.id.isBlank()) {
            return ImportRejection(index, l.id, l.title, RejectionCode.BLANK_ID, "Lineup \"$label\" has a blank ID.")
        }
        if ((idCounts[l.id] ?: 0) > 1) {
            return ImportRejection(index, l.id, l.title, RejectionCode.DUPLICATE_ID_IN_FILE, "Duplicate ID \"${l.id}\" in file.")
        }

        val fromValid = isInsideRadar(l.from, proj)
        val targetValid = isInsideRadar(l.target, proj)
        if (!fromValid && !targetValid) {
            return ImportRejection(
                index, l.id, l.title, RejectionCode.INVALID_FROM_COORDINATES,
                "\"$label\": throw and target coordinates are outside the $targetMapName radar.",
            )
        }
        if (!fromValid) {
            return ImportRejection(
                index, l.id, l.title, RejectionCode.INVALID_FROM_COORDINATES,
                "\"$label\": throw coordinates (${l.from.x}, ${l.from.y}) are outside the $targetMapName radar.",
            )
        }
        if (!targetValid) {
            return ImportRejection(
                index, l.id, l.title, RejectionCode.INVALID_TARGET_COORDINATES,
                "\"$label\": target coordinates (${l.target.x}, ${l.target.y}) are outside the $targetMapName radar.",
            )
        }

        if ((l.fromZ != null && !l.fromZ.isFinite()) ||
            (l.aim.pitch != null && !l.aim.pitch.isFinite()) ||
            (l.aim.yaw != null && !l.aim.yaw.isFinite())
        ) {
            return ImportRejection(
                index, l.id, l.title, RejectionCode.INVALID_NUMERIC_VALUE,
                "\"$label\": contains non-finite height or angle values.",
            )
        }

        val rep = l.replaces
        if (rep != null) {
            if (rep.isBlank() || rep == l.id || rep !in bundledById) {
                return ImportRejection(
                    index, l.id, l.title, RejectionCode.INVALID_REPLACES_REFERENCE,
                    "\"$label\": replaces unknown $targetMapName lineup \"$rep\".",
                )
            }
        }
        return null
    }

    private fun isInsideRadar(pos: WorldPos, proj: RadarProjection): Boolean {
        if (!pos.x.isFinite() || !pos.y.isFinite()) return false
        val (u, v) = proj.toRadar(pos)
        return u.isFinite() && v.isFinite() && u in 0.0..1.0 && v in 0.0..1.0
    }

    private fun sanitizeForImport(raw: Lineup, existing: Lineup?): Lineup {
        val safeImage = if (existing != null) {
            existing.image?.takeIf { it.startsWith("user:") } ?: raw.image?.takeIf(::isSafeBundledMediaPath)
        } else {
            null
        }
        val safeVideo = if (existing != null) {
            existing.video?.takeIf { it.startsWith("user:") } ?: raw.video?.takeIf(::isSafeBundledMediaPath)
        } else {
            raw.video?.takeIf(::isSafeBundledMediaPath)
        }
        return raw.copy(
            image = safeImage,
            video = safeVideo,
            placeholder = false,
        )
    }

    private fun isSafeBundledMediaPath(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        if (path.startsWith("user:")) return false
        if (path.startsWith("/") || path.startsWith("\\")) return false
        if (":" in path || "\\" in path || ".." in path) return false
        return true
    }

    private fun uniqueNewId(usedIds: Set<String>, newId: () -> String): String {
        repeat(100) {
            val candidate = newId()
            if (candidate.isNotBlank() && candidate !in usedIds) return candidate
        }
        var fallbackIndex = 1
        while (true) {
            val candidate = "user-import-$fallbackIndex"
            if (candidate !in usedIds) return candidate
            fallbackIndex++
        }
    }
}
