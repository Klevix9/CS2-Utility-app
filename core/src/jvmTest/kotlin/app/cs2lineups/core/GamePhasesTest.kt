package app.cs2lineups.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GamePhasesTest {
    private fun lineup(
        id: String = "l1",
        title: String = "Test lineup",
        grenade: Grenade = Grenade.SMOKE,
        side: Side = Side.T,
        fromName: String = "A Ramp",
        targetName: String = "Stairs",
        notes: String? = null,
        phases: Set<GamePhase> = emptySet(),
    ) = Lineup(
        id = id,
        title = title,
        grenade = grenade,
        side = side,
        from = WorldPos(100.0, 200.0),
        fromName = fromName,
        target = WorldPos(500.0, 600.0),
        targetName = targetName,
        aim = Aim("aim spot"),
        notes = notes,
        phases = phases,
    )

    @Test
    fun `explicit phases round trip through map parser and legacy files default to empty`() {
        val multi = lineup(
            id = "multi",
            phases = setOf(GamePhase.EARLY, GamePhase.MID, GamePhase.LATE_RETAKE),
        )
        val single = lineup(id = "single", phases = setOf(GamePhase.LATE_RETAKE))
        val encoded = LineupExchange.encode("de_mirage", listOf(multi, single))
        assertTrue("\"early\"" in encoded)
        assertTrue("\"mid\"" in encoded)
        assertTrue("\"late_retake\"" in encoded)

        val parsed = LineupExchange.decode(encoded)
        assertEquals("de_mirage", parsed.mapId)
        assertEquals(setOf(GamePhase.EARLY, GamePhase.MID, GamePhase.LATE_RETAKE), parsed.lineups[0].phases)
        assertEquals(setOf(GamePhase.LATE_RETAKE), parsed.lineups[1].phases)

        val legacyJson = """
            {
              "map": "de_dust2",
              "lineups": [
                {
                  "id": "legacy-1",
                  "title": "XBox smoke",
                  "grenade": "smoke",
                  "side": "t",
                  "from": {"x": 100, "y": 200},
                  "fromName": "T Spawn",
                  "target": {"x": 300, "y": 400},
                  "targetName": "Xbox",
                  "aim": {"description": "aim here"}
                }
              ]
            }
        """.trimIndent()
        val legacyParsed = LineupExchange.decode(legacyJson)
        assertTrue(legacyParsed.lineups.single().phases.isEmpty())
    }

    @Test
    fun `explicit phases override inference`() {
        val l = lineup(
            fromName = "T Spawn",
            targetName = "Top Mid",
            phases = setOf(GamePhase.LATE_RETAKE),
        )
        assertEquals(setOf(GamePhase.LATE_RETAKE), GamePhases.of(l))
    }

    @Test
    fun `word boundaries keep ct from matching connector while matching tactical terms`() {
        assertFalse(GamePhases.containsTerm("bottom connector", "ct"))
        assertTrue(GamePhases.containsTerm("ct spawn", "ct"))
        assertTrue(GamePhases.containsTerm("ct-side", "ct"))

        val tMidConnector = lineup(
            side = Side.T,
            grenade = Grenade.SMOKE,
            fromName = "Apts Ramp",
            targetName = "Bottom Connector",
            title = "Bottom Connector smoke",
        )
        val phases = GamePhases.infer(tMidConnector)
        assertTrue(GamePhase.MID in phases)
        assertFalse(GamePhase.LATE_RETAKE in phases)
    }

    @Test
    fun `inference assigns early, mid, retake, and multi-category throws appropriately`() {
        val tSpawnTopMid = lineup(fromName = "T Spawn", targetName = "Top Mid", side = Side.T)
        assertEquals(setOf(GamePhase.EARLY), GamePhases.infer(tSpawnTopMid))

        val ctAptsMolotov = lineup(
            grenade = Grenade.MOLOTOV,
            side = Side.CT,
            fromName = "B Short",
            targetName = "B Apts",
        )
        val ctAptsPhases = GamePhases.infer(ctAptsMolotov)
        assertTrue(GamePhase.EARLY in ctAptsPhases)
        assertTrue(GamePhase.MID in ctAptsPhases)

        val retakeSmoke = lineup(
            grenade = Grenade.SMOKE,
            side = Side.CT,
            fromName = "CT Spawn",
            targetName = "A Default",
            notes = "Fast retake default smoke",
        )
        assertTrue(GamePhase.LATE_RETAKE in GamePhases.infer(retakeSmoke))

        val postPlantMolly = lineup(
            grenade = Grenade.MOLOTOV,
            side = Side.T,
            fromName = "Banana",
            targetName = "Newbox",
        )
        val postPlantPhases = GamePhases.infer(postPlantMolly)
        assertTrue(GamePhase.MID in postPlantPhases)
        assertTrue(GamePhase.LATE_RETAKE in postPlantPhases)
    }

    @Test
    fun `every bundled map has lineups in all three phases and multi-category entries`() {
        val dir = File(System.getProperty("dataDir"), "maps")
        val files = dir.listFiles { f -> f.extension == "json" }.orEmpty()
        assertTrue(files.isNotEmpty())
        for (f in files) {
            val map = MapParser.parse(f.readText())
            val counts = GamePhase.entries.associateWith { p -> map.lineups.count { p in GamePhases.of(it) } }
            val multiCount = map.lineups.count { GamePhases.of(it).size > 1 }
            for (phase in GamePhase.entries) {
                assertTrue(counts.getValue(phase) > 0, "${map.id} missing lineups for $phase")
            }
            assertTrue(multiCount > 0, "${map.id} had no multi-category lineups")
        }
    }

    @Test
    fun `filter matches multi-category lineups across each category and combines with other filters`() {
        val multi = lineup(
            id = "multi",
            side = Side.CT,
            grenade = Grenade.SMOKE,
            phases = setOf(GamePhase.EARLY, GamePhase.LATE_RETAKE),
        )
        val midOnly = lineup(
            id = "mid",
            side = Side.T,
            grenade = Grenade.FLASH,
            phases = setOf(GamePhase.MID),
        )
        val all = listOf(multi, midOnly)

        assertEquals(listOf("multi"), LineupFilter(phase = GamePhase.EARLY).apply(all).map { it.id })
        assertEquals(listOf("multi"), LineupFilter(phase = GamePhase.LATE_RETAKE).apply(all).map { it.id })
        assertEquals(listOf("mid"), LineupFilter(phase = GamePhase.MID).apply(all).map { it.id })
        assertEquals(listOf("multi"), LineupFilter(phase = GamePhase.LATE_RETAKE, side = Side.CT, grenades = setOf(Grenade.SMOKE)).apply(all).map { it.id })
        assertTrue(LineupFilter(phase = GamePhase.LATE_RETAKE, side = Side.T).apply(all).isEmpty())
        assertEquals(listOf("multi"), LineupFilter(query = "retake").apply(all).map { it.id })
    }

    @Test
    fun `sync engine detects changes to lineup phases`() {
        val before = lineup(id = "u1", phases = setOf(GamePhase.EARLY))
        val after = before.copy(phases = setOf(GamePhase.EARLY, GamePhase.MID))
        var state = LocalMapSyncState()
        state = SyncEngine.recordLocalChanges(state, listOf(before), emptySet(), deviceId = "dev-1", nowMs = 1_000L)
        assertEquals(1L, state.local.lineups.getValue("u1").rev)
        state = SyncEngine.recordLocalChanges(state, listOf(after), emptySet(), deviceId = "dev-1", nowMs = 2_000L)
        assertEquals(2L, state.local.lineups.getValue("u1").rev)
        assertEquals(setOf(GamePhase.EARLY, GamePhase.MID), state.local.lineups.getValue("u1").lineup?.phases)
    }
}
