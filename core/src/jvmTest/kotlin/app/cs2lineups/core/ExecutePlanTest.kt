package app.cs2lineups.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ExecutePlanTest {
    private val mirage = MapParser.parse(File(System.getProperty("dataDir"), "maps/de_mirage.json").readText())
    private fun ex(id: String) = mirage.executes.first { it.id == id }

    @Test
    fun `mirage ships the A smoke cover with all four smokes`() {
        val e = ex("mi-t-a-smoke-cover")
        val targets = e.roles.flatMap { Executes.throwsOf(it, mirage.lineups) }.map { it.targetName }
        assertEquals(setOf("Connector", "Ticket Booth", "Jungle", "Stairs"), targets.toSet())
        assertTrue(mirage.executes.size >= 5)
    }

    @Test
    fun `carry limits allow two flashes but one smoke`() {
        val smokes = mirage.lineups.filter { it.grenade == Grenade.SMOKE }.take(3)
        val flashes = mirage.lineups.filter { it.grenade == Grenade.FLASH }.take(2)
        assertEquals(mapOf(Grenade.SMOKE to 2), ExecutePlan.shortfall(smokes + flashes))
    }

    @Test
    fun `solo setup over the limit asks any teammate for the extra smokes`() {
        val e = ex("mi-t-a-ramp-triple")
        val plan = ExecutePlan.buyPlan(e, e.roles[0], mirage.lineups)
        assertEquals(mapOf(Grenade.SMOKE to 1), plan.buy)
        assertEquals(mapOf(Grenade.SMOKE to 2), plan.fromAnyTeammate)
    }

    @Test
    fun `team drops come from a role that does not throw that grenade`() {
        val base = ex("mi-t-b-window-short")
        val short = base.roles.first { it.id == "smoker-short" }
        // Short smoker also throws the Window smoke, so needs a second smoke.
        val doubled = base.copy(roles = base.roles.map {
            if (it.id == short.id) it.copy(throws = it.throws + ExecThrow("mi-t-smoke-window-from-back-alley-b")) else it
        })
        val drops = ExecutePlan.drops(doubled, mirage.lineups)
        val givers = drops.filterValues { ds -> ds.any { it.toRole == short.id && it.grenade == Grenade.SMOKE } }.keys
        assertEquals(1, givers.size)
        assertTrue(givers.single() in setOf("flasher-apts", "molly-bench"), givers.toString())
        val shortPlan = ExecutePlan.buyPlan(doubled, doubled.roles.first { it.id == short.id }, mirage.lineups)
        assertTrue(shortPlan.fromAnyTeammate.isEmpty())
        assertEquals(1, shortPlan.receive.size)
    }

    @Test
    fun `steps go position aim throw per lineup and mark same spot and pick up`() {
        val e = ex("mi-t-b-window-short-solo")
        val steps = ExecutePlan.steps(e.roles[0], mirage.lineups, mirage.radar)
        assertEquals(
            listOf(ExecStep.Kind.POSITION, ExecStep.Kind.AIM, ExecStep.Kind.THROW, ExecStep.Kind.POSITION, ExecStep.Kind.AIM, ExecStep.Kind.THROW),
            steps.map { it.kind },
        )
        assertTrue(steps[3].title.startsWith("Stay at"), steps[3].title)
        assertTrue("Pick up the smoke" in steps[3].detail.orEmpty(), steps[3].detail)
        assertTrue("B Short" in steps[2].title, steps[2].title)
    }

    @Test
    fun `throw steps carry the execute timing`() {
        val cover = ex("mi-t-a-smoke-cover")
        val ct = cover.roles.first { it.id == "smoker-ct" }
        assertEquals(2.0, ExecutePlan.steps(ct, mirage.lineups).last().at)
    }
}
