package app.cs2lineups.web

import app.cs2lineups.core.Aim
import app.cs2lineups.core.Click
import app.cs2lineups.core.Getpos
import app.cs2lineups.core.Grenade
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.LineupMatch
import app.cs2lineups.core.LineupSteps
import app.cs2lineups.core.Movement
import app.cs2lineups.core.PracticeConfig
import app.cs2lineups.core.Side
import app.cs2lineups.core.Stance
import app.cs2lineups.core.Target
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

    fun targetList(p: HTMLElement) {
        val g = Actions.grenades.singleOrNull()?.label?.lowercase() ?: "grenade"
        val targets = Actions.targets
        val me = Actions.me
        if (targets.isEmpty()) {
            p.add("p", "hint", if (!Actions.filterIsDefault) "No $g lineups match your search or filters." else "No $g lineups yet. Use ☰ → Add lineup to record one.")
            return
        }
        p.add("p", "hint", if (me == null) "Tap a $g icon on the map for where you want it to land. Tap the map to mark where you are."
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

    fun throwOptions(p: HTMLElement, t: Target, options: List<LineupMatch>, hasMe: Boolean) {
        p.add("div", "head") {
            add("div", "grow") {
                add("h3", text = "${t.grenade.label} ${t.name}")
                add("small", text = "Pick where to throw from")
            }
            button("All spots", "link") { Actions.selectTarget(null) }
        }
        options.forEachIndexed { i, m ->
            p.add("button", "row") {
                setAttribute("type", "button")
                add("span", "num", "${i + 1}")
                add("span", "grow") {
                    add("b", text = m.lineup.fromName)
                    add("small", text = "${m.lineup.stance.label} · ${m.lineup.movement.label} · ${m.lineup.click.label.substringBefore(" (")}")
                }
                add("span", "right") {
                    if (hasMe) add("small", text = "${m.distance.toInt()} u away")
                    if (m.lineup.placeholder) add("small", "warn", "Unrecorded")
                    else if (m.lineup.id.startsWith("user-")) add("small", "mine", "Mine")
                }
                addEventListener("click", { Actions.selectLineup(m.lineup) })
            }
        }
    }

    fun detail(p: HTMLElement, l: Lineup) {
        val fav = l.id in Actions.favourites
        p.add("div", "detail") {
            add("div", "head") {
                add("span", "dot") { style.background = l.grenade.color }
                add("span", "kicker grow", "${l.grenade.label.uppercase()} · ${l.side.label} SIDE")
                button(if (fav) "★" else "☆", if (fav) "icon star on" else "icon star") { Actions.toggleFavourite(l.id) }
                    .setAttribute("aria-label", if (fav) "Remove from favourites" else "Add to favourites")
                button("✕", "icon") { Actions.selectLineup(null) }.setAttribute("aria-label", "Close")
            }
            add("h2", text = l.title)
            add("p", "muted", "From ${l.fromName} to ${l.targetName}")
            if (l.placeholder) add("p", "warnbox", "Not recorded yet. The spot is approximate and there's no aim point. On a practice server, stand here, aim, and tap Record this lineup.")
            CardViews.switch(this) { Actions.rerender() }
            CardViews.instructions(this, l)
            PlaylistViews.button(this, l)
            if (l.placeholder) button("Record this lineup", "btn primary") { Actions.record(l) }
            if (Actions.isMine(l)) add("div", "actions") {
                button("Edit", "btn primary") { Actions.edit(l) }
                lateinit var del: HTMLElement
                del = button("Delete", "link") {
                    if (del.dataset["armed"] == "1") Actions.delete(l)
                    else { del.dataset["armed"] = "1"; del.textContent = "Really delete?"; del.className = "btn" }
                }
            }
        }
    }

    /** The default layout: aim screenshot, then numbered steps. */
    fun steps(p: HTMLElement, l: Lineup) {
        l.image?.let { path -> screenshot(p, path) }
        val setpos = LineupSteps.setposCommand(l)
        LineupSteps.of(l, Actions.map.radar).forEachIndexed { i, step ->
            val isSetpos = setpos != null && step.detail == setpos
            p.add("div", "step") {
                add("span", "n", "${i + 1}")
                add("div", "grow") {
                    add("b", text = step.title)
                    val d = if (isSetpos) "Practice server: $setpos" else step.detail
                    if (d != null) add("p", "muted", d)
                    if (isSetpos && setpos != null) button("Copy command", "link") { copy(setpos, "Command copied") }
                }
            }
        }
    }

    internal fun screenshot(parent: HTMLElement, path: String) {
        val img = parent.add("img", "shot") { setAttribute("alt", "Aim point") }
        Store.loadImage(path).then { blob -> if (blob != null) img.setAttribute("src", URL.createObjectURL(blob)) else img.remove() }
    }

    // ---- sheets ----

    fun drawer() {
        sheet("drawer") {
            addEventListener("click", { e -> if (e.target == this) closeTop() })
            add("nav") {
                add("small", "kicker", "CS2 UTILITY")
                add("h4", text = "Lineups")
                button("+ Add lineup", "item") { closeTop(); Actions.startAdd() }
                button("Export my lineups…", "item") { closeTop(); Actions.export() }
                val input = add("input") {
                    setAttribute("type", "file"); setAttribute("accept", ".json,application/json,text/plain"); hidden = true
                } as HTMLInputElement
                input.addEventListener("change", { input.files?.get(0)?.let { f: File -> closeTop(); Actions.import(f) } })
                button("Import lineups…", "item") { input.click() }
                button("Playlists…", "item") { closeTop(); PlaylistViews.list() }
                button("Executes…", "item") { closeTop(); ExecuteViews.list() }
                add("hr")
                if (WebAccount.enabled) {
                    add("h4", text = "Account")
                    button(WebAccount.email?.let { "Signed in: $it" } ?: "Sign in or sign up…", "item") { closeTop(); AccountViews.open() }
                    add("hr")
                }
                if (WebTeam.enabled) {
                    add("h4", text = "Team")
                    button(WebTeam.group?.let { "Team group (${it.code})" } ?: "Create or join a team…", "item") { closeTop(); TeamViews.open() }
                }
                add("hr")
                button("⚙ Settings", "item") { closeTop(); settings() }
            }
        }
    }

    fun settings() {
        sheet("page") {
            add("div", "bar") {
                button("←", "icon") { closeTop() }.setAttribute("aria-label", "Back")
                add("h2", text = "Settings")
            }
            add("div", "scroll") {
                fun section(t: String) = add("h4", "section", t)
                fun rerender() { closeTop(); settings() }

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
                    Store.cardLayout = it; Actions.rerender()
                }
                toggle(this, "Show unrecorded lineups", "Lineups with an approximate spot and no aim screenshot yet.", Store.showUnrecorded) {
                    Store.showUnrecorded = it; Actions.settingsChanged()
                }

                section("Practice server")
                add("p", "muted", "Paste these into the CS2 console on a local server to practise lineups.")
                for ((cmd, what) in PracticeConfig.commands) add("div", "cmd") { add("code", text = cmd); add("small", text = what) }
                button("Copy all commands", "btn") { copy(PracticeConfig.script(), "Practice commands copied") }

                section("About")
                add("p", "muted", if (WebAccount.email != null) "CS2 Utility for the web. Your lineups sync with your account." else
                    "CS2 Utility for the web. Everything you add is stored only in this browser until you sign in (menu → Account). " +
                    "Add it to your Home Screen so the browser keeps it.")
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
                button("✕", "icon") { closeTop(); onCancel() }.setAttribute("aria-label", "Cancel")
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

                val title = field("Name (e.g. Xbox smoke)", initial.title)
                lateinit var gBox: HTMLElement
                fun gChips() { gBox.clear(); gBox.chips(Grenade.entries, { it == grenade }, { it.label }, { it.color }) { grenade = it; gChips() } }
                gBox = chipField { }; gChips()
                lateinit var sBox: HTMLElement
                fun sChips() { sBox.clear(); sBox.chips(listOf(Side.T, Side.CT, Side.BOTH), { it == side }, { it.label }) { side = it; sChips() } }
                sBox = chipField { }; sChips()
                val fromName = field("Throw from (e.g. T spawn)", initial.fromName)
                val targetName = field("Lands at (e.g. Xbox)", initial.targetName)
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
                        button(if (image == null) "Add aim screenshot" else "Change screenshot", "btn") { picker.click() }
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
                            image = image, notes = value(notes).ifEmpty { null }, placeholder = false,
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
            button("✕", "icon") { Store.installHintDismissed = true; remove() }.setAttribute("aria-label", "Dismiss")
        }
    }
}
