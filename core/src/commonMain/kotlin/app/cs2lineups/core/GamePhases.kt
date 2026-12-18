package app.cs2lineups.core

/**
 * Round phase categorization and filtering helpers:
 * - [GamePhase.EARLY]: Early game (spawn throws, opening mid/main/banana control, CT rush denial)
 * - [GamePhase.MID]: Mid game (site executes, splits, mid-round utility)
 * - [GamePhase.LATE_RETAKE]: Late game / retake (post-plant denial, CT site retakes, late re-smokes)
 *
 * Lineups with explicit [Lineup.phases] use those directly; otherwise [infer] assigns one or more
 * phases deterministically so every lineup remains discoverable without manual tagging.
 */
object GamePhases {
    private val EARLY_FROM = listOf(
        "spawn", "t ramp", "outside t", "outside long", "outside tunnels",
        "b halls", "alt mid", "banana", "ct red", "silo", "top mid",
        "t alley", "water", "ruins",
    )

    private val EARLY_TARGET = listOf(
        "top mid", "mid", "xbox", "window", "elbow", "bridge", "canals",
        "long doors", "tunnel", "tunnels", "banana", "half wall", "half-wall",
        "a main", "b main", "b entrance", "b ramp", "a ramp", "b apts",
        "back apts", "palace", "garage", "secret", "squeaky", "outside main",
        "t red", "top silo", "lower mid", "mid doors", "bottom mid",
        "connector", "catwalk", "short",
    )

    private val CT_EARLY_TARGET = listOf(
        "main", "ramp", "banana", "doors", "tunnel", "tunnels", "apts",
        "palace", "mid", "elbow", "bridge", "canals", "squeaky",
        "secret", "garage", "t red",
    )

    private val LATE_KEYWORDS = listOf(
        "retake", "retakes", "post-plant", "post plant", "defuse",
        "default", "plant", "bomb", "ninja", "clutch", "afterplant", "after-plant",
    )

    private val RETAKE_TARGETS = listOf(
        "site", "bombsite", "default", "plant", "quad", "forklift", "goose",
        "car", "coffins", "newbox", "new box", "dark", "pit", "triple",
        "firebox", "tetris", "hut", "squeaky", "b plat", "platform", "back plat",
        "pillar", "bench", "van", "sandbags", "boost", "a cross", "b doors",
        "b window", "palace", "a ramp", "b main", "a main", "banana",
        "tunnel", "tunnels",
    )

    private val RETAKE_ON_SITE_TARGETS = listOf(
        "site", "bombsite", "default", "plant", "coffins", "quad", "triple",
        "firebox", "hut", "goose", "car", "dark", "pit", "forklift",
        "pillar", "bench", "van",
    )

    private val T_POSTPLANT_UTIL_TARGETS = listOf(
        "default", "site", "bombsite", "goose", "car", "coffins", "quad",
        "triple", "firebox", "dark", "pit", "newbox", "new box", "back plat",
        "platform", "ct", "heaven", "temple", "hut", "pillar", "bench",
        "van", "sandbags", "boost",
    )

    private val T_RETAKE_SMOKE_TARGETS = listOf(
        "ct", "heaven", "jungle", "market", "temple", "donut", "coffins",
        "arch", "arches", "library", "moto", "church", "cross", "b doors",
        "b window", "b site", "a site", "back a", "front b", "site", "bombsite",
    )

    private val MID_TARGETS = listOf(
        "ct", "heaven", "jungle", "stairs", "ticket", "coffins", "site",
        "bombsite", "cross", "arch", "arches", "temple", "donut", "market",
        "secret", "vent", "garage", "connector", "short", "catwalk",
    )

    fun label(phase: GamePhase): String = when (phase) {
        GamePhase.EARLY -> "Early game"
        GamePhase.MID -> "Mid game"
        GamePhase.LATE_RETAKE -> "Late game / retake"
    }

    fun shortLabel(phase: GamePhase): String = when (phase) {
        GamePhase.EARLY -> "Early"
        GamePhase.MID -> "Mid"
        GamePhase.LATE_RETAKE -> "Late / retake"
    }

    /** Effective round phase(s) for [lineup], ordered consistently by [GamePhase.entries]. */
    fun of(lineup: Lineup): Set<GamePhase> {
        val raw = if (lineup.phases.isNotEmpty()) lineup.phases else infer(lineup)
        return GamePhase.entries.filterTo(LinkedHashSet()) { it in raw }
    }

    /** Infers one or more round phases when explicit [Lineup.phases] are not supplied. */
    fun infer(lineup: Lineup): Set<GamePhase> {
        val fn = lineup.fromName.lowercase()
        val tn = lineup.targetName.lowercase()
        val txt = listOfNotNull(lineup.title, fn, tn, lineup.notes).joinToString(" ").lowercase()
        val out = LinkedHashSet<GamePhase>()

        if (containsAnyTerm(txt, LATE_KEYWORDS)) {
            out += GamePhase.LATE_RETAKE
        }

        val fromSpawn = containsTerm(fn, "spawn")
        if (fromSpawn ||
            (containsAnyTerm(fn, EARLY_FROM) && containsAnyTerm(tn, EARLY_TARGET)) ||
            (lineup.side == Side.CT && containsAnyTerm(tn, CT_EARLY_TARGET))
        ) {
            out += GamePhase.EARLY
        }

        if (lineup.side != Side.T &&
            containsAnyTerm(tn, RETAKE_TARGETS) &&
            (!fromSpawn || containsAnyTerm(tn, RETAKE_ON_SITE_TARGETS))
        ) {
            out += GamePhase.LATE_RETAKE
        }

        if (lineup.side != Side.CT && (
                ((lineup.grenade == Grenade.MOLOTOV || lineup.grenade == Grenade.HE) && containsAnyTerm(tn, T_POSTPLANT_UTIL_TARGETS)) ||
                    (lineup.grenade == Grenade.SMOKE && containsAnyTerm(tn, T_RETAKE_SMOKE_TARGETS))
                )
        ) {
            out += GamePhase.LATE_RETAKE
        }

        if (!fromSpawn || containsAnyTerm(tn, MID_TARGETS)) {
            out += GamePhase.MID
        }

        if (out.isEmpty()) {
            out += GamePhase.MID
        }
        return GamePhase.entries.filterTo(LinkedHashSet()) { it in out }
    }

    /** Cycles through null -> Early -> Mid -> Late / retake -> null. */
    fun next(current: GamePhase?): GamePhase? = when (current) {
        null -> GamePhase.EARLY
        GamePhase.EARLY -> GamePhase.MID
        GamePhase.MID -> GamePhase.LATE_RETAKE
        GamePhase.LATE_RETAKE -> null
    }

    internal fun containsTerm(text: String, term: String): Boolean {
        val needle = term.lowercase()
        if (needle.isEmpty()) return false
        var start = 0
        while (true) {
            val idx = text.indexOf(needle, start)
            if (idx < 0) return false
            val end = idx + needle.length
            val leftOk = idx == 0 || !text[idx - 1].isLetter()
            val rightOk = end == text.length || !text[end].isLetter()
            if (leftOk && rightOk) return true
            start = idx + 1
        }
    }

    private fun containsAnyTerm(text: String, terms: List<String>): Boolean =
        terms.any { containsTerm(text, it) }
}
