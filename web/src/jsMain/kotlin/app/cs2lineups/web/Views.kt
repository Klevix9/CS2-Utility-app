package app.cs2lineups.web

import app.cs2lineups.core.Aim
import app.cs2lineups.core.Click
import app.cs2lineups.core.ExecutePlan
import app.cs2lineups.core.Getpos
import app.cs2lineups.core.Grenade
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.LineupSteps
import app.cs2lineups.core.Movement
import app.cs2lineups.core.PracticeConfig
import app.cs2lineups.core.Side
import app.cs2lineups.core.Stance
import app.cs2lineups.core.UiMode
import app.cs2lineups.core.Targets
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLTextAreaElement
import org.w3c.dom.get
import org.w3c.dom.set
import org.w3c.dom.url.URL
import org.w3c.files.File
import org.w3c.files.get

/** Side panel contents and full-screen sheets (menu, settings, lineup form). */
object Views {
    private val sheets = mutableListOf<HTMLElement>()

    /** Closes the top sheet; false when none is open. */
    fun closeTop(): Boolean {
        val s = sheets.removeLastOrNull() ?: return false
        s.remove()
        return true
    }

    /** Closes [s] wherever it sits in the stack. */
    internal fun close(s: HTMLElement) { sheets.remove(s); s.remove() }

    internal fun sheet(cls: String, block: HTMLElement.() -> Unit): HTMLElement {
        val s = el("div", "sheet $cls", block = block)
        document.body!!.appendChild(s)
        sheets += s
        return s
    }

    // ---- side panel ----

    /** Landing spots for the current filters. [hint] off when the caller already explains what to tap. */
    fun targetList(p: HTMLElement, hint: Boolean = true) {
        val g = Actions.grenades.singleOrNull()?.label?.lowercase() ?: "grenade"
        val targets = Actions.targets
        val me = Actions.me
        if (targets.isEmpty()) {
            p.add("p", "hint", if (!Actions.filterIsDefault) "No $g lineups match your search or filters." else "No $g lineups yet. Open the menu and tap Add lineup to record one.")
            return
        }
        if (hint) p.add("p", "hint", if (me == null) "Tap the map where you are to see throws near you, or tap a landing spot."
            else "Faded icons can't be reached from near you. Tap an icon to see where to throw from.")
        val rows = targets.map { t -> t to me?.let { m -> t.lineups.minOf { it.from.distanceTo(m) } } }.sortedBy { it.second ?: 0.0 }
        for ((t, d) in rows) {
            val reachable = me == null || Targets.reachable(t, me)
            p.add("button", if (reachable) "row" else "row faded") {
                setAttribute("type", "button")
                add("span", "dot") { style.background = t.grenade.color }
                add("span", "grow") {
                    add("b", text = t.name)
                    add("small", text = "${t.lineups.size} throw spot${if (t.lineups.size == 1) "" else "s"}")
                }
                if (d != null) add("small", text = "nearest ${d.toInt()} u")
                addEventListener("click", { Actions.selectTarget(t) })
            }
        }
    }

    /** Opens the step-by-step player for one lineup. */
    fun walkthrough(l: Lineup) = ExecuteViews.player(l.title, null, ExecutePlan.steps(listOf(l), Actions.map.radar))

    /** A lineup: header, primary actions, instructions, then (own lineups only) edit / delete at the bottom. */
    fun detail(p: HTMLElement, l: Lineup) {
        val fav = l.id in Actions.favourites
        p.add("div", "detail") {
            add("div", "head") {
                add("span", "dot") { style.background = l.grenade.color }
                add("span", "kicker grow", "${l.grenade.label.uppercase()} · ${l.side.label} SIDE")
                iconButton(if (fav) Icons.STAR else Icons.STAR_BORDER, if (fav) "Remove from favourites" else "Add to favourites",
                    if (fav) "icon star on" else "icon star") { Actions.toggleFavourite(l.id) }
                iconButton(Icons.CLOSE, "Close") { Actions.selectLineup(null) }
            }
            add("h2", text = l.title)
            add("p", "muted", "From ${l.fromName} to ${l.targetName}")
            if (l.placeholder) add("p", "warnbox", "Not recorded yet. The spot is approximate and there's no aim point. On a practice server, stand here, aim, and tap Record this lineup.")
            add("div", "actions") {
                if (l.placeholder) {
                    button("Record this lineup", "btn primary", Icons.RECORD) { Actions.record(l) }
                    button("Walkthrough", "btn", Icons.PLAY) { walkthrough(l) }
                } else {
                    button("Walkthrough", "btn primary", Icons.PLAY) { walkthrough(l) }
                }
                PlaylistViews.button(this, l)
            }
            CardViews.switch(this) { Actions.refresh() }
            CardViews.instructions(this, l)
            if (Actions.isMine(l)) add("div", "manage") {
                add("h4", "section", "Your lineup")
                add("div", "actions") {
                    button("Edit", "btn", Icons.EDIT) { Actions.edit(l) }
                    lateinit var del: HTMLElement
                    del = button("Delete", "btn danger-outline", Icons.DELETE) {
                        if (del.dataset["armed"] == "1") Actions.delete(l)
                        else { del.dataset["armed"] = "1"; del.lastChild?.textContent = "Really delete?"; del.className = "btn danger" }
                    }
                }
            }
        }
    }

    /** The default layout: aim screenshot, then numbered steps. */
    fun steps(p: HTMLElement, l: Lineup) {
        l.image?.let { path -> screenshot(p, path) }
        LineupSteps.of(l, Actions.map.radar).forEachIndexed { i, step ->
            p.add("div", "step") {
                add("span", "n", "${i + 1}")
                add("div", "grow") {
                    add("b", text = step.title)
                    step.detail?.let { add("p", "muted", it) }
                }
            }
        }
        practiceDetails(p, l)
    }

    /** Optional practice coordinates and provenance, outside the numbered instructions. */
    internal fun practiceDetails(p: HTMLElement, l: Lineup) {
        val command = LineupSteps.setposCommand(l)
        val notes = LineupSteps.practiceNotes(l)
        if (command == null && notes == null) return
        p.add("details", "practice-details") {
            add("summary", text = "Practice details")
            notes?.let { add("p", "muted", it) }
            command?.let { cmd ->
                add("code", "cmdline", cmd)
                button("Copy practice command", "link", Icons.COPY) { copy(cmd, "Command copied") }
            }
        }
    }

    internal fun screenshot(parent: HTMLElement, path: String) {
        val img = parent.add("img", "shot") { setAttribute("alt", "Aim point") }
        Store.loadImage(path).then { blob -> if (blob != null) img.setAttribute("src", URL.createObjectURL(blob)) else img.remove() }
    }

    // ---- sheets ----

    private fun HTMLElement.item(icon: String, text: String, onClick: () -> Unit) = button(text, "item", icon, onClick)

    /** Simple / Advanced choice as two segments. */
    private fun HTMLElement.modeSwitch(onChange: () -> Unit) = add("div", "seg") {
        setAttribute("role", "group"); setAttribute("aria-label", "Interface mode")
        for (m in UiMode.entries) button(m.label, if (Actions.uiMode == m) "on" else "") {
            if (Actions.uiMode != m) { Actions.setUiMode(m); onChange() }
        }.setAttribute("aria-pressed", (Actions.uiMode == m).toString())
    }

    fun drawer() {
        sheet("drawer") {
            addEventListener("click", { e -> if (e.target == this) closeTop() })
            add("nav") {
                add("h4", text = "Play & Build")
                add("div", "item moderow") {
                    appendChild(Icons.svg(Icons.TUNE, 18))
                    add("span", "grow", "Mode")
                    modeSwitch { closeTop(); drawer() }
                }
                item(Icons.PLAYLIST, "Playlists") { closeTop(); PlaylistViews.list() }
                item(Icons.BOLT, "Executes") { closeTop(); ExecuteViews.list() }
                item(Icons.ADD, "Add lineup") { closeTop(); Actions.startAdd() }
                if (WebTeam.enabled) {
                    add("hr")
                    add("h4", text = "Team")
                    item(Icons.GROUP, WebTeam.group?.let { "Team group (${it.code})" } ?: "Create or join a team…") { closeTop(); TeamViews.open() }
                }
                add("hr")
                add("h4", text = "Share & Backup")
                val input = add("input") {
                    setAttribute("type", "file"); setAttribute("accept", ".json,application/json,text/plain"); hidden = true
                } as HTMLInputElement
                input.addEventListener("change", { input.files?.get(0)?.let { f: File -> closeTop(); Actions.import(f) } })
                item(Icons.DOWNLOAD, "Import lineups…") { input.click() }
                item(Icons.UPLOAD, "Export my lineups…") { closeTop(); Actions.export() }
                if (WebAccount.enabled) {
                    item(Icons.ACCOUNT, WebAccount.email?.let { "Signed in: $it" } ?: "Sign in to sync…") { closeTop(); AccountViews.open() }
                }
                add("hr")
                item(Icons.SETTINGS, "Settings") { closeTop(); settings() }
            }
        }
    }

    fun settings() {
        sheet("page") {
            add("div", "bar") {
                iconButton(Icons.BACK, "Back") { closeTop() }
                add("h2", text = "Settings")
            }
            add("div", "scroll") {
                fun section(t: String) = add("h4", "section", t)
                fun rerender() { closeTop(); settings() }

                section("Interface mode")
                add("div", "modecard") {
                    modeSwitch { rerender() }
                    add("p", "muted", "Simple: the common, forgiving lineups across the map, followed one cue at a time.")
                    add("p", "muted", "Advanced: every lineup, with throw lines on the map and compact cue cards.")
                }

                section("When the app opens")
                add("p", "label", "Show this grenade")
                chips(Grenade.entries, { it == Store.defaultGrenade }, { it.label }, { it.color }) { Store.defaultGrenade = it; rerender() }
                add("p", "label", "Show this side")
                chips(listOf<Side?>(null, Side.T, Side.CT), { it == Store.defaultSide }, { it?.label ?: "Both sides" }) { Store.defaultSide = it; rerender() }

                section("Display")
                toggle(this, "Keep screen on", "Stops the phone sleeping while it sits next to your PC.", Store.keepScreenOn) {
                    Store.keepScreenOn = it; Actions.settingsChanged()
                }
                toggle(this, "Card view for instructions", "Shows each lineup as three panels: where to stand, where to aim, how to throw.", Store.cardLayout) {
                    Store.cardLayout = it; Actions.refresh()
                }
                toggle(this, "Show unrecorded lineups", "Advanced mode only: lineups with an approximate spot and no aim screenshot yet. Hidden in Simple mode.", Store.showUnrecorded) {
                    Store.showUnrecorded = it; Actions.settingsChanged()
                }

                section("Practice server")
                add("p", "muted", "Paste these into the CS2 console on a local server to practise lineups.")
                button("Copy all commands", "btn primary", Icons.COPY) { copy(PracticeConfig.script(), "Practice commands copied") }
                add("details", "cmds") {
                    add("summary", text = "Show the ${PracticeConfig.commands.size} commands")
                    for ((cmd, what) in PracticeConfig.commands) add("div", "cmd") { add("code", text = cmd); add("small", text = what) }
                }

                section("About")
                val email = WebAccount.email
                add("p", "muted", when {
                    email != null -> "CS2 Utility for the web. Signed in as $email: your lineups, favourites and screenshots sync with your account. Playlists stay in this browser."
                    WebAccount.enabled -> "CS2 Utility for the web. Everything you add is stored only in this browser until you sign in (menu → Sign in to sync). " +
                        "Add it to your Home Screen so the browser keeps it."
                    else -> "CS2 Utility for the web. Everything you add is stored only in this browser. Add it to your Home Screen so the browser keeps it."
                })
            }
        }
    }

    private fun toggle(parent: HTMLElement, title: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) {
        parent.add("label", "toggle") {
            add("span", "grow") { add("span", text = title); add("small", text = detail) }
            val box = add("input") { setAttribute("type", "checkbox"); setAttribute("role", "switch") } as HTMLInputElement
            box.checked = on
            box.addEventListener("change", { onChange(box.checked) })
        }
    }

    /** Add / edit form; mirrors the Android LineupForm, including getpos paste. */
    fun form(initial: Lineup, onSave: (Lineup) -> Unit, onCancel: () -> Unit) {
        var grenade = initial.grenade
        var side = initial.side
        var stance = initial.stance
        var movement = initial.movement
        var click = initial.click
        var image = initial.image
        sheet("page") {
            add("div", "bar") {
                iconButton(Icons.CLOSE, "Cancel") { closeTop(); onCancel() }
                add("h2", text = if (initial.aim.description.isBlank()) "Record lineup" else "Edit lineup")
            }
            add("div", "scroll form") {
                fun field(label: String, value: String, multi: Boolean = false): HTMLElement {
                    add("p", "label", label)
                    return add(if (multi) "textarea" else "input") {
                        setAttribute("aria-label", label)
                        if (multi) (this as HTMLTextAreaElement).value = value else (this as HTMLInputElement).value = value
                    }
                }
                fun value(e: HTMLElement) = (e.asDynamic().value as String).trim()
                fun chipField(block: HTMLElement.() -> Unit) = add("div", block = block)
                fun section(t: String) = add("h4", "section", t)

                section("Basics")
                val title = field("Name (e.g. Xbox smoke)", initial.title)
                add("p", "label", "Grenade")
                lateinit var gBox: HTMLElement
                fun gChips() { gBox.clear(); gBox.chips(Grenade.entries, { it == grenade }, { it.label }, { it.color }) { grenade = it; gChips() } }
                gBox = chipField { }; gChips()
                lateinit var sBox: HTMLElement
                fun sChips() { sBox.clear(); sBox.chips(listOf(Side.T, Side.CT, Side.BOTH), { it == side }, { it.label }) { side = it; sChips() } }
                add("p", "label", "Side")
                sBox = chipField { }; sChips()
                val fromName = field("Throw from (e.g. T spawn)", initial.fromName)
                val targetName = field("Lands at (e.g. Xbox)", initial.targetName)
                val positionHint = field("Where to stand (map landmarks)", LineupSteps.positionHint(initial).orEmpty(), multi = true)
                    .apply { setAttribute("placeholder", "e.g. get on top of the tires and back into the wall corner") }

                section("Throw mechanics")
                add("p", "label", "Stance")
                lateinit var stBox: HTMLElement
                fun stChips() { stBox.clear(); stBox.chips(Stance.entries, { it == stance }, { it.label }) { stance = it; stChips() } }
                stBox = chipField { }; stChips()
                add("p", "label", "Movement")
                lateinit var mvBox: HTMLElement
                fun mvChips() { mvBox.clear(); mvBox.chips(Movement.entries, { it == movement }, { it.label }) { movement = it; mvChips() } }
                mvBox = chipField { }; mvChips()
                add("p", "label", "Throw")
                lateinit var clBox: HTMLElement
                fun clChips() { clBox.clear(); clBox.chips(Click.entries, { it == click }, { it.label.substringBefore(" (") }) { click = it; clChips() } }
                clBox = chipField { }; clChips()

                section("Aim & Media")
                val aim = field("Where to aim", initial.aim.description, multi = true)
                    .apply { setAttribute("placeholder", "e.g. crosshair on the left tip of the antenna") }
                val getpos = field("Optional: paste getpos output", "")
                val getposHint = add("small", "muted", "Type getpos in the CS2 console at the throw spot for an exact position and angle.")
                getpos.addEventListener("input", {
                    getposHint.textContent = when {
                        value(getpos).isBlank() -> "Type getpos in the CS2 console at the throw spot for an exact position and angle."
                        Getpos.parse(value(getpos)) != null -> "Using exact position and angle from getpos."
                        else -> "Couldn't read that. It should look like: setpos x y z;setang pitch yaw 0"
                    }
                })
                val notes = field("Notes (optional)", initial.notes.orEmpty())

                val shotBox = add("div")
                val picker = add("input") { setAttribute("type", "file"); setAttribute("accept", "image/*"); hidden = true } as HTMLInputElement
                fun renderShot() {
                    shotBox.clear()
                    image?.let { screenshot(shotBox, it) }
                    shotBox.add("div", "actions") {
                        button(if (image == null) "Add aim screenshot" else "Change screenshot", "btn", Icons.ADD) { picker.click() }
                        if (image != null) button("Remove", "link") { image = null; renderShot() }
                    }
                }
                picker.addEventListener("change", {
                    picker.files?.get(0)?.let { f -> Store.saveImage(f).then { image = it; renderShot() }.catch { toast("Couldn't save that image") } }
                })
                renderShot()

                add("div", "actions") {
                    button("Save", "btn primary") {
                        if (value(title).isBlank()) { toast("Give the lineup a name"); (title as HTMLInputElement).focus(); return@button }
                        val parsed = Getpos.parse(value(getpos))
                        closeTop()
                        onSave(initial.copy(
                            title = value(title), grenade = grenade, side = side,
                            from = parsed?.pos ?: initial.from, fromZ = parsed?.z ?: initial.fromZ,
                            fromName = value(fromName).ifEmpty { "Unnamed spot" },
                            targetName = value(targetName).ifEmpty { "Unnamed target" },
                            stance = stance, movement = movement, click = click,
                            aim = Aim(
                                description = value(aim).ifEmpty { "No aim description yet." },
                                pitch = parsed?.pitch ?: initial.aim.pitch, yaw = parsed?.yaw ?: initial.aim.yaw,
                            ),
                            image = image, notes = value(notes).ifEmpty { null },
                            positionHint = value(positionHint).ifEmpty { null }, placeholder = false,
                        ))
                    }
                    button("Cancel", "link") { closeTop(); onCancel() }
                }
            }
        }
    }

    /** iPhone Safari only: explain Add to Home Screen, which also stops Safari clearing saved lineups. */
    fun installHint() {
        val nav = window.navigator.asDynamic()
        val ua = nav.userAgent as String
        val ios = Regex("iPhone|iPad|iPod").containsMatchIn(ua) || (ua.contains("Macintosh") && (nav.maxTouchPoints as Int) > 1)
        val standalone = nav.standalone == true || window.matchMedia("(display-mode: standalone)").matches
        if (!ios || standalone || Store.installHintDismissed) return
        document.body!!.add("div", "install") {
            add("span", "grow", "Install the app: tap Share, then Add to Home Screen. It works offline and keeps your lineups safe.")
            iconButton(Icons.CLOSE, "Dismiss") { Store.installHintDismissed = true; remove() }
        }
    }
}
