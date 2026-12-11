package app.cs2lineups.web

import app.cs2lineups.core.ExecutePlan
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.Playlist
import app.cs2lineups.core.Playlists
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.get
import org.w3c.dom.set

/** Playlists, as on Android: named throw lists per map, viewed one by one or side by side, or played step by step. */
object PlaylistViews {
    private val mapId get() = Actions.map.id
    private val playlists get() = Store.playlists(mapId)
    private fun resolve(p: Playlist) = Playlists.resolve(p, Actions.everyLineup)

    private fun save(p: Playlist) {
        val list = playlists
        val i = list.indexOfFirst { it.id == p.id }
        Store.savePlaylists(mapId, if (i >= 0) list.toMutableList().also { it[i] = p } else list + p)
    }

    private fun delete(p: Playlist) = Store.savePlaylists(mapId, playlists.filter { it.id != p.id })

    private fun HTMLElement.bar(title: String) = add("div", "bar") {
        button("←", "icon") { Views.closeTop() }.setAttribute("aria-label", "Back")
        add("h2", "grow", title)
    }

    /** "+ Add to playlist" in a lineup's detail. */
    fun button(parent: HTMLElement, l: Lineup) {
        val n = playlists.count { Playlists.contains(it, l) }
        parent.button(if (n == 0) "+ Add to playlist" else "In $n playlist${if (n == 1) "" else "s"} ▾", "btn pl") {
            if (playlists.isEmpty()) create(l) else addTo(l)
        }
    }

    /** Tick the playlists this lineup is in, or start a new one. */
    private fun addTo(l: Lineup) {
        lateinit var rows: HTMLElement
        fun render() {
            rows.clear()
            for (p in playlists) rows.add("label", "toggle") {
                val box = add("input") { setAttribute("type", "checkbox") } as HTMLInputElement
                box.checked = Playlists.contains(p, l)
                box.addEventListener("change", {
                    save(if (Playlists.contains(p, l)) Playlists.without(p, l) else Playlists.add(p, l.id))
                    Actions.refresh()
                })
                add("span", "grow", p.name)
            }
        }
        Views.sheet("page") {
            bar("Add to playlist")
            add("div", "scroll") {
                add("p", "muted", l.title)
                rows = add("div")
                button("New playlist…", "btn") { Views.closeTop(); create(l) }
            }
        }
        render()
    }

    /** Name a new playlist and pick which throws from the same spot go in it (only the opened one starts ticked). */
    private fun create(first: Lineup) {
        val choices = listOf(first) + Playlists.sameSpot(first, Actions.everyLineup)
        Views.sheet("page") {
            bar("New playlist")
            add("div", "scroll form") {
                add("p", "label", "Name")
                val name = add("input") { setAttribute("type", "text") } as HTMLInputElement
                name.value = first.fromName.ifBlank { first.title }
                val boxes = mutableListOf<Pair<Lineup, HTMLInputElement>>()
                if (choices.size > 1) {
                    add("p", "label", "Throws from this spot")
                    choices.forEachIndexed { i, c ->
                        add("label", "toggle") {
                            val box = add("input") { setAttribute("type", "checkbox") } as HTMLInputElement
                            box.checked = i == 0
                            boxes += c to box
                            add("span", "dot") { style.background = c.grenade.color }
                            add("span", "grow", c.title)
                        }
                    }
                }
                add("div", "actions") {
                    button("Save", "btn primary") {
                        val ids = if (boxes.isEmpty()) listOf(first.id) else boxes.filter { it.second.checked }.map { it.first.id }
                        val n = name.value.trim()
                        if (n.isEmpty() || ids.isEmpty()) { toast("Give it a name and pick at least one throw"); return@button }
                        save(Playlist(Store.newPlaylistId(), n, ids))
                        Views.closeTop(); Actions.refresh(); toast("Saved playlist \"$n\"")
                    }
                    button("Cancel", "link") { Views.closeTop() }
                }
            }
        }
    }

    /** All playlists on this map: play, or open one to remove throws, rename or delete. */
    fun list() {
        lateinit var body: HTMLElement
        var expanded: String? = null
        fun render() {
            body.clear()
            val all = playlists
            if (all.isEmpty()) body.add("p", "hint", "No playlists yet. Open a lineup and tap + Add to playlist. Throws from the same spot are suggested for you.")
            for (p in all) {
                val throws = resolve(p)
                body.add("div", "head plrow") {
                    add("button", "grow plname") {
                        setAttribute("type", "button")
                        add("b", text = p.name)
                        add("small", text = "${throws.size} throw${if (throws.size == 1) "" else "s"}")
                        addEventListener("click", { expanded = if (expanded == p.id) null else p.id; render() })
                    }
                    button("▶ Play", "link") { play(p) }.apply { if (throws.isEmpty()) setAttribute("disabled", "") }
                }
                if (expanded == p.id) body.add("div", "plmore") {
                    for (t in throws) add("div", "head") {
                        add("span", "dot") { style.background = t.grenade.color }
                        add("span", "grow", t.title)
                        button("Remove", "link") { save(Playlists.without(p, t)); render() }
                    }
                    add("div", "actions") {
                        button("Rename", "link") { rename(p) { render() } }
                        lateinit var del: HTMLElement
                        del = button("Delete playlist", "link") {
                            if (del.dataset["armed"] == "1") { delete(p); expanded = null; render() }
                            else { del.dataset["armed"] = "1"; del.textContent = "Really delete?"; del.className = "btn" }
                        }
                    }
                }
            }
        }
        Views.sheet("page") {
            bar("Playlists")
            body = add("div", "scroll")
        }
        render()
    }

    private fun rename(p: Playlist, done: () -> Unit) {
        Views.sheet("page") {
            bar("Rename playlist")
            add("div", "scroll form") {
                add("p", "label", "Name")
                val name = add("input") { setAttribute("type", "text") } as HTMLInputElement
                name.value = p.name
                add("div", "actions") {
                    button("Save", "btn primary") {
                        val n = name.value.trim()
                        if (n.isNotEmpty()) { save(p.copy(name = n)); Views.closeTop(); done() }
                    }
                    button("Cancel", "link") { Views.closeTop() }
                }
            }
        }
    }

    /** A playlist's throws one at a time (or side by side), with Play step by step for the whole bundle. */
    private fun play(p: Playlist) {
        val throws = resolve(p)
        var index = 0
        lateinit var body: HTMLElement
        fun render() {
            body.clear()
            body.button("▶ Play step by step", "btn primary") {
                ExecuteViews.player(p.name, null, ExecutePlan.steps(throws, Actions.map.radar))
            }
            body.chips(listOf(false, true), { it == Store.playlistSideBySide }, { if (it) "Side by side" else "One at a time" }) {
                Store.playlistSideBySide = it; render()
            }
            if (Store.playlistSideBySide) {
                body.add("div", "plgrid") { throws.forEachIndexed { i, t -> add("div", "plcard") { card(this, i, throws.size, t) } } }
            } else {
                val i = index.coerceIn(0, throws.size - 1)
                card(body, i, throws.size, throws[i])
                body.add("div", "xnav") {
                    button("‹ Previous", "btn") { index = i - 1; render() }.apply { if (i == 0) setAttribute("disabled", "") }
                    button("Next ›", "btn grow") { index = i + 1; render() }.apply { if (i >= throws.size - 1) setAttribute("disabled", "") }
                }
            }
        }
        Views.sheet("page") {
            bar(p.name)
            body = add("div", "scroll")
        }
        render()
    }

    private fun card(parent: HTMLElement, i: Int, n: Int, t: Lineup) {
        parent.add("div", "head xhead") {
            add("span", "dot") { style.background = t.grenade.color }
            add("small", "kicker", "${i + 1} / $n · ${t.grenade.label.uppercase()}")
        }
        parent.add("h2", text = t.title)
        parent.add("p", "muted", "From ${t.fromName} to ${t.targetName}")
        t.image?.let { Views.screenshot(parent, it) }
        app.cs2lineups.core.LineupSteps.of(t, Actions.map.radar).forEachIndexed { k, step ->
            parent.add("div", "step") {
                add("span", "n", "${k + 1}")
                add("div", "grow") {
                    add("b", text = step.title)
                    step.detail?.let { add("p", "muted", if (it.startsWith("setpos ")) "Practice server: $it" else it) }
                }
            }
        }
    }
}
