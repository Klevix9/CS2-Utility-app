package app.cs2lineups.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ImportValidationTest {
    private val dataDir = File(System.getProperty("dataDir"))
    private val dust2 = MapParser.parse(File(dataDir, "maps/de_dust2.json").readText())
    private val mirage = MapParser.parse(File(dataDir, "maps/de_mirage.json").readText())

    private var seq = 0
    private fun nextId(): String = "user-new-${++seq}"

    private fun validDust2Lineup(
        id: String = "user-1",
        title: String = "Xbox smoke",
        replaces: String? = null,
        from: WorldPos = WorldPos(-350.0, -820.0),
        target: WorldPos = WorldPos(-380.0, 1350.0),
    ) = Lineup(
        id = id,
        title = title,
        grenade = Grenade.SMOKE,
        side = Side.T,
        from = from,
        fromName = "T spawn",
        target = target,
        targetName = "Xbox",
        aim = Aim("Top of box"),
        replaces = replaces,
    )

    @Test
    fun `rejects wrong map export with actionable message and leaves existing untouched`() {
        val mirageLineup = Lineup(
            id = "user-m1",
            title = "Window smoke",
            grenade = Grenade.SMOKE,
            from = WorldPos(1200.0, -100.0),
            fromName = "T spawn",
            target = WorldPos(-1000.0, -500.0),
            targetName = "Window",
            aim = Aim("Trash bin"),
        )
        val parsed = LineupExchange.decode(LineupExchange.encode("de_mirage", listOf(mirageLineup)))
        val existing = listOf(validDust2Lineup(id = "user-existing"))

        val preview = LineupExchange.prepareImport(parsed, dust2, existing, newId = ::nextId)
        val status = assertIs<ImportMapStatus.WrongMap>(preview.mapStatus)
        assertEquals("de_mirage", status.fileMapId)
        assertEquals("Mirage", status.fileMapName)
        assertEquals("de_dust2", status.targetMapId)
        assertEquals("Dust II", status.targetMapName)
        assertTrue(status.message.contains("Mirage"))
        assertTrue(status.message.contains("Dust II"))
        assertFalse(preview.canApply(ImportOptions(confirmLegacyMap = true, skipRejected = true)))

        assertFailsWith<IllegalArgumentException> {
            LineupExchange.applyImport(preview, existing, ImportOptions(confirmLegacyMap = true), ::nextId)
        }
    }

    @Test
    fun `rejects full map json for another map`() {
        val parsed = LineupExchange.decode(File(dataDir, "maps/de_mirage.json").readText())
        val preview = LineupExchange.prepareImport(parsed, dust2, emptyList(), newId = ::nextId)
        val status = assertIs<ImportMapStatus.WrongMap>(preview.mapStatus)
        assertEquals("de_mirage", status.fileMapId)
    }

    @Test
    fun `legacy file without map identifier requires explicit confirmation`() {
        val bareArrayJson = "[" + LineupExchange.encode("de_dust2", listOf(validDust2Lineup()))
            .substringAfter("[")
            .substringBeforeLast("]") + "]"
        val parsedBare = LineupExchange.decode(bareArrayJson)
        assertEquals(null, parsedBare.mapId)

        val unconfirmed = LineupExchange.prepareImport(parsedBare, dust2, emptyList(), confirmLegacyMap = false, newId = ::nextId)
        assertIs<ImportMapStatus.LegacyNeedsConfirmation>(unconfirmed.mapStatus)
        assertFalse(unconfirmed.canApply(ImportOptions(confirmLegacyMap = false)))
        assertFailsWith<IllegalArgumentException> {
            LineupExchange.applyImport(unconfirmed, emptyList(), ImportOptions(confirmLegacyMap = false), ::nextId)
        }

        val confirmed = LineupExchange.prepareImport(parsedBare, dust2, emptyList(), confirmLegacyMap = true, newId = ::nextId)
        assertIs<ImportMapStatus.LegacyConfirmed>(confirmed.mapStatus)
        assertTrue(confirmed.canApply(ImportOptions(confirmLegacyMap = true)))
        val applied = LineupExchange.applyImport(confirmed, emptyList(), ImportOptions(confirmLegacyMap = true), ::nextId)
        assertEquals(1, applied.addedCount)

        // Object wrapper omitting "map" is also treated as legacy.
        val noMapObj = """{ "lineups": ${bareArrayJson} }"""
        val parsedNoMap = LineupExchange.decode(noMapObj)
        assertEquals(null, parsedNoMap.mapId)
        assertIs<ImportMapStatus.LegacyNeedsConfirmation>(
            LineupExchange.prepareImport(parsedNoMap, dust2, emptyList(), confirmLegacyMap = false, newId = ::nextId).mapStatus,
        )
    }

    @Test
    fun `rejects invalid throw and target coordinates`() {
        val badFrom = validDust2Lineup(id = "user-bad-from", from = WorldPos(99999.0, 99999.0))
        val badTarget = validDust2Lineup(id = "user-bad-target", target = WorldPos(-99999.0, -99999.0))
        val nanCoords = """
            {
              "map": "de_dust2",
              "lineups": [
                {
                  "id": "user-nan",
                  "title": "NaN pos",
                  "grenade": "smoke",
                  "from": { "x": 0.0, "y": 0.0 },
                  "fromName": "A",
                  "target": { "x": 100.0, "y": 100.0 },
                  "targetName": "B",
                  "fromZ": "NaN",
                  "aim": { "description": "sky" }
                }
              ]
            }
        """.trimIndent()

        val parsed = LineupExchange.decode(LineupExchange.encode("de_dust2", listOf(badFrom, badTarget)))
        val preview = LineupExchange.prepareImport(parsed, dust2, emptyList(), newId = ::nextId)
        assertEquals(2, preview.rejected.size)
        assertEquals(RejectionCode.INVALID_FROM_COORDINATES, preview.rejected[0].code)
        assertEquals(RejectionCode.INVALID_TARGET_COORDINATES, preview.rejected[1].code)
        assertFalse(preview.canApply(ImportOptions()))

        // Non-finite numbers in JSON (or malformed string value) are rejected rather than imported.
        val parsedNan = LineupExchange.decode(nanCoords)
        val nanPreview = LineupExchange.prepareImport(parsedNan, dust2, emptyList(), newId = ::nextId)
        assertEquals(1, nanPreview.rejected.size)
        assertEquals(RejectionCode.MALFORMED_ENTRY, nanPreview.rejected[0].code)
    }

    @Test
    fun `rejects duplicate ids inside the same file`() {
        val a = validDust2Lineup(id = "user-dup", title = "First")
        val b = validDust2Lineup(id = "user-dup", title = "Second")
        val parsed = LineupExchange.decode(LineupExchange.encode("de_dust2", listOf(a, b)))
        val preview = LineupExchange.prepareImport(parsed, dust2, emptyList(), newId = ::nextId)

        assertEquals(2, preview.rejected.size)
        assertTrue(preview.rejected.all { it.code == RejectionCode.DUPLICATE_ID_IN_FILE })
        assertTrue(preview.additions.isEmpty())
    }

    @Test
    fun `rejects invalid replaces references`() {
        val unknownRef = validDust2Lineup(id = "user-r1", replaces = "nonexistent-id")
        val mirageId = mirage.lineups.first().id
        val wrongMapRef = validDust2Lineup(id = "user-r2", replaces = mirageId)
        val selfRef = validDust2Lineup(id = "user-r3", replaces = "user-r3")
        val blankRef = validDust2Lineup(id = "user-r4", replaces = "  ")

        val parsed = LineupExchange.decode(
            LineupExchange.encode("de_dust2", listOf(unknownRef, wrongMapRef, selfRef, blankRef)),
        )
        val preview = LineupExchange.prepareImport(parsed, dust2, emptyList(), newId = ::nextId)
        assertEquals(4, preview.rejected.size)
        assertTrue(preview.rejected.all { it.code == RejectionCode.INVALID_REPLACES_REFERENCE })
    }

    @Test
    fun `detects and resolves bundled id and replacement conflicts`() {
        val bundledTarget = dust2.lineups.first()
        val placeholder = dust2.lineups.firstOrNull { it.placeholder } ?: dust2.lineups.last()

        val bundledCollision = validDust2Lineup(id = bundledTarget.id, title = "Collides with bundled")
        val existingOwner = validDust2Lineup(id = "user-owner", title = "My existing replacement", replaces = placeholder.id)
        val replacementTaken = validDust2Lineup(id = "user-rival", title = "Rival replacement", replaces = placeholder.id)

        val secondBundled = dust2.lineups.drop(1).first()
        val dupRep1 = validDust2Lineup(id = "user-d1", title = "Dup rep 1", replaces = secondBundled.id)
        val dupRep2 = validDust2Lineup(id = "user-d2", title = "Dup rep 2", replaces = secondBundled.id)

        val parsed = LineupExchange.decode(
            LineupExchange.encode("de_dust2", listOf(bundledCollision, replacementTaken, dupRep1, dupRep2)),
        )
        val existing = listOf(existingOwner)
        val preview = LineupExchange.prepareImport(parsed, dust2, existing, newId = ::nextId)

        assertEquals(4, preview.conflicts.size)
        assertEquals(
            listOf(
                ConflictCode.BUNDLED_ID_COLLISION,
                ConflictCode.REPLACEMENT_ALREADY_TAKEN,
                ConflictCode.DUPLICATE_REPLACEMENT_IN_FILE,
                ConflictCode.DUPLICATE_REPLACEMENT_IN_FILE,
            ),
            preview.conflicts.map { it.code },
        )

        // Default ABORT blocks apply
        assertFailsWith<IllegalArgumentException> {
            LineupExchange.applyImport(preview, existing, ImportOptions(conflictResolution = ConflictResolution.ABORT), ::nextId)
        }

        // SKIP leaves existing untouched and skips all 4 conflicts
        val skipped = LineupExchange.applyImport(preview, existing, ImportOptions(conflictResolution = ConflictResolution.SKIP), ::nextId)
        assertEquals(existing, skipped.resultingLineups)
        assertEquals(4, skipped.skippedConflictCount)
        assertEquals(0, skipped.importedCount)

        // KEEP_BOTH assigns fresh IDs for bundled collisions and clears conflicting replacement links
        val kept = LineupExchange.applyImport(preview, existing, ImportOptions(conflictResolution = ConflictResolution.KEEP_BOTH), ::nextId)
        assertEquals(5, kept.resultingLineups.size)
        assertEquals(4, kept.resolvedConflictCount)
        assertTrue(kept.resultingLineups.none { it.id == bundledTarget.id })
        assertEquals(1, kept.resultingLineups.count { it.replaces == placeholder.id })
        assertEquals(0, kept.resultingLineups.count { it.replaces == secondBundled.id })
    }

    @Test
    fun `preview categorizes additions updates unchanged and preserves local media on update`() {
        val existingUnchanged = validDust2Lineup(id = "user-keep", title = "Keep")
        val existingUpdated = validDust2Lineup(id = "user-edit", title = "Old title")
            .copy(image = "user:local-shot.img", video = "user:local-clip.mp4")
        val existingList = listOf(existingUnchanged, existingUpdated)

        val incomingUnchanged = existingUnchanged.copy()
        val incomingEdited = existingUpdated.copy(title = "New title", image = null, video = null)
        val incomingAdded = validDust2Lineup(id = "custom-non-user-id", title = "Brand new")
            .copy(image = "user:untrusted.img", video = "../secret.mp4", placeholder = true)

        val parsed = LineupExchange.decode(
            LineupExchange.encode("de_dust2", listOf(incomingUnchanged, incomingEdited, incomingAdded)),
        )
        val preview = LineupExchange.prepareImport(parsed, dust2, existingList, newId = ::nextId)

        assertEquals(1, preview.unchanged.size)
        assertEquals(1, preview.updates.size)
        assertEquals(1, preview.additions.size)
        assertTrue(preview.conflicts.isEmpty())
        assertTrue(preview.rejected.isEmpty())

        val updated = preview.updates.single().updated
        assertEquals("New title", updated.title)
        assertEquals("user:local-shot.img", updated.image)
        assertEquals("user:local-clip.mp4", updated.video)

        val added = preview.additions.single().lineup
        assertTrue(added.id.startsWith("user-new-"))
        assertEquals(null, added.image)
        assertEquals(null, added.video)
        assertFalse(added.placeholder)

        val applied = LineupExchange.applyImport(preview, existingList, ImportOptions(), ::nextId)
        assertEquals(3, applied.resultingLineups.size)
        assertEquals(1, applied.addedCount)
        assertEquals(1, applied.updatedCount)
        assertEquals(1, applied.unchangedCount)
    }

    @Test
    fun `failed validation does not partially apply valid entries`() {
        val valid = validDust2Lineup(id = "user-valid", title = "Good smoke")
        val invalid = validDust2Lineup(id = "user-bad", target = WorldPos(99999.0, 99999.0))
        val existing = listOf(validDust2Lineup(id = "user-existing"))

        val parsed = LineupExchange.decode(LineupExchange.encode("de_dust2", listOf(valid, invalid)))
        val preview = LineupExchange.prepareImport(parsed, dust2, existing, newId = ::nextId)
        assertEquals(1, preview.additions.size)
        assertEquals(1, preview.rejected.size)

        // Default strict mode refuses partial import
        assertFailsWith<IllegalArgumentException> {
            LineupExchange.applyImport(preview, existing, ImportOptions(skipRejected = false), ::nextId)
        }

        // Explicit skipRejected allows importing only the valid entry
        val applied = LineupExchange.applyImport(preview, existing, ImportOptions(skipRejected = true), ::nextId)
        assertEquals(2, applied.resultingLineups.size)
        assertEquals(1, applied.addedCount)
        assertEquals(1, applied.skippedRejectedCount)
    }
}
