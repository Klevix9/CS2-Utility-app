package app.cs2lineups.core

/**
 * The optional "cards" layout of the throw instructions: three stacked panels,
 * where to stand, where to aim and how to throw. Each card has a picture slot
 * (a radar crop, the aim screenshot, or none) and a few lines of text.
 */
data class InstructionCard(
    val kind: Kind,
    /** Big first line, e.g. "Go to Long doors". */
    val headline: String,
    /** Smaller lines under it. */
    val lines: List<String> = emptyList(),
    /** Practice-server command to copy, on the location card when recorded. */
    val command: String? = null,
) {
    enum class Kind(val title: String) {
        LOCATION("Location instruction"),
        AIM("Where to aim"),
        THROW("Throw instructions"),
    }
}

object LineupCards {
    fun of(l: Lineup, radar: Radar? = null): List<InstructionCard> =
        listOf(location(l, radar), aim(l), throwCard(l))

    fun location(l: Lineup, radar: Radar? = null): InstructionCard {
        val level = radar?.takeIf { it.hasLowerLevel }?.let { l.fromLevel(it) }
        val where = if (level == Level.LOWER) "${l.fromName} (lower level)" else l.fromName
        return InstructionCard(
            InstructionCard.Kind.LOCATION,
            "Go to $where",
            listOfNotNull(l.positionHint?.takeIf { it.isNotBlank() }),
            LineupSteps.setposCommand(l),
        )
    }

    fun aim(l: Lineup): InstructionCard = InstructionCard(
        InstructionCard.Kind.AIM,
        if (l.stance == Stance.CROUCH) "Crouch, then aim" else "Stand and aim",
        listOfNotNull(
            l.aim.description.takeIf { it.isNotBlank() } ?: "No aim point recorded yet",
            angles(l.aim),
        ),
    )

    fun throwCard(l: Lineup): InstructionCard = InstructionCard(
        InstructionCard.Kind.THROW,
        when (l.movement) {
            Movement.STILL -> "Stand still"
            Movement.JUMP -> "Jump throw"
            Movement.RUN -> "Run throw"
            Movement.WALK -> "Walk throw"
            Movement.RUN_JUMP -> "Run + jump throw"
        } + " · " + when (l.click) {
            Click.LEFT -> "left click"
            Click.RIGHT -> "right click"
            Click.BOTH -> "both buttons"
        },
        listOfNotNull(
            when (l.click) {
                Click.LEFT -> "Full throw"
                Click.RIGHT -> "Short lob"
                Click.BOTH -> "Medium throw"
            } + ", lands at ${l.targetName}",
            l.notes?.takeIf { it.isNotBlank() }?.let { "Tip: $it" },
        ),
    )

    /** Which card an execute/playlist step belongs to. */
    fun kindOf(kind: ExecStep.Kind): InstructionCard.Kind = when (kind) {
        ExecStep.Kind.POSITION -> InstructionCard.Kind.LOCATION
        ExecStep.Kind.AIM -> InstructionCard.Kind.AIM
        ExecStep.Kind.THROW -> InstructionCard.Kind.THROW
    }

    private fun angles(a: Aim): String? =
        if (a.pitch != null && a.yaw != null) "pitch ${LineupSteps.fmt(a.pitch)}, yaw ${LineupSteps.fmt(a.yaw)}" else null

}
