package app.cs2lineups.web

import app.cs2lineups.core.BuyPlan
import app.cs2lineups.core.ExecStep
import app.cs2lineups.core.Execute
import app.cs2lineups.core.ExecutePlan
import app.cs2lineups.core.Executes
import app.cs2lineups.core.Grenade
import app.cs2lineups.core.Lineup
import kotlinx.browser.window
import org.w3c.dom.HTMLElement

/** Executes: pick one, pick a role, then step through it one screen at a time (Next or autoplay). */
object ExecuteViews {
    /** Seconds per screen in autoplay. */
    private const val AUTOPLAY_MS = 3000

    private val all: List<Lineup> get() = Actions.map.lineups + Actions.userLineups

    fun list() {
        Views.sheet("page") {
            add("div", "bar") {
                button("←", "icon") { Views.closeTop() }.setAttribute("aria-label", "Back")
                add("h2", text = "Executes")
            }
            add("div", "scroll") {
                val executes = Actions.map.executes
                if (executes.isEmpty()) add("p", "hint", "Executes are on Mirage for now.")
                for (e in executes) {
                    add("button", "row") {
                        setAttribute("type", "button")
                        add("span", "grow") {
                            add("b", text = e.name)
                            add("small", text = listOfNotNull(
                                "${e.side.label} side",
                                e.site?.let { "$it site" },
                                if (e.roles.size > 1) "${e.roles.size} players" else "Solo",
                                counts(ExecutePlan.needs(e.roles.flatMap { Executes.throwsOf(it, all) })),
                            ).joinToString(" · "))
                        }
                        addEventListener("click", { if (e.roles.size == 1) play(e, e.roles[0].id, under = 1) else roles(e) })
                    }
                }
            }
        }
    }

    private fun roles(e: Execute) {
        Views.sheet("page") {
            add("div", "bar") {
                button("←", "icon") { Views.closeTop() }.setAttribute("aria-label", "Back")
                add("h2", text = e.name)
            }
            add("div", "scroll") {
                add("p", "hint", "Pick your role")
                for (r in e.roles) add("button", "row") {
                    setAttribute("type", "button")
                    add("span", "grow") {
                        add("b", text = r.name)
                        add("small", text = listOfNotNull(r.startName?.let { "Start: $it" }, counts(ExecutePlan.needs(Executes.throwsOf(r, all))))
                            .joinToString(" · "))
                    }
                    addEventListener("click", { play(e, r.id, under = 2) })
                }
            }
        }
    }

    /** [under] = how many pickers sit below the player; Done closes them too, back to the map. */
    private fun play(e: Execute, roleId: String, under: Int) {
        val role = e.roles.first { it.id == roleId }
        val title = if (e.roles.size > 1) "${e.name} · ${role.name}" else e.name
        player(title, ExecutePlan.buyPlan(e, role, all), ExecutePlan.steps(role, all, Actions.map.radar)) {
            repeat(under) { Views.closeTop() }
        }
    }

    /** Full-screen step player: an optional buy card, then one step per screen. Back closes it. */
    fun player(title: String, buy: BuyPlan?, steps: List<ExecStep>, onDone: () -> Unit = {}) {
        val showBuy = buy != null && !buy.isEmpty
        val total = steps.size + if (showBuy) 1 else 0
        var index = 0
        var autoplay = false
        var timer: Int? = null
        lateinit var body: HTMLElement
        lateinit var bar: HTMLElement
        lateinit var auto: HTMLElement

        fun stop() { timer?.let { window.clearTimeout(it) }; timer = null }
        fun render() {
            stop()
            body.clear()
            val last = index >= total - 1
            auto.className = if (autoplay) "chip on" else "chip"
            bar.className = "autobar"
            bar.offsetWidth // restart the progress animation
            if (autoplay && !last) bar.className = "autobar run"
            bar.style.setProperty("--ms", "${AUTOPLAY_MS}ms")
            if (total == 0) body.add("p", "hint", "Nothing to throw here.")
            else if (showBuy && index == 0) buyCard(body, buy!!)
            else stepCard(body, steps[index - if (showBuy) 1 else 0])
            body.add("div", "xnav") {
                button("‹ Back", "btn") { autoplay = false; if (index > 0) { index--; render() } }
                    .apply { if (index == 0) setAttribute("disabled", "") }
                button(if (last) "Done" else "Next ›", "btn primary grow") {
                    autoplay = false
                    if (last) { stop(); Views.closeTop(); onDone() } else { index++; render() }
                }
            }
            if (autoplay) {
                if (last) { autoplay = false; auto.className = "chip" }
                else timer = window.setTimeout({ if (body.isConnected) { index++; render() } }, AUTOPLAY_MS)
            }
        }

        Views.sheet("page exec") {
            add("div", "bar") {
                button("←", "icon") { stop(); Views.closeTop() }.setAttribute("aria-label", "Back")
                add("h2", "grow", title)
                auto = button("Autoplay", "chip") { autoplay = !autoplay; render() }
            }
            bar = add("div", "autobar")
            body = add("div", "scroll")
        }
        render()
    }

    private fun buyCard(p: HTMLElement, b: BuyPlan) {
        p.add("small", "kicker", "BEFORE THE ROUND")
        p.add("h2", "xtitle", "Buy and drops")
        if (b.buy.isNotEmpty()) p.add("p", "xline", "Buy: " + counts(b.buy))
        for ((g, to) in b.give) p.add("p", "xline", "Drop 1 ${ExecutePlan.name(g)} to $to")
        for ((g, from) in b.receive) p.add("p", "xline", "Pick up 1 ${ExecutePlan.name(g)} from $from")
        for ((g, n) in b.fromAnyTeammate) p.add("p", "xline", "Ask a teammate to drop $n ${ExecutePlan.name(g)} at your spot")
    }

    private fun stepCard(p: HTMLElement, s: ExecStep) {
        val l = s.lineup
        p.add("div", "head xhead") {
            add("span", "dot") { style.background = l.grenade.color }
            add("small", "kicker", "THROW ${s.throwIndex + 1}/${s.throwCount} · ${s.kind.name}")
        }
        if (Store.cardLayout) { CardViews.step(p, s); return }
        p.add("h2", "xtitle", s.title)
        s.detail?.let { d ->
            d.split("\n").forEach { if (it.startsWith("setpos ")) p.add("small", text = "Practice server: $it") else p.add("p", "xline", it) }
        }
        when (s.kind) {
            ExecStep.Kind.POSITION -> p.add("p", "muted", "From ${l.fromName} to ${l.targetName}")
            ExecStep.Kind.AIM -> l.image?.let { Views.screenshot(p, it) }
            ExecStep.Kind.THROW -> s.at?.let { p.add("small", text = "At +${it.toInt()} s in team mode") }
        }
    }

    private fun counts(m: Map<Grenade, Int>): String =
        m.entries.joinToString(" · ") { (g, n) -> "$n ${ExecutePlan.name(g)}" }
}
