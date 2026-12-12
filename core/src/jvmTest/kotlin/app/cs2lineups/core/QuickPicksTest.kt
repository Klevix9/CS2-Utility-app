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
    fun `ui mode parses with beginner default`() {
        assertEquals(UiMode.BEGINNER, UiMode.parse("beginner"))
        assertEquals(UiMode.PRO, UiMode.parse("pro"))
        assertEquals(UiMode.BEGINNER, UiMode.parse(null))
        assertEquals(UiMode.BEGINNER, UiMode.parse("junk"))
    }
}
