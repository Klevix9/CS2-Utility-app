package app.cs2lineups.core

/**
 * A deliberately small set of useful site, mid-control and defensive throws for Simple mode.
 * These are catalogue selections, not a claim of new in-game verification or measured aim tolerance.
 * The choices avoid documented demanding releases and spawn-specific instant variants; stationary
 * movement alone does not qualify an entry. Advanced retains the complete catalogue.
 */
object SimpleLineups {
    val idsByMap: Map<String, Set<String>> = mapOf(
        "de_dust2" to setOf(
            "d2-t-smoke-xbox-from-t-spawn-corner",
            "d2-t-smoke-ct-spawn-from-xbox",
            "d2-t-smoke-long-corner-from-outside-a-long",
            "d2-t-smoke-b-window-from-outside-b-tunnels",
            "d2-t-smoke-b-doors-from-outside-b-tunnels",
            "d2-t-smoke-a-cross-from-dumpster",
            "d2-ct-smoke-long-doors-from-elevator",
            "d2-ct-smoke-bottom-mid-from-ct-mid",
            "d2-ct-flash-b-site-from-ct-mid",
            "d2-t-flash-b-site-from-upper-tunnels",
            "d2-t-flash-a-long-from-long-doors",
            "d2-t-flash-a-site-from-short",
            "d2-ct-flash-a-site-from-ct-spawn",
            "d2-ct-molotov-back-plat-from-outside-b-doors",
            "d2-ct-molotov-a-site-from-ct-spawn",
            "d2-t-he-mid-doors-from-xbox",
        ),
        "de_mirage" to setOf(
            "mi-t-smoke-top-mid-from-t-spawn",
            "mi-t-smoke-catwalk-from-top-mid",
            "mi-t-smoke-stairs-from-a-ramp",
            "mi-t-smoke-ticket-booth-from-a-ramp-b",
            "mi-t-smoke-jungle-and-connector-from-t-roof-c",
            "mi-t-smoke-market-window-from-back-alley",
            "mi-t-smoke-market-door-from-back-alley",
            "mi-ct-smoke-b-apts-from-market-window",
            "mi-ct-smoke-a-ramp-from-ct-spawn",
            "mi-t-flash-a-ramp-from-a-ramp",
            "mi-t-flash-b-site-from-apts",
            "mi-ct-flash-stairs-from-stairs",
            "mi-both-flash-underpass-from-connector",
            "mi-t-molotov-dark-from-tetris",
            "mi-ct-molotov-b-apts-from-b-site",
            "mi-ct-molotov-underpass-from-jungle",
            "mi-ct-he-default-from-top-connector",
        ),
        "de_inferno" to setOf(
            "in-t-smoke-ct-from-banana",
            "in-t-smoke-coffins-from-half-wall-a",
            "in-t-smoke-arches-from-alt-mid",
            "in-t-smoke-moto-from-alt-mid",
            "in-t-smoke-pit-from-alt-mid",
            "in-t-smoke-boiler-from-alt-mid",
            "in-ct-smoke-b-entrance-from-ct",
            "in-ct-smoke-half-wall-from-church",
            "in-ct-flash-top-banana-from-ct",
            "in-t-flash-balcony-from-apts",
            "in-t-flash-top-mid-from-underpass",
            "in-ct-flash-short-from-pit",
            "in-t-molotov-1st-oranges-from-car",
            "in-t-molotov-second-oranges-from-car",
            "in-ct-molotov-car-from-oranges",
            "in-t-he-first-orange-from-car",
        ),
        "de_nuke" to setOf(
            "nu-t-smoke-outside-main-from-outside-t-spawn",
            "nu-t-smoke-outside-garage-from-outside-t-spawn",
            "nu-t-smoke-secret-close-from-under-silo",
            "nu-t-smoke-secret-far-from-under-silo",
            "nu-t-smoke-a-main-from-t-roof",
            "nu-ct-smoke-squeaky-from-heaven",
            "nu-ct-smoke-trophy-from-ramp",
            "nu-t-flash-hut-from-lobby",
            "nu-t-flash-a-main-from-a-main-roof",
            "nu-ct-flash-a-site-from-ct-spawn",
            "nu-ct-molotov-hut-from-heaven",
            "nu-ct-molotov-dark-from-b-ramp",
            "nu-t-molotov-hut-roof-from-silo",
            "nu-t-molotov-secret-entry-from-mini",
            "nu-ct-he-dark-from-b-ramp",
            "nu-t-he-t-red-from-under-silo",
        ),
        "de_ancient" to setOf(
            "an-t-smoke-top-mid-from-t-spawn",
            "an-t-smoke-ct-from-outside-a",
            "an-t-smoke-temple-from-outside-a",
            "an-t-smoke-back-alley-from-ruins-corner",
            "an-t-smoke-b-alley-from-ruins",
            "an-t-smoke-donut-from-t-mid",
            "an-ct-smoke-a-long-from-a-site",
            "an-ct-smoke-b-ramp-from-b-entry",
            "an-ct-smoke-a-main-from-ct-spawn",
            "an-t-flash-a-site-from-a-main",
            "an-t-flash-b-pillar-from-b-doors",
            "an-ct-flash-donut-from-donut",
            "an-ct-flash-b-ramp-from-cave",
            "an-t-molotov-pillar-from-b-doors",
            "an-t-molotov-wood-from-b-door",
            "an-ct-molotov-elbow-from-top-mid",
            "an-t-he-stairs-from-t-mid",
        ),
        "de_anubis" to setOf(
            "au-t-smoke-top-mid-from-t-spawn",
            "au-t-smoke-heaven-from-water-b",
            "au-t-smoke-platform-from-water",
            "au-t-smoke-connector-from-t-upper",
            "au-t-smoke-temple-from-ruins",
            "au-t-smoke-ct-from-ruins",
            "au-ct-smoke-bridge-from-mid",
            "au-ct-smoke-a-main-from-ct-spawn",
            "au-t-flash-a-main-from-water",
            "au-t-flash-b-site-from-ruins",
            "au-ct-flash-water-from-heaven",
            "au-ct-flash-b-long-from-ct",
            "au-t-molotov-plat-from-water",
            "au-t-molotov-mid-doors-from-bridge",
            "au-ct-molotov-b-default-from-sniper",
            "au-ct-he-water-corner-from-plat",
        ),
        "de_cache" to setOf(
            "ca-t-smoke-ct-from-sun-room",
            "ca-t-smoke-heaven-from-b-main",
            "ca-t-smoke-forklift-from-outside-squeaky",
            "ca-t-smoke-back-a-site-from-outside-squeaky",
            "ca-t-smoke-left-mid-from-garage",
            "ca-t-smoke-right-mid-from-garage",
            "ca-ct-smoke-a-main-from-truck",
            "ca-ct-smoke-garbage-from-connector",
            "ca-t-flash-a-main-from-a-main",
            "ca-t-molotov-headshot-from-sun-room",
            "ca-t-molotov-newbox-from-sun-room",
            "ca-t-molotov-backsite-from-sun-room",
            "ca-ct-molotov-boost-from-connector",
            "ca-t-molotov-sandbags-from-garage",
            "ca-t-he-backsite-from-sun-room",
        ),
    )

    private val ids = idsByMap.values.flatten().toSet()
    private val demandingCue = Regex(
        "very\\s+precise|pixel[ -]?perfect|crouch[- ]jump|\\b(?:walk|run)\\s+(?:forward|back|left|right)|" +
            "\\b(?:hold|press)\\s+[\"']?[wasd][\"']?\\b|\\b\\d+(?:\\.\\d+)?\\s*(?:seconds?|secs?|s)\\b",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Standalone custom throws remain in Advanced; a recording that replaces a selected throw
     * inherits its place in Simple. Following links also supports successive local recordings.
     */
    fun select(lineups: List<Lineup>): List<Lineup> {
        val byId = lineups.associateBy { it.id }
        val replaced = lineups.mapNotNull { it.replaces }.toSet()
        fun hasSimpleOrigin(l: Lineup): Boolean {
            var id: String? = l.id
            val visited = mutableSetOf<String>()
            while (id != null && visited.add(id)) {
                if (id in ids) return true
                id = byId[id]?.replaces
            }
            return false
        }
        return lineups.filter { l ->
            l.id !in replaced && !l.placeholder &&
                l.movement in setOf(Movement.STILL, Movement.JUMP) &&
                !demandingCue.containsMatchIn(l.notes.orEmpty()) && hasSimpleOrigin(l)
        }
    }
}
