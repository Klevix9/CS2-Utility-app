package app.cs2lineups.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A named, ordered set of throws the player wants to do together, e.g. window + short from one spot. */
@Serializable
data class Playlist(
    val id: String,
    val name: String,
    val lineupIds: List<String>,
    /** Team timing per lineup id, in seconds: -1 means thrown 1 s before the others. Missing = 0. */
    val offsets: Map<String, Double> = emptyMap(),
)

object Playlists {
    /** Throws closer than this (world units) count as "from the same spot". */
    const val SAME_SPOT = 64.0

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(Playlist.serializer())

    fun encode(playlists: List<Playlist>): String = json.encodeToString(serializer, playlists)

    fun decode(text: String?): List<Playlist> =
        text?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    fun add(p: Playlist, id: String): Playlist = if (id in p.lineupIds) p else p.copy(lineupIds = p.lineupIds + id)

    fun remove(p: Playlist, id: String): Playlist = p.copy(lineupIds = p.lineupIds - id)

    /** True if [l], or the unrecorded lineup it was recorded from, is in [p]. */
    fun contains(p: Playlist, l: Lineup): Boolean = l.id in p.lineupIds || l.replaces in p.lineupIds

    /** [p] without [l], also dropping the unrecorded lineup it was recorded from. */
    fun without(p: Playlist, l: Lineup): Playlist = p.copy(lineupIds = p.lineupIds - setOfNotNull(l.id, l.replaces))

    /**
     * The playlist's throws in order. [all] should hold every lineup, placeholders included:
     * an id replaced by a recorded lineup resolves to the recording; ids that are gone are skipped.
     */
    fun resolve(p: Playlist, all: List<Lineup>): List<Lineup> {
        val byId = all.associateBy { it.id }
        val replacement = all.filter { it.replaces != null }.associateBy { it.replaces!! }
        return p.lineupIds.mapNotNull { replacement[it] ?: byId[it] }.distinctBy { it.id }
    }

    /** Other throws from (about) the same spot as [l]; heights must match too when both are known (Nuke floors). */
    fun sameSpot(l: Lineup, all: List<Lineup>): List<Lineup> = all.filter {
        it.id != l.id && it.from.distanceTo(l.from) <= SAME_SPOT &&
            (it.fromZ == null || l.fromZ == null || kotlin.math.abs(it.fromZ - l.fromZ) <= SAME_SPOT)
    }
}
