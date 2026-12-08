package app.cs2lineups.core

/** Combines this device's data with an account's saved data when the player signs in. */
object CloudMerge {
    /** Keeps every lineup from both; when both have the same id, this device's copy wins. */
    fun lineups(local: List<Lineup>, remote: List<Lineup>): List<Lineup> {
        val localIds = local.mapTo(HashSet()) { it.id }
        return remote.filter { it.id !in localIds } + local
    }
}
