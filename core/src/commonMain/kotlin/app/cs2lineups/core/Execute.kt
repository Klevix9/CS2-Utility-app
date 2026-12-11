package app.cs2lineups.core

import kotlinx.serialization.Serializable

/**
 * A ready-made set of throws. One role is a solo setup (several throws from one spot);
 * up to five roles is a team execute, where a group assigns each member a role.
 * Shape agreed with the executes work; this module only needs [id] and [Role.id] to be stable.
 */
@Serializable
data class Execute(
    val id: String,
    val name: String,
    val side: Side,
    /** "A", "B", "Mid": for filtering. */
    val site: String? = null,
    val roles: List<Role>,
    val notes: String? = null,
    /** Shipped default, as opposed to one the player made. */
    val builtIn: Boolean = false,
)

@Serializable
data class Role(
    /** Stable: group sessions map members to it. */
    val id: String,
    val name: String,
    /** Where to stand before the go call. */
    val startName: String? = null,
    val start: WorldPos? = null,
    val throws: List<ExecThrow>,
    /** Grenades this role gives away at buy time. */
    val drops: List<Drop> = emptyList(),
)

@Serializable
data class ExecThrow(
    /** Resolved like playlists, so a recorded lineup replaces its placeholder. */
    val lineupId: String,
    /** Seconds after "GO"; null = right after the previous throw. */
    val at: Double? = null,
    /** "roleId#throwIndex": throw only after that one. */
    val waitFor: String? = null,
)

@Serializable
data class Drop(val grenade: Grenade, val toRole: String)

object Executes {
    const val MAX_ROLES = 5

    /** A role's throws in order, following recorded replacements; ids that are gone are skipped. */
    fun throwsOf(role: Role, all: List<Lineup>): List<Lineup> =
        Playlists.resolve(Playlist(role.id, role.name, role.throws.map { it.lineupId }), all)

    /**
     * A role's throws with their time after GO. A throw without [ExecThrow.at] goes with the one
     * before it (null for leading throws: right at GO, or whenever the player is ready).
     */
    fun timedThrowsOf(role: Role, all: List<Lineup>): List<TimedThrow> {
        var last: Double? = null
        return role.throws.mapNotNull { t ->
            last = t.at ?: last
            Playlists.resolve(Playlist(role.id, role.name, listOf(t.lineupId)), all).firstOrNull()
                ?.let { TimedThrow(it, last, t.waitFor, role) }
        }
    }

    /** Problems with a map's executes, empty when fine. */
    fun problems(map: MapData): List<String> {
        val ids = map.lineups.map { it.id }.toSet()
        val out = mutableListOf<String>()
        map.executes.groupBy { it.id }.filterValues { it.size > 1 }.keys.forEach { out += "duplicate execute id $it" }
        for (e in map.executes) {
            if (e.roles.isEmpty() || e.roles.size > MAX_ROLES) out += "${e.id}: needs 1 to $MAX_ROLES roles"
            e.roles.groupBy { it.id }.filterValues { it.size > 1 }.keys.forEach { out += "${e.id}: duplicate role id $it" }
            for (r in e.roles) {
                if (r.throws.isEmpty()) out += "${e.id}/${r.id}: no throws"
                for (t in r.throws) if (t.lineupId !in ids) out += "${e.id}/${r.id}: unknown lineup ${t.lineupId}"
            }
        }
        return out
    }
}

/** One throw for a player, resolved to its lineup, with when to throw it. */
data class TimedThrow(val lineup: Lineup, val at: Double?, val waitFor: String?, val role: Role)
