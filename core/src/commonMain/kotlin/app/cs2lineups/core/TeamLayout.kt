package app.cs2lineups.core

import kotlinx.serialization.Serializable
import kotlin.math.ceil

/**
 * A layout the captain called for the team (stored in `groups.plan`). It carries the lineups
 * themselves, so a playlist or custom lineup only the captain has still shows on every phone.
 */
@Serializable
data class TeamCall(
    val name: String,
    /** Execute id, or "playlist:<id>". */
    val source: String,
    val roles: List<CallRole>,
    /** Seconds from Start until the last util is due. */
    val countdown: Int = TeamLayouts.DEFAULT_COUNTDOWN,
)

/** One position in a called layout, e.g. "Ticket booth smoke". Members claim these. */
@Serializable
data class CallRole(
    val id: String,
    val name: String,
    val lineups: List<Lineup>,
    /** Seconds against the others: -1 = thrown 1 s before the latest throw(s). Only differences matter. */
    val offset: Double = 0.0,
)

/** Where a called layout stands, on the server's clock. */
sealed interface LayoutPhase {
    data object None : LayoutPhase
    /** Members pick their position; [secondsLeft] counts down the claim window. */
    data class Claiming(val secondsLeft: Int, val over: Boolean) : LayoutPhase
    /** Everyone has a position; waiting for the captain's Start. */
    data object Ready : LayoutPhase
    /** Timer running; [over] once the last util plus [TeamLayouts.END_HOLD_MS] has passed. */
    data class Running(val goAtMs: Long, val over: Boolean) : LayoutPhase
}

object TeamLayouts {
    /** Must match claim window in call_layout (groups.sql). */
    const val CLAIM_SECONDS = 5
    const val DEFAULT_COUNTDOWN = 10
    const val MIN_COUNTDOWN = 3
    const val MAX_COUNTDOWN = 60
    /** "THROW" stays up this long after the last util before everyone goes back. */
    const val END_HOLD_MS = 3000L
    const val OFFSET_STEP = 0.5
    const val MAX_ROLES = 10

    /** An execute as a call: one position per role, timed by its first throw's `at`. */
    fun fromExecute(e: Execute, all: List<Lineup>, countdown: Int = DEFAULT_COUNTDOWN): TeamCall =
        TeamCall(
            name = e.name,
            source = e.id,
            roles = e.roles.map { r ->
                CallRole(r.id, r.name, Executes.throwsOf(r, all), r.throws.firstNotNullOfOrNull { it.at } ?: 0.0)
            }.filter { it.lineups.isNotEmpty() },
            countdown = countdown,
        )

    /** A playlist as a call: one position per throw, named after the lineup. */
    fun fromPlaylist(p: Playlist, all: List<Lineup>, countdown: Int = DEFAULT_COUNTDOWN): TeamCall {
        val byId = all.associateBy { it.id }
        return TeamCall(
            name = p.name,
            source = "playlist:${p.id}",
            roles = Playlists.resolve(p, all).take(MAX_ROLES).map { l ->
                // A recording keeps the offset set on the placeholder it replaced.
                val off = p.offsets[l.id] ?: l.replaces?.let { p.offsets[it] } ?: 0.0
                CallRole(l.id, l.title, listOf(byId[l.id] ?: l), off)
            },
            countdown = countdown,
        )
    }

    /** A countdown long enough that even the earliest throw gets a couple of seconds. */
    fun safeCountdown(call: TeamCall): Int {
        val spread = spread(call)
        return call.countdown.coerceIn(MIN_COUNTDOWN, MAX_COUNTDOWN).coerceAtLeast(ceil(spread).toInt() + 2)
    }

    private fun spread(call: TeamCall): Double {
        if (call.roles.isEmpty()) return 0.0
        return call.roles.maxOf { it.offset } - call.roles.minOf { it.offset }
    }

    /** When [role] must be thrown: the latest role is due at [goAtMs], the others earlier by their offset. */
    fun dueMs(call: TeamCall, role: CallRole, goAtMs: Long): Long {
        val latest = call.roles.maxOfOrNull { it.offset } ?: 0.0
        return goAtMs - ((latest - role.offset) * 1000).toLong()
    }

    /** Whole seconds shown on a countdown to [dueMs] (rounded up, 0 once due). */
    fun secondsLeft(dueMs: Long, nowMs: Long): Int = if (nowMs >= dueMs) 0 else ((dueMs - nowMs + 999) / 1000).toInt()

    /** Positions held by [userId], in layout order. */
    fun rolesOf(group: TeamGroup, userId: String?): List<CallRole> =
        group.plan?.roles.orEmpty().filter { userId != null && group.assignments[it.id] == userId }

    /** Who holds [role], if they're still in the group. */
    fun holder(group: TeamGroup, role: CallRole, members: List<TeamMember>): TeamMember? =
        members.firstOrNull { it.userId == group.assignments[role.id] }

    fun phase(group: TeamGroup?, nowMs: Long, parseTime: (String) -> Long): LayoutPhase {
        if (group?.plan == null) return LayoutPhase.None
        return when (group.phase) {
            "claiming" -> {
                val until = group.claimUntil?.let(parseTime) ?: nowMs
                LayoutPhase.Claiming(secondsLeft(until, nowMs), nowMs >= until)
            }
            "ready" -> LayoutPhase.Ready
            "running" -> {
                val go = group.goAt?.let(parseTime) ?: return LayoutPhase.Ready
                LayoutPhase.Running(go, nowMs >= go + END_HOLD_MS)
            }
            else -> LayoutPhase.None
        }
    }

    /** Offset label for the captain's picker: "together", "1 s early", "0.5 s late". */
    fun offsetLabel(offset: Double): String {
        if (offset == 0.0) return "with the others"
        val n = kotlin.math.abs(offset)
        val s = if (n % 1.0 == 0.0) n.toInt().toString() else n.toString()
        return if (offset < 0) "$s s earlier" else "$s s later"
    }
}
