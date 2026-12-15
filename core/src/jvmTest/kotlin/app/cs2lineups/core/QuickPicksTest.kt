package app.cs2lineups.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QuickPicksTest {
    private fun l(id: String, x: Double, stance: Stance = Stance.STAND, movement: Movement = Movement.STILL, click: Click = Click.LEFT, tx: Double = 0.0) =
        Lineup(
            id = id, title = id, grenade = Grenade.SMOKE, from = WorldPos(x, 0.0), fromName = "spot $id",
            target = WorldPos(tx, 2000.0), targetName = "xbox", stance = stance, movement = movement, click = click,
            aim = Aim("antenna"),
        )

    @Test
    fun `pill shorthand`() {
        assertEquals("STL·L", QuickPicks.pill(l("a", 0.0)))
        assertEquals("JMP·L", QuickPicks.pill(l("a", 0.0, movement = Movement.JUMP)))
        assertEquals("CR·L", QuickPicks.pill(l("a", 0.0, stance = Stance.CROUCH)))
        assertEquals("CR·JMP·R", QuickPicks.pill(l("a", 0.0, stance = Stance.CROUCH, movement = Movement.JUMP, click = Click.RIGHT)))
        assertEquals("RUN·LR", QuickPicks.pill(l("a", 0.0, movement = Movement.RUN, click = Click.BOTH)))
    }

    @Test
    fun `cards near me are nearest first, numbered, within reach`() {
        val all = listOf(l("far", 5000.0), l("b", 300.0), l("a", 100.0))
        val cards = QuickPicks.cards(all, WorldPos(0.0, 0.0), null)
        assertEquals(listOf("a", "b"), cards.map { it.lineup.id })
        assertEquals(listOf(1, 2), cards.map { it.number })
        assertEquals(100.0, cards[0].distance)
    }

    @Test
    fun `falls back to nearest few when nothing is in reach, and returns starter picks without position`() {
        val all = listOf(l("x", 5000.0), l("y", 6000.0), l("z", 7000.0), l("w", 8000.0))
        assertEquals(listOf("x", "y", "z"), QuickPicks.cards(all, WorldPos(0.0, 0.0), null).map { it.lineup.id })
        val starters = QuickPicks.cards(all, null, null)
        assertEquals(1, starters.size)
        assertEquals(null, starters[0].distance)
        assertTrue(QuickPicks.cards(emptyList(), null, null).isEmpty())
    }

    @Test
    fun `starter picks prefer recorded and easier movement within a target group`() {
        val all = listOf(
            l("ph", 0.0, movement = Movement.STILL).copy(placeholder = true),
            l("jmp", 0.0, movement = Movement.JUMP),
            l("stl", 0.0, movement = Movement.STILL),
        )
        val starters = QuickPicks.cards(all, null, null)
        assertEquals(listOf("stl"), starters.map { it.lineup.id })
    }

    @Test
    fun `picked target lists its throw spots`() {
        val all = listOf(l("a", 900.0), l("b", 100.0), l("other", 0.0, tx = 9000.0))
        val target = Targets.group(all).first { it.lineups.size == 2 }
        val cards = QuickPicks.cards(all, null, target)
        assertEquals(setOf("a", "b"), cards.map { it.lineup.id }.toSet())
        assertTrue(cards.all { it.distance == null })
        assertEquals(listOf("b", "a"), QuickPicks.cards(all, WorldPos(0.0, 0.0), target).map { it.lineup.id })
    }

    @Test
    fun `simple overview stays map wide when position is chosen`() {
        val all = listOf(
            l("near", 0.0, tx = 0.0),
            l("nearby", 100.0, tx = 800.0),
            l("other", 200.0, tx = 1600.0),
            l("far", 6000.0, tx = 6000.0),
        )
        val cards = QuickPicks.simpleCards(all, WorldPos(0.0, 0.0), null, limit = 3)
        assertEquals(3, cards.size)
        assertEquals("near", cards.first().lineup.id)
        assertTrue(cards.any { it.lineup.id == "far" })
        assertEquals(listOf(1, 2, 3), cards.map { it.number })
        assertEquals(3, QuickPicks.simpleCards(all, null, null, limit = 3).map { it.lineup.target }.toSet().size)
        assertTrue(QuickPicks.simpleCards(emptyList(), WorldPos(0.0, 0.0), null).isEmpty())
    }

    @Test
    fun `simple selected target keeps every visible option beyond overview limit`() {
        val all = (1..8).map { l("option$it", it * 100.0) }
        val target = Targets.group(all).single()
        val visible = all.drop(1)
        val cards = QuickPicks.simpleCards(visible, WorldPos(0.0, 0.0), target, limit = 2)
        assertEquals(7, cards.size)
        assertEquals(visible.map { it.id }, cards.map { it.lineup.id })
    }

    @Test
    fun `cues follow the steps with a header`() {
        val cues = QuickPicks.cues(l("a", 0.0, movement = Movement.JUMP).copy(positionHint = "corner"))
        assertEquals(listOf(Cue.Kind.POSITION, Cue.Kind.AIM, Cue.Kind.THROW), cues.map { it.kind })
        assertEquals("corner", cues[0].detail)
        assertEquals("Stand and aim", cues[1].title)
        assertEquals("antenna", cues[1].detail)
        assertEquals("CUE 2 OF 3 · AIM", QuickPicks.cueHeader(1, cues))
        assertEquals("Stand · Jump", QuickPicks.tag(l("a", 0.0, movement = Movement.JUMP)))
    }

    @Test
    fun `ui mode parses new and old values with simple default`() {
        assertEquals(UiMode.SIMPLE, UiMode.parse("simple"))
        assertEquals(UiMode.SIMPLE, UiMode.parse("beginner"))
        assertEquals(UiMode.ADVANCED, UiMode.parse("advanced"))
        assertEquals(UiMode.ADVANCED, UiMode.parse("pro"))
        assertEquals(UiMode.SIMPLE, UiMode.parse(null))
        assertEquals(UiMode.SIMPLE, UiMode.parse("junk"))
        assertEquals("Simple", UiMode.SIMPLE.label)
        assertEquals("Advanced", UiMode.ADVANCED.label)
    }

    @Test
    fun `simple set keeps up to two easy throws per common landing spot`() {
        val all = listOf(
            l("stl", 0.0),
            l("jmp", 10.0, movement = Movement.JUMP),
            l("walk", 20.0, movement = Movement.WALK),
            l("run", 30.0, movement = Movement.RUN),
            l("precise", 40.0).copy(notes = "Very precise: use the exact setpos."),
            l("lonely", 50.0, tx = 9000.0),
            l("mine", 60.0, tx = 20000.0),
        )
        val set = QuickPicks.simpleSet(all) { it.id == "mine" }
        assertEquals(setOf("stl", "walk", "mine"), set)
        assertTrue(!QuickPicks.isEasy(all[3]) && !QuickPicks.isEasy(all[4]) && QuickPicks.isEasy(all[1]))
    }

    @Test
    fun `bundled maps give simple mode a spread of lineups, fewer than advanced`() {
        val dir = java.io.File(System.getProperty("dataDir"), "maps")
        for (f in dir.listFiles { x -> x.extension == "json" }!!) {
            val m = MapParser.parse(f.readText())
            val n = QuickPicks.simpleSet(m.lineups).size
            println("simple ${m.id}: $n of ${m.lineups.size}")
            assertTrue(n >= 10, "${m.id}: only $n simple lineups")
            assertTrue(n < m.lineups.size / 2, "${m.id}: $n of ${m.lineups.size} is not a curated subset")
        }
    }
}
