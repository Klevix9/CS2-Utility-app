package app.cs2lineups.web

import app.cs2lineups.core.Execute
import app.cs2lineups.core.ExecutePlan
import app.cs2lineups.core.TeamPlan
import app.cs2lineups.core.ThrowTiming
import kotlinx.browser.window
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLSelectElement

/** Team screen (create/join, members, leader's call) and the prompt each player gets. Same flow as Android. */
object TeamViews {
    private var page: HTMLElement? = null
    private var body: HTMLElement? = null
    private var prompt: HTMLElement? = null
    private var tick: Int? = null
    private var pickedId: String? = null
    private var assignments: Map<String, String> = emptyMap()
    private var codeDraft = ""

    /** Wire the team state to the screens; call once at start-up. */
    fun install() {
        WebTeam.onChange = { render(); if (prompt != null) renderPrompt() }
        WebTeam.onNewCall = ::showCallIfHere
        WebTeam.start()
    }

    /** After a map loads: show a call that's waiting for this map. */
    fun mapLoaded() = showCallIfHere()

    private fun showCallIfHere() {
        val g = WebTeam.group ?: return
        if (!WebTeam.hasNewCall) return
        val mapId = g.mapId
        if (mapId != null && mapId != Actions.map.id) { Actions.switchMap(mapId); return }
        openPrompt()
    }

    fun open() {
        page = Views.sheet("page") {
            add("div", "bar") {
                button("←", "icon") { close() }
                add("h2", text = "Team")
            }
            body = add("div", "scroll team")
        }
        render()
    }

    private fun close() {
        if (page != null) { Views.closeTop(); page = null; body = null }
    }

    private fun render() {
        val b = body ?: return
        if (page?.isConnected != true) { page = null; body = null; return }
        b.clear()
        val g = WebTeam.group
        when {
            !WebTeam.enabled -> b.add("p", "muted", "Team play needs the online setup. This site has no server configured.")
            g == null -> joinOrCreate(b)
            else -> {
                b.add("div", "codebox") {
                    add("small", "kicker", "GROUP CODE")
                    add("div", "code", g.code)
                    add("div", "actions") {
                        button("Copy", "btn small") { copy(g.code, "Code copied") }
                        button("Share", "btn small") { share(g.code) }
                    }
                }
                b.add("h4", "section", "Players (${WebTeam.members.size}/${TeamPlan.MAX_MEMBERS})")
                for (m in WebTeam.members) b.add("div", "member") {
                    val tags = listOfNotNull("leader".takeIf { m.userId == g.leaderId }, "you".takeIf { m.userId == WebTeam.myId })
                    add("span", "grow", m.name + if (tags.isEmpty()) "" else "  ·  " + tags.joinToString(", "))
                    if (WebTeam.isLeader && m.userId != WebTeam.myId) button("Remove", "link") { WebTeam.kick(m.userId, ::toast) }
                }
                if (g.executeId != null) {
                    val name = Actions.map.executes.firstOrNull { it.id == g.executeId }?.name ?: g.executeId
                    b.add("h4", "section", "Current call: $name")
                    b.add("div", "actions") {
                        button("Show my job", "btn primary") { openPrompt() }
                        if (WebTeam.isLeader) {
                            button("Start timer", "btn") { WebTeam.startTimer(::toast) }
                            button("Clear call", "btn") { WebTeam.call(Actions.map.id, null, emptyMap(), ::toast) }
                        }
                    }
                }
                if (WebTeam.isLeader) callPicker(b)
                else if (g.executeId == null) {
                    val leader = WebTeam.members.firstOrNull { it.userId == g.leaderId }?.name ?: "the leader"
                    b.add("p", "muted", "Waiting for $leader to call an execute. Your job pops up here as soon as they do. Keep this page open.")
                }
                b.add("div", "actions") { button("Leave group", "btn") { WebTeam.leave(::toast) } }
            }
        }
    }

    private fun joinOrCreate(b: HTMLElement) {
        b.add("p", "muted", "Play as a team: one player creates a group and shares the code. When the leader calls an execute, everyone's screen shows where to go and what to throw.")
        val name = b.add("label", "label", "Your name").let {
            b.add("input", "field") { setAttribute("maxlength", "${TeamPlan.MAX_NAME}"); setAttribute("autocomplete", "nickname") } as HTMLInputElement
        }
        name.value = WebTeam.nickname
        name.addEventListener("input", { WebTeam.nickname = name.value })
        b.add("div", "actions") {
            button("Create a group", "btn primary") {
                if (TeamPlan.cleanName(WebTeam.nickname).isEmpty()) toast("Enter your name first") else WebTeam.create(::toast)
            }
        }
        b.add("h4", "section", "Or join one")
        val code = b.add("input", "field code-input") {
            setAttribute("placeholder", "Group code"); setAttribute("autocapitalize", "characters"); setAttribute("maxlength", "8")
        } as HTMLInputElement
        code.value = codeDraft
        code.addEventListener("input", { codeDraft = code.value.uppercase(); code.value = codeDraft })
        b.add("div", "actions") {
            button("Join", "btn primary") {
                val c = TeamPlan.normaliseCode(codeDraft)
                when {
                    TeamPlan.cleanName(WebTeam.nickname).isEmpty() -> toast("Enter your name first")
                    c == null -> toast("A code is 6 letters and numbers")
                    else -> WebTeam.join(c, ::toast)
                }
            }
        }
        if (WebTeam.busy) b.add("p", "muted", "Working…")
    }

    private fun callPicker(b: HTMLElement) {
        val executes = Actions.map.executes.filter { it.roles.size > 1 }
        b.add("h4", "section", "Call an execute on ${Actions.map.displayName}")
        if (executes.isEmpty()) { b.add("p", "muted", "No team executes for this map yet. Pick another map at the top."); return }
        for (e in executes) {
            b.button("${if (pickedId == e.id) "▴" else "▾"}  ${e.name} · ${e.side.label} · ${e.roles.size} roles", "item") {
                if (pickedId == e.id) pickedId = null else { pickedId = e.id; assignments = TeamPlan.autoAssign(e, WebTeam.members) }
                render()
            }
            if (pickedId == e.id) assignBox(b, e)
        }
    }

    private fun assignBox(b: HTMLElement, e: Execute) {
        b.add("div", "assign") {
            for (r in e.roles) add("div", "member") {
                add("span", "grow", r.name)
                val sel = add("select", "pick") as HTMLSelectElement
                for (m in WebTeam.members) sel.add("option", text = m.name) { setAttribute("value", m.userId) }
                sel.value = assignments[r.id] ?: ""
                sel.addEventListener("change", { assignments = assignments + (r.id to sel.value) })
            }
            add("div", "actions") {
                button("Send to team", "btn primary") {
                    WebTeam.call(Actions.map.id, e.id, assignments, ::toast) { toast("Sent ${e.name} to the team") }
                }
            }
        }
    }

    private fun openPrompt() {
        if (prompt?.isConnected == true) { renderPrompt(); return }
        prompt = Views.sheet("page") {
            add("div", "bar") {
                button("✕", "icon") { donePrompt() }
                add("h2", text = "Your job")
            }
            add("div", "scroll team prompt")
        }
        renderPrompt()
        tick?.let { window.clearInterval(it) }
        tick = window.setInterval({ updateTimer() }, 250)
    }

    private fun donePrompt() {
        WebTeam.markSeen()
        tick?.let { window.clearInterval(it) }; tick = null
        if (prompt?.isConnected == true) Views.closeTop()
        prompt = null
        render()
    }

    private fun renderPrompt() {
        val p = prompt ?: return
        if (!p.isConnected) { prompt = null; return }
        val s = p.querySelector(".scroll") as HTMLElement
        s.clear()
        val g = WebTeam.group ?: run { donePrompt(); return }
        val me = WebTeam.myId ?: return
        val task = TeamPlan.taskFor(g, Actions.map.executes, Actions.map.lineups + Actions.userLineups, me)
        val leader = WebTeam.members.firstOrNull { it.userId == g.leaderId }?.name ?: "Leader"
        s.add("small", "kicker", "${leader.uppercase()} CALLED")
        if (task == null) {
            s.add("h2", text = "An execute this version doesn't have")
            s.add("p", "muted", "Reload the page, or check you're on the same map as your leader.")
        } else {
            s.add("h2", text = task.execute.name)
            if (task.roles.isEmpty()) s.add("p", "big", "No utility for you this time. Play entry or hold your spot.")
            else {
                s.add("p", "big", "Your job: " + task.roles.joinToString(" + ") { it.name })
                task.roles.mapNotNull { it.startName }.distinct().takeIf { it.isNotEmpty() }?.let { s.add("p", text = "Go to: " + it.joinToString(", ")) }
            }
            for (r in task.execute.roles) {
                val who = WebTeam.members.firstOrNull { it.userId == g.assignments[r.id] }?.name ?: "nobody"
                s.add("div", "muted small", "${r.name}: $who")
            }
            if (task.timed.isNotEmpty()) {
                s.add("div", "timer") {
                    add("div", "go")
                    for (t in task.timed) add("div", "trow") {
                        setAttribute("data-id", t.lineup.id)
                        add("span", "dot") { style.background = t.lineup.grenade.color }
                        add("span", "grow", t.lineup.title)
                        add("span", "when")
                    }
                }
            }
            if (WebTeam.isLeader) s.add("div", "actions") {
                button(if (WebTeam.goAtMs == null) "Start team timer (GO in ${TeamPlan.GO_DELAY_SECONDS} s)" else "Restart team timer", "btn") { WebTeam.startTimer(::toast) }
            }
            if (task.roles.isNotEmpty()) s.add("div", "actions") {
                val all = Actions.map.lineups + Actions.userLineups
                for (r in task.roles) {
                    val label = if (task.roles.size > 1) "▶ Play ${r.name} step by step" else "▶ Play step by step"
                    button(label, "btn") {
                        ExecuteViews.player("${task.execute.name} · ${r.name}", ExecutePlan.buyPlan(task.execute, r, all), ExecutePlan.steps(r, all, Actions.map.radar))
                    }
                }
            }
            s.add("div", "actions") { button("Got it", "btn primary") { donePrompt() } }
            if (task.throws.isNotEmpty()) {
                s.add("h4", "section", "Your throws")
                task.throws.forEachIndexed { i, l ->
                    s.button("", "row") { donePrompt(); Actions.selectLineup(l) }.apply {
                        add("span", "num", "${i + 1}")
                        add("span", "dot") { style.background = l.grenade.color }
                        add("span", "grow") {
                            add("b", text = l.title)
                            add("span", "muted", "From ${l.fromName} · ${l.stance.label} · ${l.movement.label}")
                            if (l.aim.description.isNotBlank()) add("span", "muted aim", "Aim: ${l.aim.description}")
                        }
                    }
                }
            }
        }
        updateTimer()
    }

    private val buzzed = mutableSetOf<String>()

    private fun updateTimer() {
        val p = prompt ?: return
        val box = p.querySelector(".timer") as? HTMLElement ?: return
        val goAt = WebTeam.goAtMs
        box.hidden = goAt == null
        if (goAt == null) return
        val g = WebTeam.group ?: return
        val task = TeamPlan.taskFor(g, Actions.map.executes, Actions.map.lineups + Actions.userLineups, WebTeam.myId ?: return) ?: return
        val now = WebTeam.serverNowMs()
        val goIn = kotlin.math.ceil((goAt - now) / 1000).toInt()
        (box.querySelector(".go") as HTMLElement).textContent = if (goIn > 0) "GO in $goIn" else "GO!"
        for (t in task.timed) {
            val row = box.querySelector("[data-id=\"${t.lineup.id}\"]") as? HTMLElement ?: continue
            val timing = TeamPlan.timing(t, goAt.toLong(), now.toLong())
            row.classList.toggle("now", timing == ThrowTiming.Now)
            (row.querySelector(".when") as HTMLElement).textContent = when (timing) {
                is ThrowTiming.Wait -> "in ${timing.secondsLeft} s"
                ThrowTiming.Now -> "THROW NOW"
                ThrowTiming.Past -> "done"
                ThrowTiming.Untimed -> "when ready"
            }
            val key = "${g.callSeq}:${t.lineup.id}"
            if (timing == ThrowTiming.Now && buzzed.add(key)) WebTeam.buzz(400)
        }
    }

    private fun share(code: String) {
        val text = "Join my CS2 Utility team: open Team in the app and enter $code"
        val nav = window.navigator.asDynamic()
        if (nav.share != null) {
            val data: dynamic = js("({})")
            data.text = text
            nav.share(data).catch { }
        } else copy(text, "Invite copied")
    }
}
