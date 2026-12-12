package app.cs2lineups.core

/** Which main screen to show: guided Beginner (one lineup, one cue at a time) or dense Pro (radar + cue grid). */
enum class UiMode {
    BEGINNER, PRO;

    /** Stored pref value (`uiMode`). */
    val key: String get() = name.lowercase()

    val label: String get() = if (this == PRO) "Pro" else "Beginner"

    companion object {
        val DEFAULT = BEGINNER
        fun parse(s: String?): UiMode = entries.firstOrNull { it.key == s } ?: DEFAULT
    }
}

/** One lineup as a compact card in the Pro grid / Beginner situation strip, numbered like its radar marker. */
data class CueCard(
    /** 1-based, matches the number drawn on the radar. */
    val number: Int,
    val lineup: Lineup,
    /** Throw shorthand, e.g. "JMP·L", "CR·L". */
    val pill: String,
    /** Where to stand, e.g. "Long doors". */
    val stand: String,
    /** Where to aim, short. */
    val aim: String,
    /** World units from your position, when known. */
    val distance: Double?,
)

/** One step of the Beginner cue HUD. */
data class Cue(val kind: Kind, val title: String, val detail: String?) {
    enum class Kind(val label: String) { POSITION("POSITION"), AIM("AIM"), THROW("THROW"), TIP("TIP") }
}

object QuickPicks {
    /** Most cards shown at once (radar stays readable). */
    const val LIMIT = 8

    /**
     * The lineups worth showing right now, in order:
     * - a landing spot is picked: its throw spots, nearest to you first;
     * - else your position is set: lineups thrown from within [Targets.REACH] of you, nearest first
     *   (or the few nearest ones when none are that close);
     * - else starter picks: one representative throw per landing cluster (recorded and easiest first).
     */
    fun cards(visible: List<Lineup>, me: WorldPos?, target: Target?, limit: Int = LIMIT): List<CueCard> {
        val picked: List<Pair<Lineup, Double?>> = when {
            target != null -> Targets.throwOptions(target, me).map { it.lineup to me?.let { _ -> it.distance } }
            me != null -> {
                val byDistance = visible.map { it to it.from.distanceTo(me) }.sortedBy { it.second }
                byDistance.filter { it.second <= Targets.REACH }.ifEmpty { byDistance.take(3) }
            }
            visible.isEmpty() -> emptyList()
            else -> Targets.group(visible)
                .sortedWith(
                    compareByDescending<Target> { g -> g.lineups.any { !it.placeholder } }
                        .thenByDescending { it.lineups.size }
                        .thenBy { it.name },
                )
                .mapNotNull { g -> g.lineups.minWithOrNull(starterOrder)?.let { it to null } }
        }
        return picked.take(limit).mapIndexed { i, (l, d) -> card(i + 1, l, d) }
    }

    private val starterOrder: Comparator<Lineup> = compareBy<Lineup>(
        { it.placeholder },
        { movementRank(it.movement) },
        { if (it.stance == Stance.STAND) 0 else 1 },
        { it.id },
    )

    private fun movementRank(m: Movement) = when (m) {
        Movement.STILL -> 0
        Movement.WALK -> 1
        Movement.JUMP -> 2
        Movement.RUN -> 3
        Movement.RUN_JUMP -> 4
    }

    fun card(number: Int, l: Lineup, distance: Double? = null) = CueCard(
        number = number,
        lineup = l,
        pill = pill(l),
        stand = l.fromName.ifBlank { "Throw spot" },
        aim = l.aim.description.ifBlank { if (l.placeholder) "Not recorded yet" else "See screenshot" },
        distance = distance,
    )

    /** Throw shorthand: [CR·]MOVE·CLICK, where a crouched still throw is just CR. "STL·L", "JMP·L", "CR·R", "CR·JMP·L". */
    fun pill(l: Lineup): String {
        val move = when (l.movement) {
            Movement.STILL -> "STL"
            Movement.JUMP -> "JMP"
            Movement.RUN -> "RUN"
            Movement.WALK -> "WLK"
            Movement.RUN_JUMP -> "RJMP"
        }
        val click = when (l.click) {
            Click.LEFT -> "L"
            Click.RIGHT -> "R"
            Click.BOTH -> "LR"
        }
        val parts = buildList {
            if (l.stance == Stance.CROUCH) add("CR")
            if (!(l.stance == Stance.CROUCH && l.movement == Movement.STILL)) add(move)
            add(click)
        }
        return parts.joinToString("·")
    }

    /** Big one-word labels for the Beginner Stance / Move / Click tiles. */
    fun stanceWord(l: Lineup) = if (l.stance == Stance.CROUCH) "CROUCH" else "STAND"
    fun moveWord(l: Lineup) = when (l.movement) {
        Movement.STILL -> "STILL"
        Movement.JUMP -> "JUMP"
        Movement.RUN -> "RUN"
        Movement.WALK -> "WALK"
        Movement.RUN_JUMP -> "RUN+JUMP"
    }
    fun clickWord(l: Lineup) = when (l.click) {
        Click.LEFT -> "LEFT"
        Click.RIGHT -> "RIGHT"
        Click.BOTH -> "BOTH"
    }

    /** Short tag for the cue HUD, e.g. "Stand · Jump". */
    fun tag(l: Lineup) = stanceWord(l).lowercase().replaceFirstChar { it.uppercase() } + " · " +
        moveWord(l).lowercase().replaceFirstChar { it.uppercase() }

    /** The Beginner cue sequence: go to the spot, aim, throw, then the tip if any. Same text as [LineupSteps]. */
    fun cues(l: Lineup, radar: Radar? = null): List<Cue> =
        LineupSteps.of(l, radar).mapIndexed { i, s ->
            val kind = when (i) {
                0 -> Cue.Kind.POSITION
                1 -> Cue.Kind.AIM
                2 -> Cue.Kind.THROW
                else -> Cue.Kind.TIP
            }
            // The position step's detail is the setpos command: not useful mid-match, so show the hint instead.
            when (kind) {
                Cue.Kind.POSITION -> Cue(kind, s.title, l.positionHint?.takeIf { it.isNotBlank() })
                Cue.Kind.AIM -> Cue(
                    kind,
                    (if (l.stance == Stance.CROUCH) "Crouch" else "Stand") + " and aim",
                    l.aim.description.ifBlank { "No aim point recorded yet" },
                )
                else -> Cue(kind, s.title, s.detail)
            }
        }

    /** HUD header, e.g. "CUE 2 OF 3 · AIM". */
    fun cueHeader(index: Int, cues: List<Cue>) = "CUE ${index + 1} OF ${cues.size} · ${cues[index].kind.label}"
}
