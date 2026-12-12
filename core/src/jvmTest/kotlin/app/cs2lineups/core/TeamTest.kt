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

    @Test
    fun `throws without a time go with the one before`() {
        val r = Role("r", "R", throws = listOf(
            ExecThrow("d2-t-smoke-ct-cross-from-long-doors"),
            ExecThrow("d2-t-flash-a-site-from-long-a", at = 3.0),
            ExecThrow("d2-t-molotov-car-from-long-doors"),
        ))
        assertEquals(listOf(null, 3.0, 3.0), Executes.timedThrowsOf(r, dust2.lineups).map { it.at })
    }

    @Test
    fun `two roles merge by throw time`() {
        val a = aLong.roles.associate { it.id to "u1" }
        val t = TeamPlan.taskFor(TeamGroup("g", "ABC234", "u1", executeId = aLong.id, assignments = a), dust2.executes, dust2.lineups, "u1")!!
        assertEquals(t.timed.map { it.at }, t.timed.map { it.at }.sortedBy { it ?: 0.0 })
        assertEquals(6, t.timed.size)
    }

    @Test
    fun `timer counts down, says now for a moment, then past`() {
        val l = dust2.lineups.first()
        val t = TimedThrow(l, 3.0, null, aLong.roles[0])
        val go = 10_000L
        assertEquals(ThrowTiming.Untimed, TeamPlan.timing(t, null, 0))
        assertEquals(ThrowTiming.Untimed, TeamPlan.timing(t.copy(at = null), go, 0))
        assertEquals(ThrowTiming.Wait(8), TeamPlan.timing(t, go, 5_000))
        assertEquals(ThrowTiming.Wait(1), TeamPlan.timing(t, go, 12_500))
        assertEquals(ThrowTiming.Now, TeamPlan.timing(t, go, 13_000))
        assertEquals(ThrowTiming.Now, TeamPlan.timing(t, go, 14_900))
        assertEquals(ThrowTiming.Past, TeamPlan.timing(t, go, 15_000))
    }

    @Test
    fun `a playlist becomes one position per throw and the earliest throw counts down less`() {
        val ids = dust2.lineups.take(3).map { it.id }
        val p = Playlist("p1", "Set 1", ids, offsets = mapOf(ids[0] to -1.0))
        val call = TeamLayouts.fromPlaylist(p, dust2.lineups)
        assertEquals(ids, call.roles.map { it.id })
        assertEquals("playlist:p1", call.source)
        val go = 100_000L
        // Start at 90 s: player 1 sees 9, the rest 10.
        assertEquals(9, TeamLayouts.secondsLeft(TeamLayouts.dueMs(call, call.roles[0], go), 90_000))
        assertEquals(10, TeamLayouts.secondsLeft(TeamLayouts.dueMs(call, call.roles[1], go), 90_000))
        assertEquals(0, TeamLayouts.secondsLeft(TeamLayouts.dueMs(call, call.roles[1], go), 100_500))
    }

    @Test
    fun `an execute becomes one position per role and the call survives a JSON round trip`() {
        val call = TeamLayouts.fromExecute(aLong, dust2.lineups)
        assertEquals(aLong.roles.map { it.id }, call.roles.map { it.id })
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val g = TeamGroup("g", "ABC234", "u1", plan = call, phase = "claiming", assignments = mapOf(call.roles[1].id to "u2"), callSeq = 1)
        val back = json.decodeFromString(TeamGroup.serializer(), json.encodeToString(TeamGroup.serializer(), g))
        assertEquals(call, back.plan)
        assertEquals(listOf(call.roles[1]), TeamLayouts.rolesOf(back, "u2"))
        assertTrue(TeamPlan.isNewCall(back, 0))
    }

    @Test
    fun `phase follows the server clock`() {
        val call = TeamLayouts.fromExecute(aLong, dust2.lineups)
        val g = TeamGroup("g", "ABC234", "u1", plan = call, phase = "claiming", claimUntil = "5000")
        val t: (String) -> Long = { it.toLong() }
        assertEquals(LayoutPhase.Claiming(2, false), TeamLayouts.phase(g, 3500, t))
        assertEquals(LayoutPhase.Claiming(0, true), TeamLayouts.phase(g, 5000, t))
        assertEquals(LayoutPhase.Ready, TeamLayouts.phase(g.copy(phase = "ready"), 0, t))
        assertEquals(LayoutPhase.Running(9000, false), TeamLayouts.phase(g.copy(phase = "running", goAt = "9000"), 9000, t))
        assertEquals(LayoutPhase.Running(9000, true), TeamLayouts.phase(g.copy(phase = "running", goAt = "9000"), 12_000, t))
        assertEquals(LayoutPhase.None, TeamLayouts.phase(g.copy(plan = null), 0, t))
    }

    @Test
    fun `countdown leaves room for the earliest throw`() {
        val call = TeamCall("x", "x", listOf(CallRole("a", "A", emptyList(), -6.0), CallRole("b", "B", emptyList())), countdown = 5)
        assertEquals(8, TeamLayouts.safeCountdown(call))
        assertEquals(10, TeamLayouts.safeCountdown(call.copy(countdown = 10)))
    }

    private fun lineupAt(id: String, g: Grenade, x: Double, y: Double) =
        dust2.lineups[0].copy(id = id, title = id, grenade = g, from = WorldPos(x, y), fromZ = null)

    private val bSite = TeamCall("B", "x", listOf(
        CallRole("short", "Short smoke", listOf(lineupAt("short", Grenade.SMOKE, 0.0, 0.0))),
        CallRole("bench", "Bench molly", listOf(lineupAt("bench", Grenade.MOLOTOV, 150.0, 0.0))),
        CallRole("window", "Window smoke", listOf(lineupAt("window", Grenade.SMOKE, 3000.0, 0.0))),
        CallRole("apps", "Apps flash", listOf(lineupAt("apps", Grenade.FLASH, 3100.0, 100.0))),
    ))

    @Test
    fun `with more throws than players, nearby throws go to the same player`() {
        repeat(30) { seed ->
            val a = TeamLayouts.distribute(bSite, emptyMap(), listOf("u1", "u2"), kotlin.random.Random(seed))
            assertEquals(4, a.size)
            assertEquals(a["short"], a["bench"], "seed $seed")
            assertEquals(a["window"], a["apps"], "seed $seed")
            assertTrue(a["short"] != a["window"], "seed $seed")
        }
    }

    @Test
    fun `claims are kept and a claimer gets the throws next to theirs`() {
        val a = TeamLayouts.distribute(bSite, mapOf("apps" to "u2", "x" to "u1"), listOf("u1", "u2"), kotlin.random.Random(1))
        assertEquals("u2", a["apps"]); assertEquals("u2", a["window"])
        assertEquals("u1", a["short"]); assertEquals("u1", a["bench"])
    }

    @Test
    fun `enough players means one throw each even when spots are close`() {
        val a = TeamLayouts.distribute(bSite, emptyMap(), listOf("u1", "u2", "u3", "u4", "u5"), kotlin.random.Random(3))
        assertEquals(4, a.values.toSet().size)
    }

    @Test
    fun `carry limits stop one player getting two smokes from one spot`() {
        val two = bSite.copy(roles = listOf(
            CallRole("s1", "S1", listOf(lineupAt("s1", Grenade.SMOKE, 0.0, 0.0))),
            CallRole("s2", "S2", listOf(lineupAt("s2", Grenade.SMOKE, 50.0, 0.0))),
            CallRole("f1", "F1", listOf(lineupAt("f1", Grenade.FLASH, 60.0, 0.0))),
        ))
        repeat(20) { seed ->
            val a = TeamLayouts.distribute(two, emptyMap(), listOf("u1", "u2"), kotlin.random.Random(seed))
            assertTrue(a["s1"] != a["s2"], "seed $seed")
        }
    }

    @Test
    fun `one shared timer puts every position at go`() {
        val call = bSite.copy(roles = bSite.roles.mapIndexed { i, r -> r.copy(offset = -i.toDouble()) }, staggered = false)
        assertTrue(call.roles.all { TeamLayouts.dueMs(call, it, 5000) == 5000L })
    }

    @Test
    fun `clock sync trusts the quickest round trip`() {
        val s = listOf(ClockSync.Sample(0.0, 900.0, 1000.0), ClockSync.Sample(2000.0, 2550.0, 2100.0))
        assertEquals(500.0, ClockSync.offset(s))
    }
}
