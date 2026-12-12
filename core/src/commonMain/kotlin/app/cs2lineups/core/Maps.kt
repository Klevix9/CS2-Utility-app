package app.cs2lineups.core

/** Premier + FACEIT pools (id to display name); each needs data/maps/<id>.json. */
object Maps {
    val all = listOf(
        "de_dust2" to "Dust II", "de_mirage" to "Mirage", "de_inferno" to "Inferno",
        "de_nuke" to "Nuke", "de_ancient" to "Ancient", "de_anubis" to "Anubis", "de_cache" to "Cache",
    )

    fun displayName(id: String): String = all.firstOrNull { it.first == id }?.second ?: id
}
