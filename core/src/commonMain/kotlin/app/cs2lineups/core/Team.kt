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
    /** Shared "GO" time for timed executes; not used yet. */
    @SerialName("go_at") val goAt: String? = null,
)

/** One member of a group (table `group_members`). */
@Serializable
data class TeamMember(
    @SerialName("user_id") val userId: String,
    val name: String,
    @SerialName("joined_at") val joinedAt: String = "",
)

/** What one member is told to do for the leader's current call. */
data class TeamTask(val execute: Execute, val roles: List<Role>, val throws: List<Lineup>)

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
        return TeamTask(e, roles, roles.flatMap { Executes.throwsOf(it, all) }.distinctBy { it.id })
    }

    /** True when the group has a call this device hasn't shown yet. */
    fun isNewCall(group: TeamGroup?, seenSeq: Int): Boolean =
        group != null && group.executeId != null && group.callSeq > seenSeq
}
