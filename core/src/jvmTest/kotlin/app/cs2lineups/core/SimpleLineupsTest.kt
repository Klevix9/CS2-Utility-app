package app.cs2lineups.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SimpleLineupsTest {
    private fun maps() = File(System.getProperty("dataDir"), "maps").listFiles()!!
        .filter { it.extension == "json" }.map { MapParser.parse(it.readText()) }

    private val sample = Lineup(
        id = "d2-t-smoke-xbox-from-t-spawn-corner", title = "Xbox", grenade = Grenade.SMOKE,
        from = WorldPos(0.0, 0.0), fromName = "T spawn", target = WorldPos(1000.0, 1000.0),
        targetName = "Xbox", aim = Aim("Top of the antenna"),
    )

    @Test fun `every bundled map has a smaller varied catalogue of supported simple choices`() {
        val maps = maps()
        assertEquals(maps.map { it.id }.toSet(), SimpleLineups.idsByMap.keys)
        for (map in maps) {
            val selected = SimpleLineups.select(map.lineups)
            assertEquals(SimpleLineups.idsByMap.getValue(map.id), selected.map { it.id }.toSet(), map.id)
            assertTrue(selected.size in 12..20, map.id)
            assertTrue(selected.size < map.lineups.count { !it.placeholder }, map.id)
            assertEquals(Grenade.entries.toSet(), selected.map { it.grenade }.toSet(), map.id)
            assertTrue(selected.any { it.side == Side.T || it.side == Side.BOTH }, map.id)
            assertTrue(selected.any { it.side == Side.CT || it.side == Side.BOTH }, map.id)
            assertTrue(selected.all { !it.placeholder && it.movement in setOf(Movement.STILL, Movement.JUMP) }, map.id)
            assertFalse(selected.any { "very precise" in it.notes.orEmpty().lowercase() }, map.id)
            assertTrue(Targets.group(selected.filter { it.grenade == Grenade.SMOKE }).size >= 4, map.id)
            assertTrue(selected.maxOf { a -> selected.maxOf { b -> a.from.distanceTo(b.from) } } > 1500.0, map.id)
        }
    }

    @Test fun `recordings inherit a simple place including successive replacements`() {
        val first = sample.copy(id = "my-xbox", replaces = sample.id)
        val latest = sample.copy(id = "my-new-xbox", replaces = first.id)
        assertEquals(listOf(first), SimpleLineups.select(listOf(first)))
        assertEquals(listOf(latest), SimpleLineups.select(listOf(sample, first, latest)))
        assertEquals(listOf(latest), SimpleLineups.select(listOf(first, latest)))
        assertTrue(SimpleLineups.select(listOf(sample.copy(id = "standalone"))).isEmpty())
        assertTrue(SimpleLineups.select(listOf(
            sample.copy(id = "cycle-a", replaces = "cycle-b"),
            sample.copy(id = "cycle-b", replaces = "cycle-a"),
        )).isEmpty())
    }

    @Test fun `known demanding mechanics never inherit simple visibility`() {
        val hard = listOf(
            sample.copy(placeholder = true),
            sample.copy(movement = Movement.RUN_JUMP),
            sample.copy(movement = Movement.RUN),
            sample.copy(movement = Movement.WALK),
            sample.copy(notes = "Very precise: use the exact aim."),
            sample.copy(notes = "Throw: Hold D for 0.5s, then jump."),
            sample.copy(notes = "Walk forward, then jump-throw."),
            sample.copy(notes = "Crouch-jump while throwing."),
        )
        for (l in hard) assertTrue(SimpleLineups.select(listOf(l)).isEmpty(), l.toString())
        assertTrue(SimpleLineups.select(listOf(hard.last().copy(id = "recording", replaces = sample.id))).isEmpty())
    }

    @Test fun `simple catalogue still respects ordinary grenade and side filters`() {
        for (map in maps()) {
            val simple = SimpleLineups.select(map.lineups)
            for (grenade in Grenade.entries) for (side in listOf(Side.T, Side.CT)) {
                val filtered = LineupFilter(grenades = setOf(grenade), side = side).apply(simple)
                assertTrue(filtered.all { it.grenade == grenade && it.side in setOf(side, Side.BOTH) }, map.id)
                assertTrue(filtered.all { it in simple }, map.id)
            }
        }
    }
}
