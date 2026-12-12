package app.cs2lineups.web

import app.cs2lineups.core.Cue
import app.cs2lineups.core.CueCard
import app.cs2lineups.core.QuickPicks
import app.cs2lineups.core.Target
import org.w3c.dom.HTMLElement
import org.w3c.dom.url.URL

/** The lower pane of the two interface modes: Pro's cue card grid and Beginner's situation cards + cue HUD. */
object QuickViews {
    private const val AMBER = "#F0B54A"
    private const val TEAL = "#6FD3C7"

    /** Header over the cards: the picked landing spot (with a way back), or "Near you". */
    private fun header(p: HTMLElement, target: Target?, n: Int) {
        p.add("div", "head") {
            add("div", "grow") {
                add("h3", text = target?.let { "${it.grenade.label} ${it.name}" } ?: "Near you")
                add("small", text = if (target != null) "Pick where to throw from" else "$n throw${if (n == 1) "" else "s"} from around your spot")
            }
            if (target != null) button("All spots", "link") { Actions.selectTarget(null) }
        }
    }

    // ---- Pro ----

    fun pro(p: HTMLElement, cards: List<CueCard>, target: Target?) {
        header(p, target, cards.size)
        p.add("div", "cuegrid") {
            cards.forEachIndexed { i, c -> cueCard(this, c, first = i == 0) }
        }
    }

    private fun cueCard(parent: HTMLElement, c: CueCard, first: Boolean) {
        val l = c.lineup
        parent.add("button", if (first) "cue first" else "cue") {
            setAttribute("type", "button")
            val bg = add("span", "cuebg")
            l.image?.let { path ->
                Store.loadImage(path).then { blob -> if (blob != null) bg.style.backgroundImage = "url(\"${URL.createObjectURL(blob)}\")" }
            }
            add("span", "cuebody") {
                add("span", "cuetop") {
                    add("b", "cuetitle", "${c.number}. ${l.title}") { style.color = l.grenade.color }
                    add("span", if (first) "tpill amber" else "tpill", c.pill)
                }
                if (l.placeholder) add("span", "untag", "Unrecorded")
                add("span", "cueline") { add("b", "stand", "Stand: "); add("span", text = c.stand) }
                add("span", "cueline") { add("b", "aim", "Aim: "); add("span", text = c.aim) }
            }
            addEventListener("click", { Actions.selectLineup(l) })
        }
    }

    // ---- Beginner ----

    fun beginner(p: HTMLElement, cards: List<CueCard>, pick: CueCard?, target: Target?, cueIndex: Int) {
        if (pick == null) {
            p.add("div", "guidecard") {
                add("b", text = "Tap the map where you're standing")
                add("p", text = "You'll get the throws you can do from there, one step at a time. " +
                    "Or tap a grenade icon on the map to pick where it should land.")
            }
            Views.targetList(p, hint = false)
            return
        }
        if (target != null) header(p, target, cards.size)
        p.add("div", "situations") {
            for (c in cards) button("${c.number}. ${c.lineup.title}", if (c.lineup.id == pick.lineup.id) "sit on" else "sit") {
                Actions.pickCard(c.lineup)
            }.setAttribute("aria-pressed", (c.lineup.id == pick.lineup.id).toString())
        }
        hud(p, pick, cueIndex)
    }

    private fun hud(p: HTMLElement, card: CueCard, cueIndex: Int) {
        val l = card.lineup
        val cues = QuickPicks.cues(l, Actions.map.radar)
        if (cues.isEmpty()) return
        val i = cueIndex.coerceIn(0, cues.size - 1)
        val cue = cues[i]
        p.add("div", "hud") {
            add("div", "hudhead") {
                add("span", "hudk grow", QuickPicks.cueHeader(i, cues))
                add("span", "tag", QuickPicks.tag(l))
            }
            if (l.placeholder) add("span", "untag", "Unrecorded: spot is approximate")
            add("div", "hudtitle", cue.title)
            cue.detail?.let { add("p", "huddetail", it) }
            if (cue.kind == Cue.Kind.AIM) l.image?.let { Views.screenshot(this, it) }
            add("div", "tiles") {
                tile(this, "Stance", QuickPicks.stanceWord(l), "#ECE6DD")
                tile(this, "Move", QuickPicks.moveWord(l), AMBER)
                tile(this, "Click", QuickPicks.clickWord(l), TEAL)
            }
            add("div", "hudbtns") {
                button("Walkthrough", "btn primary grow", Icons.PLAY) { Views.walkthrough(l) }
                button(if (i == cues.size - 1) "Start over" else "Next cue ›", "btn") { Actions.nextCue(cues.size) }
            }
            button("Details", "link") { Actions.selectLineup(l) }
        }
    }

    private fun tile(p: HTMLElement, label: String, value: String, color: String) {
        p.add("div", "tile") {
            add("small", text = label)
            add("b", text = value) { style.color = color }
        }
    }
}
