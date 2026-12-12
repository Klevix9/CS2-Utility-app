package app.cs2lineups.web

import app.cs2lineups.core.ClockSync
import app.cs2lineups.core.LayoutPhase
import app.cs2lineups.core.TeamCall
import app.cs2lineups.core.TeamGroup
import app.cs2lineups.core.TeamLayouts
import app.cs2lineups.core.TeamMember
import app.cs2lineups.core.TeamPlan
import kotlinx.browser.document
import kotlinx.browser.localStorage
import kotlinx.browser.window
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.js.Date
import kotlin.js.console

/**
 * The player's team group on the web: same server and rules as the Android app (supabase/groups.sql).
 * While the page is visible it re-reads the group every few seconds (twice a second during a layout),
 * which is how calls, claims and phase changes arrive.
 */
object WebTeam {
    val enabled get() = Supa.enabled
    private val scope = MainScope()
    private val json = Json { ignoreUnknownKeys = true }

    var group: TeamGroup? = null; private set
    var members: List<TeamMember> = emptyList(); private set
    val myId get() = demoId ?: Supa.userId
    private var demoId: String? = null
    var busy = false; private set
    private var clockOffsetMs = 0.0

    var nickname: String
        get() = localStorage.getItem("team_nickname") ?: ""
        set(v) = localStorage.setItem("team_nickname", v)
    private var groupId: String?
        get() = localStorage.getItem("team_group")
        set(v) = if (v == null) localStorage.removeItem("team_group") else localStorage.setItem("team_group", v)
    var seenSeq: Int
        get() = group?.let { localStorage.getItem("team_seen_${it.id}")?.toIntOrNull() } ?: -1
        private set(v) { group?.let { localStorage.setItem("team_seen_${it.id}", v.toString()) } }

    val isLeader get() = group != null && group?.leaderId == myId
    val hasNewCall get() = TeamPlan.isNewCall(group, seenSeq)
    fun serverNowMs() = Date.now() + clockOffsetMs
    /** Where the called layout stands right now, on the server's clock. */
    fun phase(): LayoutPhase = TeamLayouts.phase(group, serverNowMs().toLong()) { Supa.parseTime(it).toLong() }

    /** Called after every refresh that changed something. */
    var onChange: () -> Unit = {}
    /** Called once per new call. */
    var onNewCall: () -> Unit = {}

    private var timer: Int? = null
    private var timerMs = 0
    private var refreshing = false
    private var lastSyncMs = 0.0
    private var syncedSeq = -1

    fun start() {
        if (!enabled || groupId == null) return
        scope.launch { runCatching { syncClock(); refresh() } }
        poll()
        document.addEventListener("visibilitychange", { poll() })
    }

    /** Debug only: shows [g] as my group without a server (no polling, no clock sync). */
    internal fun demo(g: TeamGroup, m: List<TeamMember>, me: String) {
        demoId = me; group = g; members = m
        onChange()
    }

    private fun poll() {
        timer?.let { window.clearInterval(it) }; timer = null; timerMs = 0
        if (groupId == null || document.asDynamic().visibilityState != "visible") return
        timerMs = pollMs()
        timer = window.setInterval({
            if (!refreshing) scope.launch {
                refreshing = true
                try { runCatching { refresh() } } finally { refreshing = false }
            }
        }, timerMs)
    }

    /** Faster while a layout is claiming, ready or running, so claims and the Start show up promptly. */
    private fun pollMs() = if (group?.phase != null) FAST_POLL_MS else POLL_MS

    fun create(onError: (String) -> Unit) = act(onError) {
        Supa.ensureSignedIn()
        follow(Supa.rpc("create_group", buildJsonObject { put("p_name", TeamPlan.cleanName(nickname)) }).trim('"'))
    }

    fun join(code: String, onError: (String) -> Unit) = act(onError) {
        Supa.ensureSignedIn()
        follow(Supa.rpc("join_group", buildJsonObject { put("p_code", code); put("p_name", TeamPlan.cleanName(nickname)) }).trim('"'))
    }

    fun leave(onError: (String) -> Unit) = act(onError) {
        group?.let { Supa.rpc("leave_group", buildJsonObject { put("p_group", it.id) }) }
        clear()
    }

    /** Leaves without the busy flag; used before the player's session changes. */
    suspend fun leaveNow() {
        group?.let { Supa.rpc("leave_group", buildJsonObject { put("p_group", it.id) }) }
        clear()
    }

    fun kick(userId: String, onError: (String) -> Unit) = act(onError) {
        group?.let { Supa.rpc("kick_member", buildJsonObject { put("p_group", it.id); put("p_user", userId) }); refresh() }
    }

    fun call(mapId: String, executeId: String?, assignments: Map<String, String>, onError: (String) -> Unit, done: () -> Unit = {}) = act(onError) {
        group?.let { g ->
            Supa.rpc("call_execute", buildJsonObject {
                put("p_group", g.id)
                put("p_map", JsonPrimitive(mapId))
                put("p_execute", executeId?.let(::JsonPrimitive) ?: JsonNull)
                put("p_assignments", JsonObject(assignments.mapValues { JsonPrimitive(it.value) }))
            })
            refresh()
            done()
        }
    }

    /** Leader: sends [plan] to everyone; claiming starts on the server. */
    fun callLayout(mapId: String, plan: TeamCall, onError: (String) -> Unit, done: () -> Unit = {}) = act(onError) {
        group?.let { g ->
            Supa.rpc("call_layout", buildJsonObject {
                put("p_group", g.id)
                put("p_map", mapId)
                put("p_plan", json.encodeToJsonElement(TeamCall.serializer(), plan))
            })
            refresh()
            done()
        }
    }

    /** Claims [roleId] for me, or gives up my claim when null. */
    fun claim(roleId: String?, onError: (String) -> Unit) = act(onError) {
        group?.let { g ->
            Supa.rpc("claim_role", buildJsonObject { put("p_group", g.id); put("p_role", roleId?.let(::JsonPrimitive) ?: JsonNull) })
            refresh()
        }
    }

    /** Leader: starts the countdown once everyone has a position; [staggered] false = one shared timer. */
    fun startLayout(staggered: Boolean, onError: (String) -> Unit) = act(onError) {
        group?.let { Supa.rpc("start_layout", buildJsonObject { put("p_group", it.id); put("p_staggered", staggered) }); refresh() }
    }

    /**
     * Any member, once the claim window is over: shares out free positions. Safe to repeat.
     * Sends our proximity-aware handout (built from the freshest claims); the server checks it.
     */
    fun finishClaims() {
        if (group == null) return
        scope.launch {
            try {
                runCatching { refresh() }
                val g = group ?: return@launch
                val plan = g.plan ?: return@launch
                if (g.phase != "claiming") return@launch
                val handout = TeamLayouts.distribute(plan, g.assignments, members.map { it.userId })
                Supa.rpc("finish_claims", buildJsonObject {
                    put("p_group", g.id)
                    put("p_assignments", JsonObject(handout.mapValues { JsonPrimitive(it.value) }))
                })
                refresh()
            } catch (e: Throwable) { console.warn("Team finish_claims:", e.toString()) }
        }
    }

    /** Any member, after the last util: clears the layout for everyone. */
    fun endLayout() = quiet("end_layout")

    private fun quiet(fn: String) {
        val g = group ?: return
        scope.launch {
            try { Supa.rpc(fn, buildJsonObject { put("p_group", g.id) }); refresh() } catch (e: Throwable) { console.warn("Team $fn:", e.toString()) }
        }
    }

    fun markSeen() { group?.let { seenSeq = it.callSeq } }

    private suspend fun follow(id: String) {
        val switching = groupId != id
        groupId = id
        syncClock()
        refresh(quiet = switching)
        // A call already running when you join still shows once.
        if (switching) group?.let { g -> seenSeq = if (g.executeId != null || g.plan != null) g.callSeq - 1 else g.callSeq }
        poll()
        onChange()
        if (hasNewCall) onNewCall()
    }

    /**
     * Lines our clock up with the server's: 5 round trips, the first dropped (it pays for the
     * connection setup), offset from the quickest of the rest.
     */
    private suspend fun syncClock() {
        lastSyncMs = Date.now()
        val samples = (0 until CLOCK_SAMPLES).map {
            val before = Date.now()
            val server = Supa.parseTime(Supa.decode(Supa.rpc("server_time")).jsonPrimitive.content)
            ClockSync.Sample(before, server, Date.now())
        }.drop(1)
        ClockSync.offset(samples)?.let { clockOffsetMs = it }
        lastSyncMs = Date.now()
    }

    /** Resyncs on each new call and every minute while in a group with the page visible. */
    private fun resyncIfDue(g: TeamGroup) {
        val newCall = g.phase == "claiming" && g.callSeq != syncedSeq
        if (!newCall && Date.now() - lastSyncMs < RESYNC_MS) return
        syncedSeq = g.callSeq
        lastSyncMs = Date.now()
        scope.launch { runCatching { syncClock() }.onFailure { console.warn("Team clock:", it.toString()) } }
    }

    private suspend fun refresh(quiet: Boolean = false) {
        val id = groupId ?: return
        val me = Supa.userId ?: run { clear(); return }
        val g = json.decodeFromString(ListSerializer(TeamGroup.serializer()), Supa.select("groups?id=eq.$id&select=*")).firstOrNull()
        val m = if (g == null) emptyList() else json.decodeFromString(
            ListSerializer(TeamMember.serializer()),
            Supa.select("group_members?group_id=eq.$id&select=user_id,name,joined_at&order=joined_at.asc"),
        )
        if (g == null || m.none { it.userId == me }) { clear(); return }
        val wasNew = hasNewCall
        val changed = g != group || m != members
        group = g; members = m
        resyncIfDue(g)
        if (timer != null && timerMs != pollMs()) poll()
        if (changed) onChange()
        if (!quiet && !wasNew && hasNewCall) {
            buzz(arrayOf(250, 120, 250))
            onNewCall()
        }
    }

    private fun clear() {
        val had = group != null || groupId != null
        groupId = null; group = null; members = emptyList()
        poll()
        if (had) onChange()
    }

    private fun act(onError: (String) -> Unit, block: suspend () -> Unit) {
        if (busy) return
        busy = true; onChange()
        scope.launch {
            try { block() } catch (e: Throwable) { console.warn("Team:", e.toString()); onError(friendly(e)) } finally { busy = false; onChange() }
        }
    }

    /** Vibrates where the browser can (Android; iPhone Safari can't). */
    fun buzz(pattern: Any) = Sound.vibrate(pattern)

    fun friendly(e: Throwable): String {
        val m = e.message.orEmpty()
        return when {
            "No group with that code" in m -> "No group with that code. Check it with your leader."
            "full" in m -> "That group is full (5 players)."
            "Only the leader" in m -> "Only the leader can do that."
            "Enter a name" in m -> "Enter a name first."
            "Someone took that one" in m -> "Someone took that one."
            "Picking is over" in m -> "Picking is over."
            "nonymous" in m -> "Team sign-in is switched off on the server (anonymous sign-ins)."
            e is ServerError -> "Server error: $m"
            else -> "Couldn't reach the server. Check your connection and try again."
        }
    }

    private const val POLL_MS = 3000
    private const val FAST_POLL_MS = 500
    private const val CLOCK_SAMPLES = 5
    private const val RESYNC_MS = 60_000.0
}
