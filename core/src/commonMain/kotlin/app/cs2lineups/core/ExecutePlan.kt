package app.cs2lineups.core

/** What one player can carry in CS2: 1 smoke, 1 HE, 1 molotov/incendiary, 2 flashes, 4 grenades in total. */
object CarryLimit {
    const val TOTAL = 4

    fun of(g: Grenade): Int = if (g == Grenade.FLASH) 2 else 1
}

/** One screen of the step-through player: go to the spot, aim, throw. */
data class ExecStep(
    val kind: Kind,
    /** The throw this step belongs to. */
    val lineup: Lineup,
    /** 0-based throw number within the role. */
    val throwIndex: Int,
    val throwCount: Int,
    val title: String,
    val detail: String? = null,
    /** Seconds after GO for this throw, on the THROW step, when the execute sets one. */
    val at: Double? = null,
) {
    enum class Kind { POSITION, AIM, THROW }
}

/** What a player buys and hands over before the execute, plus what they still need from teammates. */
data class BuyPlan(
    /** Grenades to buy, in throw order, counted per type. */
    val buy: Map<Grenade, Int>,
    /** Drops this player gives: grenade and the role name it goes to. */
    val give: List<Pair<Grenade, String>>,
    /** Drops this player picks up: grenade and the role name it comes from. */
    val receive: List<Pair<Grenade, String>>,
    /** Grenades no role in the execute can spare (solo setups): ask any teammate. */
    val fromAnyTeammate: Map<Grenade, Int>,
) {
    val isEmpty: Boolean get() = buy.isEmpty() && give.isEmpty() && receive.isEmpty() && fromAnyTeammate.isEmpty()
}

object ExecutePlan {
    /** Grenades a list of throws uses, per type, in first-use order. */
    fun needs(throws: List<Lineup>): Map<Grenade, Int> {
        val out = LinkedHashMap<Grenade, Int>()
        for (t in throws) out[t.grenade] = (out[t.grenade] ?: 0) + 1
        return out
    }

    /** How many of each grenade the throws use beyond what one player can carry. */
    fun shortfall(throws: List<Lineup>): Map<Grenade, Int> =
        needs(throws).mapValues { (g, n) -> n - CarryLimit.of(g) }.filterValues { it > 0 }

    /**
     * Drops for every role: the execute's own [Role.drops] first, then app suggestions that cover each
     * role's shortfall from roles with that grenade to spare. Returns giver role id -> drops.
     * Whatever no role can spare is left out; [buyPlan] reports it as "from any teammate".
     */
    fun drops(e: Execute, all: List<Lineup>): Map<String, List<Drop>> {
        val throws = e.roles.associate { it.id to Executes.throwsOf(it, all) }
        val out = e.roles.associate { it.id to it.drops.toMutableList() }
        fun given(roleId: String, g: Grenade) = out.getValue(roleId).count { it.grenade == g }
        fun received(roleId: String, g: Grenade) = out.values.sumOf { d -> d.count { it.toRole == roleId && it.grenade == g } }

        for (r in e.roles) for ((g, missing) in shortfall(throws.getValue(r.id))) {
            var left = missing - received(r.id, g)
            for (giver in e.roles) {
                if (left <= 0) break
                if (giver.id == r.id) continue
                // Spread drops: a giver hands over only what it could otherwise carry of that type itself.
                val own = needs(throws.getValue(giver.id))[g] ?: 0
                while (left > 0 && own + given(giver.id, g) < CarryLimit.of(g)) {
                    out.getValue(giver.id) += Drop(g, r.id)
                    left--
                }
            }
        }
        return out
    }

    /** The buy card for one role of [e]. */
    fun buyPlan(e: Execute, role: Role, all: List<Lineup>): BuyPlan {
        val drops = drops(e, all)
        val names = e.roles.associate { it.id to it.name }
        val mine = Executes.throwsOf(role, all)
        val give = drops[role.id].orEmpty().map { it.grenade to (names[it.toRole] ?: it.toRole) }
        val receive = drops.flatMap { (giver, ds) -> ds.filter { it.toRole == role.id }.map { it.grenade to (names[giver] ?: giver) } }
        val buy = LinkedHashMap<Grenade, Int>()
        for ((g, n) in needs(mine)) buy[g] = minOf(n, CarryLimit.of(g))
        for ((g, _) in give) buy[g] = (buy[g] ?: 0) + 1
        val missing = shortfall(mine).mapValues { (g, n) -> n - receive.count { it.first == g } }.filterValues { it > 0 }
        return BuyPlan(buy, give, receive, missing)
    }

    /** Step-through screens for one role: for each throw, its spot (when it moves), the aim, then the throw. */
    fun steps(role: Role, all: List<Lineup>, radar: Radar? = null): List<ExecStep> {
        val byLineup = role.throws.associateBy { it.lineupId }
        val replacement = all.filter { it.replaces != null }.associateBy { it.replaces!! }
        val ats = role.throws.associate { (replacement[it.lineupId]?.id ?: it.lineupId) to it.at }
        return steps(Executes.throwsOf(role, all), radar) { l -> ats[l.id] ?: byLineup[l.id]?.at }
    }

    /** Step-through screens for a plain list of throws (a playlist played as a bundle). */
    fun steps(throws: List<Lineup>, radar: Radar? = null, at: (Lineup) -> Double? = { null }): List<ExecStep> {
        val out = mutableListOf<ExecStep>()
        val thrown = mutableMapOf<Grenade, Int>()
        throws.forEachIndexed { i, l ->
            val n = throws.size
            val lines = LineupSteps.of(l, radar)
            val prev = throws.getOrNull(i - 1)
            val sameSpot = prev != null && Playlists.sameSpot(l, listOf(prev)).isNotEmpty()
            val count = thrown[l.grenade] ?: 0
            val pickUp = if (count >= CarryLimit.of(l.grenade)) "Pick up the ${name(l.grenade)} your teammate dropped first." else null
            val position = lines[0]
            val detail = listOfNotNull(
                l.positionHint,
                if (sameSpot) "Same spot as the last throw." else null,
                pickUp,
                position.detail,
            ).joinToString("\n").ifBlank { null }
            out += ExecStep(ExecStep.Kind.POSITION, l, i, n, if (sameSpot) "Stay at ${l.fromName}" else position.title, detail)
            out += ExecStep(ExecStep.Kind.AIM, l, i, n, "${lines[1].title} and aim", lines[1].detail)
            val tip = lines.getOrNull(3)?.detail
            out += ExecStep(
                ExecStep.Kind.THROW, l, i, n,
                "${lines[2].title}: ${name(l.grenade)} to ${l.targetName}",
                listOfNotNull(lines[2].detail, tip).joinToString("\n").ifBlank { null },
                at(l),
            )
            thrown[l.grenade] = count + 1
        }
        return out
    }

    fun name(g: Grenade): String = when (g) {
        Grenade.SMOKE -> "smoke"
        Grenade.FLASH -> "flash"
        Grenade.HE -> "HE"
        Grenade.MOLOTOV -> "molotov"
    }
}
