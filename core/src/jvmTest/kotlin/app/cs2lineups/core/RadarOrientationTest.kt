package app.cs2lineups.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RadarOrientationTest {
    @Test
    fun `rotate and unrotate round-trip for every quarter turn`() {
        val sample = 0.23 to 0.71
        for (turns in -4..7) {
            val (ru, rv) = RadarOrientation.rotate(sample.first, sample.second, turns)
            val (uu, uv) = RadarOrientation.unrotate(ru, rv, turns)
            assertEquals(sample.first, uu, 1e-9)
            assertEquals(sample.second, uv, 1e-9)
        }
    }

    @Test
    fun `toRadar and toWorld round-trip with quarter turns`() {
        val radar = Radar(image = "radars/de_mirage.png", posX = -3230.0, posY = 1713.0, scale = 5.0, sizePx = 1024)
        val proj = RadarProjection(radar)
        val pos = WorldPos(-1200.0, -450.0)
        for (turns in 0..3) {
            val (u, v) = proj.toRadar(pos, turns)
            val back = proj.toWorld(u, v, turns)
            assertEquals(pos.x, back.x, 1e-6)
            assertEquals(pos.y, back.y, 1e-6)
        }
    }

    @Test
    fun `every bundled map puts T spawn at bottom for T filter and CT spawn at bottom for CT filter`() {
        val dir = File(System.getProperty("dataDir"), "maps")
        val files = dir.listFiles { f -> f.extension == "json" }.orEmpty()
        assertTrue(files.isNotEmpty())
        for (f in files) {
            val map = MapParser.parse(f.readText())
            assertEquals(0, RadarOrientation.quarterTurns(map, null), "${map.id} null side")
            assertEquals(0, RadarOrientation.quarterTurns(map, Side.BOTH), "${map.id} BOTH side")

            val tTurns = RadarOrientation.quarterTurns(map, Side.T)
            val ctTurns = RadarOrientation.quarterTurns(map, Side.CT)
            assertEquals((tTurns + 2) % 4, ctTurns, "${map.id} T and CT must be 180 degrees apart")

            val proj = RadarProjection(map.radar)
            val ctSpawns = map.lineups.filter { "ct spawn" in it.fromName.lowercase() }
            val tSpawns = map.lineups.filter {
                val fn = it.fromName.lowercase()
                "t spawn" in fn && "ct spawn" !in fn
            }
            assertTrue(ctSpawns.isNotEmpty() && tSpawns.isNotEmpty(), "${map.id} missing spawn lineups")

            val ctAvgVUnderT = ctSpawns.map { proj.toRadar(it.from, tTurns).second }.average()
            val tAvgVUnderT = tSpawns.map { proj.toRadar(it.from, tTurns).second }.average()
            assertTrue(tAvgVUnderT > ctAvgVUnderT, "${map.id}: expected T spawn below CT spawn when Side.T is selected")

            val ctAvgVUnderCt = ctSpawns.map { proj.toRadar(it.from, ctTurns).second }.average()
            val tAvgVUnderCt = tSpawns.map { proj.toRadar(it.from, ctTurns).second }.average()
            assertTrue(ctAvgVUnderCt > tAvgVUnderCt, "${map.id}: expected CT spawn below T spawn when Side.CT is selected")
        }
    }

    @Test
    fun `dynamic fallback computes orientation for custom maps`() {
        val radar = Radar(image = "custom.png", posX = 0.0, posY = 1000.0, scale = 1.0, sizePx = 1000)
        // T spawn on left (u=0.1, v=0.5), CT spawn on right (u=0.9, v=0.5)
        val custom = MapData(
            id = "de_custom",
            displayName = "Custom",
            radar = radar,
            lineups = listOf(
                Lineup(
                    id = "t1", title = "T smoke", grenade = Grenade.SMOKE, side = Side.T,
                    from = WorldPos(100.0, 500.0), fromName = "T Spawn",
                    target = WorldPos(500.0, 500.0), targetName = "Mid",
                    aim = Aim("aim"),
                ),
                Lineup(
                    id = "ct1", title = "CT smoke", grenade = Grenade.SMOKE, side = Side.CT,
                    from = WorldPos(900.0, 500.0), fromName = "CT Spawn",
                    target = WorldPos(500.0, 500.0), targetName = "Mid",
                    aim = Aim("aim"),
                ),
            ),
        )
        val tTurns = RadarOrientation.quarterTurns(custom, Side.T)
        val ctTurns = RadarOrientation.quarterTurns(custom, Side.CT)
        val proj = RadarProjection(radar)
        assertTrue(proj.toRadar(custom.lineups[0].from, tTurns).second > proj.toRadar(custom.lineups[1].from, tTurns).second)
        assertTrue(proj.toRadar(custom.lineups[1].from, ctTurns).second > proj.toRadar(custom.lineups[0].from, ctTurns).second)
    }
}
