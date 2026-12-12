package app.cs2lineups

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.cs2lineups.core.LayoutPhase
import app.cs2lineups.core.TeamCall
import app.cs2lineups.core.TeamGroup
import app.cs2lineups.core.TeamLayouts
import app.cs2lineups.core.TeamMember
import app.cs2lineups.core.TeamPlan
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The player's team group, kept live while the app is open: Realtime pushes changes,
 * and a slow poll covers a dropped connection. One per process, like [Account].
 */
class Team private constructor(private val context: Context, account: Account) {
    private val sync = account.client?.let(::TeamSync)
    val enabled get() = sync != null

    private val scope = MainScope()
    private val lock = Mutex()
    private val prefs = context.getSharedPreferences("team", Context.MODE_PRIVATE)

    var group by mutableStateOf<TeamGroup?>(null)
        private set
    var members by mutableStateOf<List<TeamMember>>(emptyList())
        private set
    var myId by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    /** Last call this device has shown, per group, so each call prompts once. */
    var seenSeq by mutableIntStateOf(0)
        private set

    /** Name shown to teammates; remembered between groups. */
    var nickname by mutableStateOf(prefs.getString("nickname", "") ?: "")
        private set

    /** Server clock minus phone clock. */
    private var clockOffsetMs = 0L

    private var clockJob: Job? = null
    /** When the clock was last lined up (elapsedRealtime), and for which call. */
    private var clockSyncedAt = Long.MIN_VALUE / 2
    private var clockSyncedSeq = -1

    /** Current time on the server's clock. */
    fun serverNowMs() = System.currentTimeMillis() + clockOffsetMs

    /** When the team timer says GO, on the server's clock; null when it isn't running. */
    val goAtMs: Long? get() = group?.goAt?.let { runCatching { TeamSync.parseTime(it) }.getOrNull() }

    /** Where the called layout stands at [nowMs] (server clock). */
    fun layoutPhase(nowMs: Long = serverNowMs()): LayoutPhase =
        TeamLayouts.phase(group, nowMs) { runCatching { TeamSync.parseTime(it) }.getOrDefault(nowMs) }

    val isLeader get() = group != null && group?.leaderId == myId
    val hasNewCall get() = TeamPlan.isNewCall(group, seenSeq)

    private var liveJob: Job? = null
    private var foreground = false

    init {
        // Pick up last time's group, only if a session already exists (never sign in on launch).
        sync?.let { s ->
            scope.launch {
                runCatching {
                    val gid = prefs.getString("groupId", null) ?: return@runCatching
                    if (s.awaitUser() != null) follow(gid)
                }
            }
        }
    }

    fun changeNickname(name: String) {
        nickname = name
        prefs.edit().putString("nickname", name).apply()
    }

    suspend fun create(): Unit = action {
        val s = sync!!
        s.ensureSignedIn()
        follow(s.create(TeamPlan.cleanName(nickname)))
    }

    suspend fun join(code: String): Unit = action {
        val s = sync!!
        s.ensureSignedIn()
        follow(s.join(code, TeamPlan.cleanName(nickname)))
    }

    suspend fun leave(): Unit = action {
        group?.let { sync!!.leave(it.id) }
        clear()
    }

    suspend fun kick(userId: String): Unit = action { group?.let { sync!!.kick(it.id, userId); refresh() } }

    /** Leader: send an execute (or null to clear) with role assignments to everyone. */
    suspend fun call(mapId: String, executeId: String?, assignments: Map<String, String>): Unit = action {
        group?.let { sync!!.call(it.id, mapId, executeId, assignments); refresh() }
    }

    /** Leader: start the team timer for the current call. */
    suspend fun startTimer(): Unit = action { group?.let { sync!!.startTimer(it.id); refresh() } }

    /** Leader: send a layout; everyone gets a few seconds to claim a position. */
    suspend fun callLayout(mapId: String, call: TeamCall): Unit = action {
        group?.let { sync!!.callLayout(it.id, mapId, call); refresh() }
    }

    /** Claim a position ([roleId] null = let mine go). Shows at once; the server has the final word. */
    suspend fun claim(roleId: String?) {
        val g = group ?: return
        val me = myId ?: return
        val mine = g.assignments.filterValues { it != me }
        group = g.copy(assignments = if (roleId == null) mine else mine + (roleId to me))
        try {
            sync!!.claimRole(g.id, roleId)
        } finally {
            runCatching { refresh() }
        }
    }

    /** Leader: start the synced countdown once everyone has a position; [staggered] false = one shared timer. */
    suspend fun startLayout(staggered: Boolean = true): Unit = action {
        group?.let { sync!!.startLayout(it.id, staggered); refresh() }
    }

    private var finishingSeq = -1
    private var endingGoAt: String? = null

    /** Picking time is up: have the server hand out free positions. Once per call, from any member. */
    fun finishClaims() {
        val g = group ?: return
        if (g.phase != "claiming" || finishingSeq == g.callSeq) return
        finishingSeq = g.callSeq
        scope.launch {
            // This phone's clock may run a little ahead of the server's: retry until it agrees.
            repeat(5) {
                // Latest claims and members, so nearby throws go to the same player.
                runCatching { refresh() }
                val cur = group
                if (cur == null || cur.id != g.id || cur.callSeq != g.callSeq || cur.phase != "claiming") return@launch
                val handout = cur.plan?.let { plan ->
                    runCatching { TeamLayouts.distribute(plan, cur.assignments, members.map { it.userId }) }.getOrNull()
                }
                runCatching { sync!!.finishClaims(g.id, handout) }
                runCatching { refresh() }
                val now = group
                if (now == null || now.id != g.id || now.callSeq != g.callSeq || now.phase != "claiming") return@launch
                delay(1000)
            }
        }
    }

    /** The last util is done: back to idle, still a team. Once per run, from any member. */
    fun endLayout() {
        val g = group ?: return
        val goAt = g.goAt ?: return
        if (g.phase != "running" || endingGoAt == goAt) return
        endingGoAt = goAt
        scope.launch {
            repeat(5) {
                runCatching { sync!!.endLayout(g.id) }
                runCatching { refresh() }
                val now = group
                if (now == null || now.id != g.id || now.phase != "running" || now.goAt != goAt) return@launch
                delay(1000)
            }
        }
    }

    /** Backstop for when no panel is open: move the layout on when its time is up. */
    private fun checkLayout() {
        when (val p = layoutPhase()) {
            is LayoutPhase.Claiming -> if (p.over) finishClaims()
            is LayoutPhase.Running -> if (p.over) endLayout()
            else -> {}
        }
    }

    private val cued = mutableSetOf<String>()

    /** Beep and buzz once per [key] (one position in one run): its util is due now. */
    fun throwCue(key: String) {
        if (!cued.add(key)) return
        beep()
        buzzThrow()
    }

    private fun beep() {
        val tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 100) }.getOrNull() ?: return
        runCatching { tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 300) }
        scope.launch {
            delay(500)
            runCatching { tone.release() }
        }
    }

    fun markSeen() {
        val g = group ?: return
        seenSeq = g.callSeq
        prefs.edit().putInt("seen_${g.id}", g.callSeq).apply()
    }

    /** MainActivity tells us when it's visible: live updates only run in the foreground. */
    fun setForeground(on: Boolean) {
        foreground = on
        if (on) startLive() else { liveJob?.cancel(); liveJob = null }
    }

    private suspend fun follow(groupId: String) {
        val switching = group?.id != groupId
        prefs.edit().putString("groupId", groupId).apply()
        if (switching) seenSeq = Int.MAX_VALUE // no buzz on the first load
        resyncClock()
        refresh()
        if (switching) group?.let { g ->
            val stored = prefs.getInt("seen_${g.id}", -1)
            // A call already running when you join still shows once.
            seenSeq = if (stored >= 0) stored else if (g.executeId != null) g.callSeq - 1 else g.callSeq
        }
        startLive()
    }

    private fun startLive() {
        val s = sync ?: return
        val gid = prefs.getString("groupId", null) ?: return
        if (!foreground) return
        liveJob?.cancel()
        liveJob = scope.launch {
            launch { s.changes(gid).catch { }.collect { runCatching { refresh() } } }
            while (isActive) {
                runCatching { refresh() }
                if (SystemClock.elapsedRealtime() - clockSyncedAt >= CLOCK_RESYNC_MS) resyncClock()
                checkLayout()
                // Every second while a layout is called, so claims and phase changes show up promptly.
                var waited = 0L
                while (waited < (if (group?.phase != null) FAST_POLL_MS else POLL_MS)) {
                    delay(FAST_POLL_MS)
                    waited += FAST_POLL_MS
                }
            }
        }
    }

    private suspend fun refresh(): Unit = lock.withLock {
        val s = sync ?: return@withLock
        val gid = prefs.getString("groupId", null) ?: return@withLock
        val me = s.userId()
        if (me == null) { clear(); return@withLock }
        myId = me
        val (g, m) = s.load(gid)
        if (g == null || m.none { it.userId == me }) { clear(); return@withLock }
        val wasNew = hasNewCall
        group = g
        members = m
        if (!wasNew && hasNewCall) buzz()
        // A new layout was called: line the clock up again before everyone counts down.
        if (g.phase == "claiming" && g.callSeq != clockSyncedSeq) {
            clockSyncedSeq = g.callSeq
            resyncClock()
        }
    }

    /** Measure the server clock again in the background (one measurement at a time). */
    private fun resyncClock() {
        val s = sync ?: return
        if (clockJob?.isActive == true) return
        clockSyncedAt = SystemClock.elapsedRealtime()
        clockJob = scope.launch { runCatching { clockOffsetMs = s.clockOffsetMs() } }
    }

    private fun clear() {
        liveJob?.cancel(); liveJob = null
        prefs.edit().remove("groupId").apply()
        group = null
        members = emptyList()
    }

    private suspend fun action(block: suspend () -> Unit) {
        busy = true
        try { block() } finally { busy = false }
    }

    /** Short buzz: a timed throw is due now. */
    fun buzzThrow() {
        val v = context.getSystemService(Vibrator::class.java) ?: return
        runCatching { v.vibrate(VibrationEffect.createOneShot(400, VibrationEffect.DEFAULT_AMPLITUDE)) }
    }

    private fun buzz() {
        val v = context.getSystemService(Vibrator::class.java) ?: return
        runCatching { v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 250, 120, 250), -1)) }
    }

    companion object {
        private const val POLL_MS = 20_000L
        private const val FAST_POLL_MS = 1_000L
        private const val CLOCK_RESYNC_MS = 60_000L

        @Volatile private var instance: Team? = null

        fun get(context: Context): Team = instance ?: synchronized(this) {
            instance ?: Team(context.applicationContext, Account.get(context)).also { instance = it }
        }

        /** Server error text to something a player can act on. */
        fun friendly(e: Throwable): String {
            val m = e.message.orEmpty()
            return when {
                "No group with that code" in m -> "No group with that code. Check it with your leader."
                "full" in m -> "That group is full (5 players)."
                "Only the leader" in m -> "Only the leader can do that."
                "Someone took that one" in m -> "Someone took that one. Pick another."
                "Picking is over" in m -> "Picking is over."
                "Positions are not set yet" in m -> "Positions are not set yet. Wait a moment."
                "Enter a name" in m -> "Enter a name first."
                "nonymous" in m -> "Group sign-in is switched off on the server. Sign in with email in Settings, or ask the app owner to allow anonymous sign-ins."
                // The server answered but with something unexpected (e.g. setup missing): say what.
                e is io.github.jan.supabase.exceptions.RestException -> "Server error: ${e.error}"
                else -> "Couldn't reach the server. Check your connection and try again."
            }
        }
    }
}
