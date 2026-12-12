package app.cs2lineups.web

import app.cs2lineups.core.CallRole
import app.cs2lineups.core.Click
import app.cs2lineups.core.ExecutePlan
import app.cs2lineups.core.LayoutPhase
import app.cs2lineups.core.Level
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.LineupSteps
import app.cs2lineups.core.Playlist
import app.cs2lineups.core.Playlists
import app.cs2lineups.core.TeamCall
import app.cs2lineups.core.TeamGroup
import app.cs2lineups.core.TeamLayouts
import app.cs2lineups.core.TeamMember
import app.cs2lineups.core.TeamPlan
import kotlinx.browser.window
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import kotlin.js.Date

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
    private var panelPhase: HTMLElement? = null
    private var panelCancel: HTMLElement? = null
    private var tick: Int? = null
    private var codeDraft = ""

    // Leader's picker: the open execute id or "playlist:<id>", its edited offsets (executes only) and countdown.
    private var picked: String? = null
    private var execOffsets: Map<String, Double> = emptyMap()
    private var countdown = TeamLayouts.DEFAULT_COUNTDOWN

    // Panel state.
    private var showDetails = true
    /** Leader's choice for the next Start: each player on their own countdown, or one shared timer. */
    private var staggered = true
    /** Throw the player flipped to in the details (null = follow the next one due), per call. */
    private var detPick: Int? = null
    private var detSeq = -1
    private var shownDet = 0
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
        window.addEventListener("resize", { if (panel != null) fit() })
    }

    /** After a map loads: show a call that's waiting for this map. */
    fun mapLoaded() {
        if (window.location.hash.startsWith("#team-demo")) demo(window.location.hash.substringAfter("=", "running"))
        else showCallIfHere()
    }

    /**
     * Debug only (#team-demo=claiming|ready|running, optionally with -member, -together, -ten, -solo, -throw):
     * the panel with a made-up group from this map's lineups. Nothing is sent anywhere useful.
     */
    private fun demo(kind: String) {
        val all = Actions.everyLineup.filter { !it.placeholder }.ifEmpty { Actions.everyLineup }
        val ex = Actions.map.executes.filter { it.roles.size > 1 }.maxByOrNull { it.roles.size }
        val base = if ("ten" in kind || ex == null) TeamCall("Demo layout with a long name for the header", "demo",
            all.take(10).map { CallRole(it.id, it.title, listOf(it)) })
        else TeamLayouts.fromExecute(ex, all)
        val roles = base.roles.mapIndexed { i, r ->
            r.copy(offset = -0.5 * (i % 3), lineups = r.lineups.mapIndexed { j, l -> if (i == 0 && j == 0) l.copy(image = "user:demo.img") else l })
        }
        val plan = base.copy(roles = roles, staggered = "together" !in kind)
        val me = "demo-me"
        val members = listOf(TeamMember(me, "You"), TeamMember("demo-2", "Alexander the Great"), TeamMember("demo-3", "Bo"))
        val assignments = if ("solo" in kind) mapOf(roles[0].id to me)
            else roles.mapIndexed { i, r -> r.id to when { i < 2 -> me; i % 2 == 0 -> "demo-2"; else -> "demo-3" } }.toMap()
        val now = WebTeam.serverNowMs()
        fun iso(ms: Double) = Date(ms).toISOString()
        val phase = kind.substringBefore("-")
        val g = TeamGroup(
            id = "demo", code = "DEMO42", leaderId = if ("member" in kind) "demo-2" else me, mapId = Actions.map.id,
            assignments = if (phase == "claiming") assignments.filterKeys { it == roles[0].id || it == roles.getOrNull(3)?.id } else assignments,
            callSeq = 1, plan = plan, phase = phase,
            claimUntil = iso(now + TeamLayouts.CLAIM_SECONDS * 1000), goAt = if (phase == "running") iso(now + if ("throw" in kind) 200.0 else 12_000.0) else null,
        )
        WebTeam.demo(g, members, me)
        openPanel()
    }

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
                iconButton(Icons.BACK, "Back") { close() }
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
    // Full-screen and never scrolls: header, timer, then content that shrinks to fit (rows get
    // shorter, the aim image scales down). Two columns on wide or landscape screens.

    private fun openPanel() {
        if (panel?.isConnected == true) { renderPanel(); return }
        shownPhase = ""
        panel = Views.sheet("page lpanel") {
            add("div", "lphead") {
                iconButton(Icons.CLOSE, "Close") { hidePanel() }
                panelTitle = add("h2", "grow ell", "Layout")
                panelPhase = add("span", "lphase")
                panelCancel = add("span", "lpcancel")
            }
            panelBody = add("div", "lpbody")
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
        panel = null; panelBody = null; panelTitle = null; panelPhase = null; panelCancel = null
    }

    /** The 100 ms clock: runs while a layout exists, panel open or not, so finish/end still happen. */
    private fun syncTick() {
        val want = WebTeam.group?.plan != null
        if (want && tick == null) tick = window.setInterval({ onTick() }, TICK_MS)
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
        panel = null; panelBody = null; panelTitle = null; panelPhase = null; panelCancel = null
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
        if (detSeq != g.callSeq) { detSeq = g.callSeq; detPick = null }
        shownPhase = phaseKey(ph)
        panelTitle?.textContent = plan.name
        panelPhase?.textContent = when (ph) { is LayoutPhase.Claiming -> "Picking"; LayoutPhase.Ready -> "Ready"; else -> "Live" }
        panelCancel?.let { c ->
            c.clear()
            if (WebTeam.isLeader) c.button("Cancel", "link") { cancel() }
        }
        s.clear()
        val left = s.add("div", "lpcol lpleft")
        val right = s.add("div", "lpcol lpright")
        val me = WebTeam.myId
        val mine = TeamLayouts.rolesOf(g, me)
        var nodet = false
        when (ph) {
            is LayoutPhase.Claiming -> {
                timerBox(left, if (ph.over) "…" else "${ph.secondsLeft}", if (ph.over) "Sharing out the rest…" else "Pick your position")
                left.add("p", "lhint ell", "Tap one to claim it. Tap yours again to give it back.")
                val rows = right.add("div", "lrows")
                plan.roles.forEachIndexed { i, r ->
                    val holder = TeamLayouts.holder(g, r, WebTeam.members)
                    val held = holder != null && holder.userId == me
                    rows.button("", if (held) "lrow claim mine" else "lrow claim") {
                        when {
                            ph.over -> {}
                            held -> WebTeam.claim(null, ::toast)
                            holder == null -> WebTeam.claim(r.id, ::toast)
                            else -> toast("${holder.name} has that one")
                        }
                    }.apply {
                        roleLabel(this, i, r)
                        when {
                            held -> add("span", "who you", "you")
                            holder != null -> add("span", "who ell", holder.name)
                            else -> add("span", "take", "Claim")
                        }
                    }
                }
            }
            LayoutPhase.Ready -> {
                left.add("p", "lmine", if (mine.isEmpty()) "No util for you this time" else "Your position: " + mine.joinToString(" + ") { it.name })
                holders(left, g, plan)
                if (WebTeam.isLeader) {
                    left.add("label", "toggle lstag") {
                        add("span", "grow") {
                            add("span", "ell", "Staggered timers")
                            add("small", "ell", if (staggered) "Each player counts down to their own throw." else "One timer, everyone throws together.")
                        }
                        val box = add("input") { setAttribute("type", "checkbox"); setAttribute("role", "switch") } as HTMLInputElement
                        box.checked = staggered
                        box.addEventListener("change", { staggered = box.checked; renderPanel() })
                    }
                    left.button("Start", "btn primary start") { WebTeam.startLayout(staggered, ::toast) }
                } else left.add("p", "lhint ell", "Waiting for ${leaderName(g, "the leader")} to start")
                if (mine.isNotEmpty()) details(right, g, null)
            }
            is LayoutPhase.Running -> {
                timerBox(left, "", "")
                if (mine.size > 1 && plan.staggered) for (r in mine) left.add("div", "trow") {
                    setAttribute("data-id", r.id)
                    r.lineups.firstOrNull()?.let { l -> add("span", "dot") { style.background = l.grenade.color } }
                    add("span", "grow ell", r.name)
                    add("span", "when")
                }
                if (mine.isEmpty()) left.add("p", "lhint", "No util for you this time. Go with the team.")
                else {
                    left.button(if (showDetails) "Hide details" else "Show details", "link ldtoggle") { showDetails = !showDetails; renderPanel() }
                    if (showDetails) details(right, g, ph) else nodet = true
                }
            }
            LayoutPhase.None -> {}
        }
        s.classList.toggle("split", right.firstChild != null)
        if (right.firstChild == null) right.remove()
        s.classList.toggle("nodet", nodet || (ph is LayoutPhase.Running && mine.isEmpty()))
        s.classList.toggle("noimg", s.querySelector(".ldet") != null && s.querySelector(".ldimg") == null)
        updatePanel(g, ph)
        fit()
    }

    private fun timerBox(p: HTMLElement, num: String, name: String) {
        p.add("div", "ltimer") {
            add("div", "lnum", num)
            add("div", "lname ell", name)
        }
    }

    private fun roleLabel(row: HTMLElement, i: Int, r: CallRole) {
        r.lineups.firstOrNull()?.let { l -> row.add("span", "dot") { style.background = l.grenade.color } }
        row.add("span", "grow ell", "${i + 1}. ${r.name}")
    }

    private fun holders(p: HTMLElement, g: TeamGroup, plan: TeamCall) {
        val rows = p.add("div", "lrows")
        plan.roles.forEachIndexed { i, r ->
            rows.add("div", "lrow") {
                roleLabel(this, i, r)
                val h = TeamLayouts.holder(g, r, WebTeam.members)
                add("span", if (h?.userId == WebTeam.myId) "who you" else "who ell", when { h == null -> "nobody"; h.userId == WebTeam.myId -> "you"; else -> h.name })
            }
        }
    }

    /** Every throw I hold, in layout order, with its position. */
    private fun myThrows(g: TeamGroup): List<Pair<CallRole, Lineup>> =
        TeamLayouts.rolesOf(g, WebTeam.myId).flatMap { r -> r.lineups.map { r to it } }

    /** Which throw to show when the player hasn't picked one: the first of the position due next. */
    private fun autoThrow(g: TeamGroup, ph: LayoutPhase.Running?): Int {
        val plan = g.plan ?: return 0
        val throws = myThrows(g)
        if (ph == null || !plan.staggered) return 0
        val now = WebTeam.serverNowMs().toLong()
        val next = throws.map { it.first }.distinct().map { it to TeamLayouts.dueMs(plan, it, ph.goAtMs) }
            .sortedBy { it.second }.firstOrNull { now < it.second + THROW_SHOW_MS }?.first ?: return 0
        return throws.indexOfFirst { it.first.id == next.id }.coerceAtLeast(0)
    }

    /**
     * One of my throws, compact and without scrolling: spot, aim, technique chips, and the aim
     * image, which is what shrinks to fit. Several throws: one at a time with 1/2 ‹ › controls.
     */
    private fun details(p: HTMLElement, g: TeamGroup, ph: LayoutPhase.Running?) {
        val throws = myThrows(g)
        if (throws.isEmpty()) return
        val i = (detPick ?: autoThrow(g, ph)).coerceIn(0, throws.size - 1)
        shownDet = i
        val (role, l) = throws[i]
        p.add("div", "ldet") {
            add("div", "ldtop") {
                add("span", "dot") { style.background = l.grenade.color }
                add("span", "grow ell kicker", "${l.grenade.label.uppercase()} · ${role.name}")
                if (throws.size > 1) {
                    button("‹", "btn small") { detPick = (i - 1 + throws.size) % throws.size; renderPanel() }.setAttribute("aria-label", "Previous throw")
                    add("span", "ldn", "${i + 1}/${throws.size}")
                    button("›", "btn small") { detPick = (i + 1) % throws.size; renderPanel() }.setAttribute("aria-label", "Next throw")
                }
                button("Step by step", "link small") {
                    ExecuteViews.player(role.name, null, ExecutePlan.steps(listOf(l), Actions.map.radar))
                }
            }
            val instructions = LineupSteps.of(l, Actions.map.radar)
            add("b", "ldspot ell", instructions[0].title)
            instructions[0].detail?.let { add("p", "ldhint clamp2", it) }
            add("p", "ldaim clamp3", "${instructions[1].title}: ${instructions[1].detail.orEmpty()}")
            add("div", "ldchips") {
                for (c in listOf(l.stance.label, l.movement.label, l.click.short)) add("span", "lchip", c)
            }
            instructions[2].detail?.let { add("p", "ldhint", it) }
            l.image?.let { path -> add("div", "ldimg") { Views.screenshot(this, path) } }
        }
    }

    private val Click.short get() = when (this) { Click.LEFT -> "Left click"; Click.RIGHT -> "Right click"; Click.BOTH -> "Left + right" }

    /** Shrinks the rows to the space they have, so ten positions fit without scrolling. */
    private fun fit() {
        val s = panelBody ?: return
        val lists = s.querySelectorAll(".lrows")
        for (k in 0 until lists.length) {
            val list = lists.item(k) as HTMLElement
            val n = list.childElementCount.coerceAtLeast(1)
            val rowH = minOf(ROW_MAX_PX, list.clientHeight.toDouble() / n)
            list.style.setProperty("--rf", "${(rowH * 0.42).coerceIn(11.0, 17.0)}px")
        }
        (s.querySelector(".ltimer") as? HTMLElement)?.let(::fitTimer)
    }

    /** Timer digits as big as the box allows, by height and by width. */
    private fun fitTimer(box: HTMLElement) {
        val num = box.querySelector(".lnum") as? HTMLElement ?: return
        val name = box.querySelector(".lname") as? HTMLElement
        num.style.fontSize = "100px"
        val textW = num.offsetWidth.coerceAtLeast(1)
        val h = box.clientHeight - (name?.offsetHeight ?: 0) - 16
        val w = box.clientWidth - 28
        val size = minOf(h * 0.95, w * 100.0 / textW, 260.0).coerceAtLeast(20.0)
        num.style.fontSize = "${size.toInt()}px"
    }

    /** Ticks the claim countdown and the running timer without rebuilding the panel. */
    private fun updatePanel(g: TeamGroup, ph: LayoutPhase) {
        val s = panelBody ?: return
        val plan = g.plan ?: return
        val box = s.querySelector(".ltimer") as? HTMLElement
        val num = box?.querySelector(".lnum") as? HTMLElement
        val name = box?.querySelector(".lname") as? HTMLElement
        fun show(n: String, label: String, now: Boolean) {
            if (box == null || num == null || name == null) return
            val resize = num.textContent?.length != n.length
            num.textContent = n
            name.textContent = label
            box.classList.toggle("now", now)
            if (resize) fitTimer(box)
        }
        when (ph) {
            is LayoutPhase.Claiming -> if (!ph.over) show("${ph.secondsLeft}", "Pick your position", false)
            is LayoutPhase.Running -> {
                val now = WebTeam.serverNowMs().toLong()
                val mine = TeamLayouts.rolesOf(g, WebTeam.myId)
                if (mine.isEmpty()) {
                    val left = TeamLayouts.secondsLeft(ph.goAtMs, now)
                    show(if (left > 0) "$left" else "GO!", if (plan.staggered) "Team timer" else "Everyone throws together", left == 0)
                    return
                }
                val dues = mine.map { it to TeamLayouts.dueMs(plan, it, ph.goAtMs) }.sortedBy { it.second }
                var fire = false
                for ((r, due) in dues) {
                    val left = TeamLayouts.secondsLeft(due, now)
                    val key = "${g.callSeq}:${r.id}"
                    if (left > 0) armed += key
                    else if (key in armed && beeped.add(key)) fire = true
                    (s.querySelector("[data-id=\"${r.id}\"] .when") as? HTMLElement)?.textContent = if (left > 0) "in $left s" else "THROW!"
                }
                if (fire) { Sound.beep(); Sound.vibrate(400) }
                if (!plan.staggered) {
                    val left = TeamLayouts.secondsLeft(ph.goAtMs, now)
                    show(if (left > 0) "$left" else "THROW!", "Everyone throws together", left == 0)
                    return
                }
                // "THROW!" stays up a moment before the next position's countdown takes over.
                val (cur, due) = dues.firstOrNull { now < it.second + THROW_SHOW_MS } ?: dues.last()
                val left = TeamLayouts.secondsLeft(due, now)
                show(if (left > 0) "$left" else "THROW!", cur.name, left == 0)
                // The details follow the next throw unless the player picked one.
                if (detPick == null && showDetails && s.querySelector(".ldet") != null && autoThrow(g, ph) != shownDet) renderPanel()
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
    private const val TICK_MS = 100
    private const val ROW_MAX_PX = 48.0
}
