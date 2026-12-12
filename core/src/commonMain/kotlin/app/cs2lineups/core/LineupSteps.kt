package app.cs2lineups.core

/** One line of the throw instructions. */
data class ThrowStep(val title: String, val detail: String? = null)

object LineupSteps {
    /** Player-facing instructions; exact coordinates remain in [setposCommand] for practice. */
    fun of(l: Lineup, radar: Radar? = null): List<ThrowStep> {
        val notes = noteLines(l)
        val level = radar?.takeIf { it.hasLowerLevel }?.let { l.fromLevel(it) }
        val name = l.fromName.trim().ifBlank { "the throw spot" }
        val where = if (level == Level.LOWER) "$name (lower level)" else name
        val position = positionHint(l) ?: "Position reference not recorded yet."
        val instructions = notes.filter { isThrowNote(it) && !isPracticeNote(it) }
            .map { if (it.startsWith("Throw:", ignoreCase = true)) it.substringAfter(':').trim() else it }
        val tips = notes.filterNot {
            it.startsWith("Position:", ignoreCase = true) || isPracticeNote(it) || isThrowNote(it)
        }
        val steps = mutableListOf(
            ThrowStep("Go to $where", position),
            ThrowStep(if (l.stance == Stance.CROUCH) "Crouch, then aim" else "Stand and aim", aimText(l)),
            ThrowStep(throwTitle(l), (instructions + clickInstruction(l)).joinToString("\n")),
        )
        tips.takeIf { it.isNotEmpty() }?.let { steps += ThrowStep("Tip", it.joinToString("\n")) }
        return steps
    }

    /** An authored map cue, without the missing-reference message used by the reader. */
    fun positionHint(l: Lineup): String? =
        l.positionHint?.trim()?.takeIf { it.isNotBlank() && !isPracticeNote(it) }
            ?: noteLines(l).firstOrNull { it.startsWith("Position:", ignoreCase = true) }
                ?.substringAfter(':')?.trim()?.takeIf { it.isNotBlank() && !isPracticeNote(it) }

    /** Missing screenshots never replace a written aim reference. */
    fun aimText(l: Lineup): String = l.aim.description.trim()
        .takeIf { it.isNotBlank() && !l.placeholder && !isPracticeNote(it) }
        ?: "No aim point recorded yet"

    /** Attribution and technical notes belong with the optional practice information. */
    fun practiceNotes(l: Lineup): String? = noteLines(l).filter(::isPracticeNote)
        .joinToString("\n").ifBlank { null }

    private fun noteLines(l: Lineup): List<String> = l.notes.orEmpty().lines().map { it.trim() }.filter { it.isNotBlank() }

    private fun isPracticeNote(line: String): Boolean =
        line.startsWith("Source:", ignoreCase = true) ||
            Regex("\\b(setpos|setang|getpos|pitch|yaw)\\b", RegexOption.IGNORE_CASE).containsMatchIn(line)

    private fun isThrowNote(line: String): Boolean =
        line.startsWith("Throw:", ignoreCase = true) ||
            line.startsWith("Walk forward, then jump", ignoreCase = true) ||
            line.startsWith("Crouch-jump while throwing", ignoreCase = true)

    private fun throwTitle(l: Lineup): String = listOf(
        if (l.stance == Stance.CROUCH) "Crouch" else "Stand",
        when (l.click) {
            Click.LEFT -> "left click"
            Click.RIGHT -> "right click"
            Click.BOTH -> "both mouse buttons"
        },
        when (l.movement) {
            Movement.STILL -> "stationary throw"
            Movement.JUMP -> "jump throw"
            Movement.RUN -> "run throw"
            Movement.WALK -> "walk throw"
            Movement.RUN_JUMP -> "run + jump throw"
        },
    ).joinToString(" · ")

    private fun clickInstruction(l: Lineup): String {
        val hold = when (l.click) {
            Click.LEFT -> "Hold left click"
            Click.RIGHT -> "Hold right click"
            Click.BOTH -> "Hold both mouse buttons"
        }
        val release = if (l.click == Click.BOTH) "release both buttons" else "release"
        val action = when (l.movement) {
            Movement.STILL -> "$release while stationary"
            Movement.JUMP -> "jump and $release"
            Movement.RUN -> "$release while running"
            Movement.WALK -> "$release while walking"
            Movement.RUN_JUMP -> "run, jump and $release"
        }
        val strength = when (l.click) {
            Click.LEFT -> "to throw"
            Click.RIGHT -> "for a short lob"
            Click.BOTH -> "for a medium throw"
        }
        return "$hold, then $action $strength."
    }

    /** Console command for a practice server, only when the exact spot and angles are recorded. */
    fun setposCommand(l: Lineup): String? {
        val z = l.fromZ ?: return null
        val pitch = l.aim.pitch ?: return null
        val yaw = l.aim.yaw ?: return null
        return "setpos ${fmt(l.from.x)} ${fmt(l.from.y)} ${fmt(z)};setang ${fmt(pitch)} ${fmt(yaw)} 0"
    }

    /** Whole numbers bare, others to 2 decimals (no String.format, so this also runs on the web). */
    internal fun fmt(v: Double): String {
        if (v == kotlin.math.floor(v)) return v.toLong().toString()
        // Half-up like the old String.format; the epsilon absorbs binary error (160.025 is stored as 160.02499…).
        val cents = kotlin.math.floor(kotlin.math.abs(v) * 100 + 0.5 + 1e-7).toLong()
        return (if (v < 0) "-" else "") + "${cents / 100}." + (cents % 100).toString().padStart(2, '0')
    }
}
