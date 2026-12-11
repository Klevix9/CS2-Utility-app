package app.cs2lineups.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TeamTest {
    private val dataDir = File(System.getProperty("dataDir"))
    private val maps = File(dataDir, "maps").listFiles { f -> f.extension == "json" }!!.map { MapParser.parse(it.readText()) }
    private val dust2 = maps.first { it.id == "de_dust2" }
    private val aLong = dust2.executes.first { it.id == "d2-t-a-long-take" }

    private fun members(n: Int) = (1..n).map { TeamMember("u$it", "P$it", "2026-12-11T20:0$it:00Z") }

    @Test
    fun `bundled executes are valid and every lineup matches the execute side`() {
        assertTrue(maps.sumOf { it.executes.size } >= 3)
        for (m in maps) {
            assertEquals(emptyList(), Executes.problems(m), m.id)
            val byId = m.lineups.associateBy { it.id }
            for (e in m.executes) for (r in e.roles) for (t in r.throws) {
                val side = byId.getValue(t.lineupId).side
                assertTrue(side == e.side || side == Side.BOTH, "${e.id}/${r.id}: ${t.lineupId} is $side side")
            }
        }
    }

    @Test
    fun `problems catches unknown lineups and duplicate roles`() {
        val bad = aLong.copy(roles = aLong.roles + aLong.roles[0].copy(throws = listOf(ExecThrow("nope"))))
        val p = Executes.problems(dust2.copy(executes = listOf(bad)))
        assertTrue(p.any { "duplicate role" in it } && p.any { "unknown lineup nope" in it }, p.toString())
    }

    @Test
    fun `join codes normalise and reject ambiguous characters`() {
        assertEquals("ABC234", TeamPlan.normaliseCode(" abc-234 "))
        assertNull(TeamPlan.normaliseCode("ABC23"))
        assertNull(TeamPlan.normaliseCode("ABCO23")) // O isn't used
        assertNull(TeamPlan.normaliseCode("ABC123")) // nor 1
    }

    @Test
    fun `auto assign follows join order and wraps when the team is short`() {
        val five = TeamPlan.autoAssign(aLong, members(5).reversed())
        assertEquals(aLong.roles.map { it.id }.zip((1..5).map { "u$it" }).toMap(), five)
        val two = TeamPlan.autoAssign(aLong, members(2))
        assertEquals(listOf("u1", "u2", "u1", "u2", "u1"), aLong.roles.map { two[it.id] })
        assertEquals(emptyMap(), TeamPlan.autoAssign(aLong, emptyList()))
    }

    @Test
    fun `unassigned lists roles whose player left`() {
        val a = TeamPlan.autoAssign(aLong, members(5))
        assertEquals(listOf(aLong.roles[4].id), TeamPlan.unassigned(aLong, a, members(4)).map { it.id })
    }

    @Test
    fun `task gives a member their roles and throws in order`() {
        val a = TeamPlan.autoAssign(aLong, members(4))
        val g = TeamGroup("g", "ABC234", "u1", "de_dust2", aLong.id, a, callSeq = 3)
        val t = TeamPlan.taskFor(g, dust2.executes, dust2.lineups, "u1")!!
        assertEquals(listOf("smoker-long", "short-support"), t.roles.map { it.id })
        assertEquals(
            listOf("d2-t-smoke-ct-cross-from-long-doors", "d2-t-flash-a-site-from-short", "d2-t-molotov-a-default-from-short"),
            t.throws.map { it.id },
        )
        assertTrue(TeamPlan.taskFor(g, dust2.executes, dust2.lineups, "stranger")!!.roles.isEmpty())
        assertNull(TeamPlan.taskFor(g.copy(executeId = "gone"), dust2.executes, dust2.lineups, "u1"))
    }

    @Test
    fun `a recorded lineup replaces its placeholder in a role`() {
        val placeholder = dust2.lineups.first { it.id == "d2-t-smoke-ct-cross-from-long-doors" }
        val recorded = placeholder.copy(id = "user-1", replaces = placeholder.id, placeholder = false)
        val role = aLong.roles.first { it.id == "smoker-long" }
        assertEquals(listOf("user-1"), Executes.throwsOf(role, dust2.lineups + recorded).map { it.id })
    }

    @Test
    fun `a call prompts once per sequence number`() {
        val g = TeamGroup("g", "ABC234", "u1", executeId = aLong.id, callSeq = 2)
        assertTrue(TeamPlan.isNewCall(g, 1))
        assertFalse(TeamPlan.isNewCall(g, 2))
        assertFalse(TeamPlan.isNewCall(g.copy(executeId = null, callSeq = 5), 2))
        assertFalse(TeamPlan.isNewCall(null, 0))
    }

    @Test
    fun `group rows decode from the server's JSON`() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val g = json.decodeFromString(
            TeamGroup.serializer(),
            """{"id":"g","code":"ABC234","leader_id":"u1","map_id":"de_dust2","execute_id":null,"assignments":{},"call_seq":0,"go_at":null,"created_at":"x","updated_at":"y"}""",
        )
        assertEquals("u1", g.leaderId)
        assertNull(g.executeId)
    }
}
