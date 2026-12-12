package app.cs2lineups.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A team group as stored on the server (table `groups`). The leader's current call is [executeId] + [assignments]. */
@Serializable
data class TeamGroup(
    val id: String,
    val code: String,
    @SerialName("leader_id") val leaderId: String,
    @SerialName("map_id") val mapId: String? = null,
    @SerialName("execute_id") val executeId: String? = null,
    /** Role id to member user id. One member can hold several roles. */
    val assignments: Map<String, String> = emptyMap(),
    /** Goes up with every call, so each new call prompts everyone once. */
    @SerialName("call_seq") val callSeq: Int = 0,
    /** When the last util of the running layout is due (server clock). Earlier throws are due before it. */
    @SerialName("go_at") val goAt: String? = null,
    /** The called layout with its roles, offsets and lineups; null when nothing is called. See [TeamLayouts]. */
    val plan: TeamCall? = null,
    /** "claiming", "ready" or "running" while a layout is called; null otherwise. */
    val phase: String? = null,
    /** End of the role-claim window (server clock). */
    @SerialName("claim_until") val claimUntil: String? = null,
)

/** One member of a group (table `group_members`). */
@Serializable
data class TeamMember(
    @SerialName("user_id") val userId: String,
    val name: String,
    @SerialName("joined_at") val joinedAt: String = "",
)

/** What one member is told to do for the leader's current call. [timed] is in throw order. */
data class TeamTask(val execute: Execute, val roles: List<Role>, val timed: List<TimedThrow>) {
    val throws: List<Lineup> get() = timed.map { it.lineup }
}

/** Where one throw stands against the team timer. */
sealed interface ThrowTiming {
    /** No time set: throw when ready. */
    data object Untimed : ThrowTiming
    data class Wait(val secondsLeft: Int) : ThrowTiming
    /** From its time until [TeamPlan.THROW_WINDOW] seconds later. */
    data object Now : ThrowTiming
    data object Past : ThrowTiming
}

object TeamPlan {
    const val MAX_MEMBERS = 5
    const val CODE_LENGTH = 6
    /** No 0/O, 1/I/L: easy to read out over voice chat. Must match supabase/schema.sql. */
    const val CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    const val MAX_NAME = 24

    /** Join code as typed ("abc 123", "ABC-123") to its stored form, or null if it can't be one. */
    fun normaliseCode(raw: String): String? {
        val c = raw.uppercase().filter { it.isLetterOrDigit() }
        return c.takeIf { it.length == CODE_LENGTH && it.all { ch -> ch in CODE_ALPHABET } }
    }

    fun cleanName(raw: String): String = raw.trim().replace(Regex("\\s+"), " ").take(MAX_NAME)

    /**
     * Roles handed out in join order (leader first). With fewer members than roles, the first
     * members take the extra roles too, so every throw has someone.
     */
    fun autoAssign(execute: Execute, members: List<TeamMember>): Map<String, String> {
        if (members.isEmpty()) return emptyMap()
        val ordered = members.sortedBy { it.joinedAt }
        return execute.roles.withIndex().associate { (i, r) -> r.id to ordered[i % ordered.size].userId }
    }

    /** Roles whose holder isn't in the group (left, or never assigned). */
    fun unassigned(execute: Execute, assignments: Map<String, String>, members: List<TeamMember>): List<Role> {
        val ids = members.map { it.userId }.toSet()
        return execute.roles.filter { assignments[it.id] !in ids }
    }

    /** [userId]'s roles and their throws in order, or null if the call gives them nothing. */
    fun taskFor(group: TeamGroup, executes: List<Execute>, all: List<Lineup>, userId: String): TeamTask? {
        val e = executes.firstOrNull { it.id == group.executeId } ?: return null
        val roles = e.roles.filter { group.assignments[it.id] == userId }
        if (roles.isEmpty()) return TeamTask(e, emptyList(), emptyList())
        // Several roles: merge by time; untimed throws keep their place at the front (stable sort).
        val timed = roles.flatMap { Executes.timedThrowsOf(it, all) }.distinctBy { it.lineup.id }.sortedBy { it.at ?: 0.0 }
        return TeamTask(e, roles, timed)
    }

    /** Seconds the "throw now" cue stays up. */
    const val THROW_WINDOW = 2.0
    /** Countdown before GO when the leader starts the timer. Must match start_timer in groups.sql. */
    const val GO_DELAY_SECONDS = 5

    /** [t] against a timer that says GO at [goAtMs], at time [nowMs] (both server clock). */
    fun timing(t: TimedThrow, goAtMs: Long?, nowMs: Long): ThrowTiming {
        val at = t.at ?: return ThrowTiming.Untimed
        if (goAtMs == null) return ThrowTiming.Untimed
        val due = goAtMs + (at * 1000).toLong()
        return when {
            nowMs < due -> ThrowTiming.Wait(((due - nowMs + 999) / 1000).toInt())
            nowMs < due + (THROW_WINDOW * 1000).toLong() -> ThrowTiming.Now
            else -> ThrowTiming.Past
        }
    }

    /** True when the group has a call this device hasn't shown yet. */
    fun isNewCall(group: TeamGroup?, seenSeq: Int): Boolean =
        group != null && (group.executeId != null || group.plan != null) && group.callSeq > seenSeq
}
