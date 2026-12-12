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
        val step = LineupSteps.of(l, radar)[0]
        return InstructionCard(
            InstructionCard.Kind.LOCATION, step.title, listOfNotNull(step.detail), LineupSteps.setposCommand(l),
        )
    }

    fun aim(l: Lineup): InstructionCard {
        val step = LineupSteps.of(l)[1]
        return InstructionCard(InstructionCard.Kind.AIM, step.title, listOfNotNull(step.detail))
    }

    fun throwCard(l: Lineup): InstructionCard {
        val steps = LineupSteps.of(l)
        return InstructionCard(
            InstructionCard.Kind.THROW,
            steps[2].title,
            listOfNotNull(steps[2].detail, "Lands at ${l.targetName}", steps.getOrNull(3)?.detail),
        )
    }

    /** Which card an execute/playlist step belongs to. */
    fun kindOf(kind: ExecStep.Kind): InstructionCard.Kind = when (kind) {
        ExecStep.Kind.POSITION -> InstructionCard.Kind.LOCATION
        ExecStep.Kind.AIM -> InstructionCard.Kind.AIM
        ExecStep.Kind.THROW -> InstructionCard.Kind.THROW
    }

}
