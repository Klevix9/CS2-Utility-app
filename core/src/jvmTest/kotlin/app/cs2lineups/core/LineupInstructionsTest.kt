package app.cs2lineups.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LineupInstructionsTest {
    private val lineup = Lineup(
        id = "example", title = "Doors smoke", grenade = Grenade.SMOKE,
        from = WorldPos(12.0, 34.0), fromZ = 56.0, fromName = "Tires",
        target = WorldPos(78.0, 90.0), targetName = "Mid doors",
        stance = Stance.CROUCH, movement = Movement.JUMP, click = Click.LEFT,
        aim = Aim("Aim at the second iron peg from the left", -12.0, 45.0),
        notes = "Position: Get on top of the tires and back into the corner.\n" +
            "Throw: Still crouched, Jump + Left click throw.\n" +
            "Very precise: use the exact setpos/setang to learn it.\n" +
            "Wait for the smoke before crossing.\nSource: example.test/doors",
    )

    @Test fun `map cues replace coordinates and practice notes stay accessible`() {
        val steps = LineupSteps.of(lineup)
        assertEquals("Get on top of the tires and back into the corner.", steps[0].detail)
        assertEquals("Aim at the second iron peg from the left", steps[1].detail)
        assertEquals("Crouch · left click · jump throw", steps[2].title)
        assertTrue("Still crouched, Jump + Left click throw." in steps[2].detail.orEmpty())
        assertEquals("Wait for the smoke before crossing.", steps[3].detail)
        val playerText = steps.joinToString { it.title + it.detail.orEmpty() }
        for (technical in listOf("setpos", "setang", "pitch", "yaw", "Source:")) {
            assertFalse(technical in playerText, technical)
        }
        assertEquals("setpos 12 34 56;setang -12 45 0", LineupSteps.setposCommand(lineup))
        assertTrue("Source: example.test/doors" in LineupSteps.practiceNotes(lineup).orEmpty())
        assertTrue("Very precise:" in LineupSteps.practiceNotes(lineup).orEmpty())
    }

    @Test fun `explicit landmark hint wins over the legacy position line`() {
        val changed = lineup.copy(positionHint = "  Press against the wall on top of the tires.  ")
        assertEquals("Press against the wall on top of the tires.", LineupSteps.positionHint(changed))
        assertEquals(LineupSteps.positionHint(lineup), LineupSteps.positionHint(lineup.copy(positionHint = " ")))
    }

    @Test fun `missing cues are honest without requiring future media`() {
        val missing = lineup.copy(positionHint = null, notes = null, aim = Aim("  ", -12.0, 45.0))
        assertNull(LineupSteps.positionHint(missing))
        assertEquals("Position reference not recorded yet.", LineupSteps.of(missing)[0].detail)
        assertEquals("No aim point recorded yet", LineupSteps.aimText(missing))
        assertEquals("No aim point recorded yet", QuickPicks.card(1, missing).aim)
        assertEquals("No aim point recorded yet", LineupSteps.aimText(missing.copy(placeholder = true, aim = Aim("Save getpos"))))
    }

    @Test fun `all readers share cues and execute does not repeat the position hint`() {
        val changed = lineup.copy(positionHint = "Back into the tires corner")
        val steps = LineupSteps.of(changed)
        val cards = LineupCards.of(changed)
        val cues = QuickPicks.cues(changed)
        val execute = ExecutePlan.steps(listOf(changed))
        assertEquals(steps.take(3).map { it.title }, cards.map { it.headline })
        assertEquals(steps.map { it.detail }, cues.map { it.detail })
        assertEquals(steps[0].detail, execute[0].detail)
        assertEquals(steps[1].title, execute[1].title)
        assertEquals(steps[1].detail, execute[1].detail)
        assertTrue(steps[2].title in execute[2].title)
        assertEquals(listOf(steps[0].detail), cards[0].lines)
    }

    @Test fun `running and walking release cues survive without invented timing`() {
        val changed = lineup.copy(
            movement = Movement.RUN_JUMP, click = Click.BOTH,
            notes = "Position: Stand by the pillar.\nThrow: Hold D (Right) for 0.5s, Jump + Left click throw.\n" +
                "Walk forward, then jump-throw.\nSource: example.test",
        )
        val step = LineupSteps.of(changed)[2]
        assertEquals("Crouch · both mouse buttons · run + jump throw", step.title)
        assertTrue("Hold D (Right) for 0.5s" in step.detail.orEmpty())
        assertTrue("Walk forward, then jump-throw." in step.detail.orEmpty())
        assertFalse("Source:" in step.detail.orEmpty())
    }

    @Test fun `bundled legacy position cues appear in every reader`() {
        val maps = File(System.getProperty("dataDir"), "maps").listFiles()!!.filter { it.extension == "json" }
        var checked = 0
        for (file in maps) for (l in MapParser.parse(file.readText()).lineups) {
            val legacy = l.notes.orEmpty().lines().firstOrNull { it.startsWith("Position:") } ?: continue
            if (!l.positionHint.isNullOrBlank()) continue
            val expected = legacy.substringAfter(':').trim()
            assertEquals(expected, LineupSteps.of(l)[0].detail, l.id)
            assertEquals(listOf(expected), LineupCards.location(l).lines, l.id)
            assertEquals(expected, QuickPicks.cues(l)[0].detail, l.id)
            checked++
        }
        assertTrue(checked > 500, "Expected the imported catalogue to exercise legacy cues")
    }
}
