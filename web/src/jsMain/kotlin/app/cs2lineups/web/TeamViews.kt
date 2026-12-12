package app.cs2lineups.web

import app.cs2lineups.core.CallRole
import app.cs2lineups.core.ExecutePlan
import app.cs2lineups.core.LayoutPhase
import app.cs2lineups.core.Playlist
import app.cs2lineups.core.Playlists
import app.cs2lineups.core.TeamCall
import app.cs2lineups.core.TeamGroup
import app.cs2lineups.core.TeamLayouts
import app.cs2lineups.core.TeamPlan
import kotlinx.browser.window
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement

/**
 * Team screen (create/join, members, leader's layout picker) and the layout panel every player gets:
 * pick a position, wait for Start, then the synced timer. Same flow as Android.
 */
object TeamViews {
    private var page: HTMLElement? = null
    private var body: HTMLElement? = null
    private var panel: HTMLElement? = null
    private var panelTitle: HTMLElement? = null
    private var panelBody: HTMLElement? = null
    private var tick: Int? = null
    private var codeDraft = ""

    // Leader's picker: the open execute id or "playlist:<id>", its edited offsets (executes only) and countdown.
    private var picked: String? = null
    private var execOffsets: Map<String, Double> = emptyMap()
    private var countdown = TeamLayouts.DEFAULT_COUNTDOWN

    // Panel state.
    private var showDetails = true
    private var shownPhase = ""
    private val attempts = mutableMapOf<String, Double>()
    private val armed = mutableSetOf<String>()
    private val beeped = mutableSetOf<String>()

    /** Wire the team state to the screens; call once at start-up. */
    fun install() {
        WebTeam.onChange = {
            render()
            syncTick()
            if (panel != null) renderPanel()
        }
        WebTeam.onNewCall = ::showCallIfHere
        WebTeam.start()
    }

    /** After a map loads: show a call that's waiting for this map. */
    fun mapLoaded() = showCallIfHere()

    private fun showCallIfHere() {
        val g = WebTeam.group ?: return
        if (!WebTeam.hasNewCall || g.plan == null) return
        val mapId = g.mapId
        if (mapId != null && mapId != Actions.map.id) { Actions.switchMap(mapId); return }
        openPanel()
    }

    fun open() {
        page = Views.sheet("page") {
            add("div", "bar") {
                button("←", "icon") { close() }
                add("h2", text = "Team")
            }
            body = add("div", "scroll team")
            unlocksSound()
        }
        render()
    }

    private fun close() {
        page?.let { Views.close(it) }
        page = null; body = null
    }

    /** iPhone Safari only allows sound that was set up inside a tap. */
    private fun HTMLElement.unlocksSound() {
        addEventListener("click", { Sound.unlock() })
        addEventListener("touchend", { Sound.unlock() })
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
                val plan = g.plan
                if (plan != null) {
                    b.add("h4", "section", "Current layout: ${plan.name}")
                    b.add("div", "actions") {
                        button("Show layout", "btn primary") { openPanel() }
                        if (WebTeam.isLeader) button("Cancel layout", "btn") { cancel() }
                    }
                } else if (g.executeId != null && WebTeam.isLeader) {
                    b.add("div", "actions") { button("Cancel layout", "btn") { cancel() } }
                }
                if (WebTeam.isLeader) callPicker(b)
                else if (plan == null) {
                    b.add("p", "muted", "Waiting for ${leaderName(g, "the leader")} to call a layout. It pops up here as soon as they do. Keep this page open.")
                }
                b.add("div", "actions") { button("Leave group", "btn") { WebTeam.leave(::toast) } }
            }
        }
    }

    private fun leaderName(g: TeamGroup, fallback: String) = WebTeam.members.firstOrNull { it.userId == g.leaderId }?.name ?: fallback

    private fun cancel() = WebTeam.call(Actions.map.id, null, emptyMap(), ::toast)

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

    // ---- leader's picker ----

    private fun callPicker(b: HTMLElement) {
        val all = Actions.everyLineup
        val executes = Actions.map.executes.filter { it.roles.size > 1 }
        val playlists = Store.playlists(Actions.map.id).filter { Playlists.resolve(it, all).isNotEmpty() }
        b.add("h4", "section", "Call a layout on ${Actions.map.displayName}")
        if (executes.isEmpty() && playlists.isEmpty()) {
            b.add("p", "muted", "No team executes or playlists for this map yet. Pick another map at the top, or make a playlist.")
            return
        }
        for (e in executes) {
            pickRow(b, e.id, "${e.name} · ${e.side.label} · ${e.roles.size} roles") { execOffsets = emptyMap() }
            if (picked == e.id) {
                val base = TeamLayouts.fromExecute(e, all, countdown)
                val call = base.copy(roles = base.roles.map { r -> r.copy(offset = execOffsets[r.id] ?: r.offset) })
                layoutBox(b, call) { r, v -> execOffsets = execOffsets + (r.id to v) }
            }
        }
        if (playlists.isNotEmpty()) b.add("h4", "section", "Your playlists")
        for (p in playlists) {
            val key = "playlist:${p.id}"
            val n = Playlists.resolve(p, all).size
            pickRow(b, key, "${p.name} · $n throw${if (n == 1) "" else "s"}") {}
            if (picked == key) layoutBox(b, TeamLayouts.fromPlaylist(p, all, countdown)) { r, v -> saveOffset(p, r, v) }
        }
    }

    private fun pickRow(b: HTMLElement, key: String, label: String, onOpen: () -> Unit) {
        b.button("${if (picked == key) "▴" else "▾"}  $label", "item") {
            if (picked == key) picked = null else { picked = key; countdown = TeamLayouts.DEFAULT_COUNTDOWN; onOpen() }
            render()
        }
    }

    /** A playlist keeps its timing: saved straight back, without zero entries. */
    private fun saveOffset(p: Playlist, r: CallRole, v: Double) {
        val replaced = r.lineups.firstOrNull()?.replaces
        val offsets = (p.offsets - setOfNotNull(replaced) + (r.id to v)).filterValues { it != 0.0 }
        PlaylistViews.save(p.copy(offsets = offsets))
    }

    /** Positions in order with a timing stepper each, the countdown, and Send. */
    private fun layoutBox(b: HTMLElement, call: TeamCall, setOffset: (CallRole, Double) -> Unit) {
        b.add("div", "assign") {
            if (call.roles.isEmpty()) add("p", "muted", "Nothing to throw in this one.")
            call.roles.forEachIndexed { i, r ->
                add("div", "member") {
                    r.lineups.firstOrNull()?.let { l -> add("span", "dot") { style.background = l.grenade.color } }
                    add("span", "grow", "${i + 1}. ${r.name}")
                }
                stepper(this, TeamLayouts.offsetLabel(r.offset)) { dir ->
                    setOffset(r, r.offset + dir * TeamLayouts.OFFSET_STEP); render()
                }
            }
            add("div", "member") { add("span", "grow", "Countdown: $countdown s") }
            stepper(this, null) { dir ->
                countdown = (countdown + dir).coerceIn(TeamLayouts.MIN_COUNTDOWN, TeamLayouts.MAX_COUNTDOWN); render()
            }
            add("div", "actions") {
                button("Send to team", "btn primary") {
                    if (call.roles.isEmpty()) { toast("Nothing to throw in this one"); return@button }
                    val send = call.copy(countdown = TeamLayouts.safeCountdown(call))
                    WebTeam.callLayout(Actions.map.id, send, ::toast) { picked = null; toast("Sent ${call.name} to the team"); render() }
                }
            }
        }
    }

    private fun stepper(p: HTMLElement, label: String?, onStep: (Int) -> Unit) {
        p.add("div", "stepper") {
            button("−", "btn small") { onStep(-1) }.setAttribute("aria-label", "Earlier")
            add("span", "grow", label ?: "")
            button("+", "btn small") { onStep(1) }.setAttribute("aria-label", "Later")
        }
    }

    // ---- layout panel ----

    private fun openPanel() {
        if (panel?.isConnected == true) { renderPanel(); return }
        shownPhase = ""
        panel = Views.sheet("page") {
            add("div", "bar") {
                button("✕", "icon") { hidePanel() }.setAttribute("aria-label", "Close")
                panelTitle = add("h2", "grow", "Layout")
            }
            panelBody = add("div", "scroll team layout")
            unlocksSound()
        }
        renderPanel()
        syncTick()
    }

    /** Closing by hand: it comes back on the next phase change. */
    private fun hidePanel() {
        WebTeam.markSeen()
        closePanel()
        render()
    }

    private fun closePanel() {
        panel?.let { Views.close(it) }
        panel = null; panelBody = null; panelTitle = null
    }

    /** The 200 ms clock: runs while a layout exists, panel open or not, so finish/end still happen. */
    private fun syncTick() {
        val want = WebTeam.group?.plan != null
        if (want && tick == null) tick = window.setInterval({ onTick() }, 200)
        if (!want) { tick?.let { window.clearInterval(it) }; tick = null }
    }

    /** True at most every few seconds per [key]: one call, retried if the server didn't act on it yet. */
    private fun due(key: String): Boolean {
        val now = WebTeam.serverNowMs()
        val last = attempts[key]
        if (last != null && now - last < RETRY_MS) return false
        attempts[key] = now
        return true
    }

    private fun phaseKey(ph: LayoutPhase) = when (ph) {
        is LayoutPhase.Claiming -> "claiming:${ph.over}"
        LayoutPhase.Ready -> "ready"
        is LayoutPhase.Running -> "running"
        LayoutPhase.None -> "none"
    }

    private fun onTick() {
        val g = WebTeam.group ?: run { syncTick(); return }
        val ph = WebTeam.phase()
        when (ph) {
            is LayoutPhase.Claiming -> if (ph.over && due("finish:${g.callSeq}")) WebTeam.finishClaims()
            is LayoutPhase.Running -> if (ph.over) { finishLayout(g); return }
            else -> {}
        }
        if (panel == null) return
        if (phaseKey(ph) != shownPhase) { renderPanel(); return }
        updatePanel(g, ph)
    }

    /** Last util is out: clear the layout, close everything and show the map. */
    private fun finishLayout(g: TeamGroup) {
        val first = "end:${g.callSeq}" !in attempts
        if (!due("end:${g.callSeq}")) return
        WebTeam.endLayout()
        if (!first) return
        WebTeam.markSeen()
        while (Views.closeTop()) { }
        panel = null; panelBody = null; panelTitle = null
        page = null; body = null
    }

    private fun renderPanel() {
        val p = panel ?: return
        if (!p.isConnected) { closePanel(); return }
        val s = panelBody ?: return
        val g = WebTeam.group
        val plan = g?.plan
        val ph = WebTeam.phase()
        if (g == null || plan == null || ph == LayoutPhase.None) { closePanel(); return }
        shownPhase = phaseKey(ph)
        panelTitle?.textContent = plan.name
        s.clear()
        val me = WebTeam.myId
        when (ph) {
            is LayoutPhase.Claiming -> {
                s.add("p", "big cd", if (ph.over) "Sharing out the rest…" else "Pick your position — ${ph.secondsLeft} s")
                s.add("p", "muted", "Tap one to claim it. Tap yours again to give it back.")
                plan.roles.forEachIndexed { i, r ->
                    val holder = TeamLayouts.holder(g, r, WebTeam.members)
                    val mine = holder != null && holder.userId == me
                    s.button("", if (mine) "row claim mine" else "row claim") {
                        when {
                            ph.over -> {}
                            mine -> WebTeam.claim(null, ::toast)
                            holder == null -> WebTeam.claim(r.id, ::toast)
                            else -> toast("${holder.name} has that one")
                        }
                    }.apply {
                        roleLabel(this, i, r)
                        when {
                            mine -> add("span", "who you", "you")
                            holder != null -> add("span", "who", holder.name)
                            else -> add("span", "btn small", "Claim")
                        }
                    }
                }
            }
            LayoutPhase.Ready -> {
                val mine = TeamLayouts.rolesOf(g, me)
                s.add("p", "big", if (mine.isEmpty()) "No util for you this time" else "Your position: " + mine.joinToString(" + ") { it.name })
                holders(s, g, plan)
                if (WebTeam.isLeader) s.button("Start", "btn primary start") { WebTeam.startLayout(::toast) }
                else s.add("p", "muted", "Waiting for ${leaderName(g, "the leader")} to start")
            }
            is LayoutPhase.Running -> {
                s.add("div", "ltimer") {
                    add("div", "lnum")
                    add("div", "lname")
                }
                val mine = TeamLayouts.rolesOf(g, me)
                if (mine.size > 1) for (r in mine) s.add("div", "trow") {
                    setAttribute("data-id", r.id)
                    r.lineups.firstOrNull()?.let { l -> add("span", "dot") { style.background = l.grenade.color } }
                    add("span", "grow", r.name)
                    add("span", "when")
                }
                if (mine.isEmpty()) s.add("p", "muted", "No util for you this time. Go with the team.")
                else {
                    s.button(if (showDetails) "Hide details" else "Show details", "link") { showDetails = !showDetails; renderPanel() }
                    if (showDetails) details(s, mine)
                }
                updatePanel(g, ph)
            }
            LayoutPhase.None -> {}
        }
        if (WebTeam.isLeader) s.add("div", "actions") { button("Cancel", "link") { cancel() } }
    }

    private fun roleLabel(row: HTMLElement, i: Int, r: CallRole) {
        r.lineups.firstOrNull()?.let { l -> row.add("span", "dot") { style.background = l.grenade.color } }
        row.add("span", "grow", "${i + 1}. ${r.name}")
    }

    private fun holders(s: HTMLElement, g: TeamGroup, plan: TeamCall) {
        plan.roles.forEachIndexed { i, r ->
            s.add("div", "member") {
                roleLabel(this, i, r)
                val h = TeamLayouts.holder(g, r, WebTeam.members)
                add("span", "who", when { h == null -> "nobody"; h.userId == WebTeam.myId -> "you"; else -> h.name })
            }
        }
    }

    /** My positions' throws with the usual instructions, plus the step-by-step player. */
    private fun details(s: HTMLElement, roles: List<CallRole>) {
        for (r in roles) {
            s.add("h4", "section", r.name)
            if (r.lineups.size > 1 || r.lineups.any { it.image != null }) s.button("▶ Play step by step", "btn") {
                ExecuteViews.player(r.name, null, ExecutePlan.steps(r.lineups, Actions.map.radar))
            }
            for (l in r.lineups) {
                s.add("div", "head xhead") {
                    add("span", "dot") { style.background = l.grenade.color }
                    add("small", "kicker", l.grenade.label.uppercase())
                }
                s.add("h2", text = l.title)
                s.add("p", "muted", "From ${l.fromName} to ${l.targetName}")
                CardViews.instructions(s, l)
            }
        }
    }

    /** Ticks the claim countdown and the running timer without rebuilding the panel. */
    private fun updatePanel(g: TeamGroup, ph: LayoutPhase) {
        val s = panelBody ?: return
        val plan = g.plan ?: return
        when (ph) {
            is LayoutPhase.Claiming -> if (!ph.over) (s.querySelector(".cd") as? HTMLElement)?.textContent = "Pick your position — ${ph.secondsLeft} s"
            is LayoutPhase.Running -> {
                val box = s.querySelector(".ltimer") as? HTMLElement ?: return
                val num = box.querySelector(".lnum") as HTMLElement
                val name = box.querySelector(".lname") as HTMLElement
                val now = WebTeam.serverNowMs().toLong()
                val mine = TeamLayouts.rolesOf(g, WebTeam.myId)
                if (mine.isEmpty()) {
                    val left = TeamLayouts.secondsLeft(ph.goAtMs, now)
                    num.textContent = if (left > 0) "$left" else "GO!"
                    name.textContent = "Team timer"
                    box.classList.toggle("now", left == 0)
                    return
                }
                val dues = mine.map { it to TeamLayouts.dueMs(plan, it, ph.goAtMs) }.sortedBy { it.second }
                for ((r, due) in dues) {
                    val left = TeamLayouts.secondsLeft(due, now)
                    val key = "${g.callSeq}:${r.id}"
                    if (left > 0) armed += key
                    else if (key in armed && beeped.add(key)) { Sound.beep(); Sound.vibrate(400) }
                    (s.querySelector("[data-id=\"${r.id}\"] .when") as? HTMLElement)?.textContent = if (left > 0) "in $left s" else "THROW!"
                }
                // "THROW!" stays up a moment before the next position's countdown takes over.
                val (cur, due) = dues.firstOrNull { now < it.second + THROW_SHOW_MS } ?: dues.last()
                val left = TeamLayouts.secondsLeft(due, now)
                num.textContent = if (left > 0) "$left" else "THROW!"
                name.textContent = cur.name
                box.classList.toggle("now", left == 0)
            }
            else -> {}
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

    private const val RETRY_MS = 3000.0
    private const val THROW_SHOW_MS = 1500L
}
