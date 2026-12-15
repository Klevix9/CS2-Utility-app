package app.cs2lineups.web

import app.cs2lineups.core.Cue
import app.cs2lineups.core.CueCard
import app.cs2lineups.core.QuickPicks
import app.cs2lineups.core.Target
import kotlinx.browser.document
import org.w3c.dom.Element
import org.w3c.dom.HTMLElement
import org.w3c.dom.url.URL

/** The lower pane of the two interface modes: Advanced's cue card grid and Simple's situation cards + cue HUD. */
object QuickViews {
    private const val AMBER = "#F0B54A"
    private const val TEAL = "#6FD3C7"

    /** Header over the cards: the picked landing spot (with a way back), "Near you", or "Quick picks". */
    private fun header(p: HTMLElement, target: Target?, hasMe: Boolean, shown: Int, total: Int, showingAll: Boolean, canShowAll: Boolean) {
        p.add("div", "head") {
            add("div", "grow") {
                add(
                    "h3",
                    text = when {
                        target != null -> "${target.grenade.label} ${target.name}"
                        showingAll -> "All matching throws"
                        hasMe -> "Near you"
                        else -> "Quick picks"
                    },
                )
                add(
                    "small",
                    text = when {
                        target != null -> "Pick where to throw from ($shown of $total)"
                        total > shown -> "Showing $shown of $total matching throws"
                        hasMe -> "Showing $shown of $total throws from around your spot"
                        else -> "Showing $shown of $total · tap the map or a landing spot"
                    },
                )
            }
            if (target != null) button("All spots", "link") { Actions.selectTarget(null) }
        }
        p.add("div", "listbar") {
            if (canShowAll) {
                button(if (showingAll) "Show fewer" else "Show all matching throws ($total)", "btn small") {
                    Actions.toggleShowAllMatches()
                }
            }
            if (target == null && Actions.targets.isNotEmpty()) {
                button("Spots list", "link") { Actions.toggleBrowseSpots(true) }
            }
        }
    }

    // ---- Advanced ----

    fun advanced(p: HTMLElement, cards: List<CueCard>, totalMatching: Int, showingAll: Boolean, canShowAll: Boolean, target: Target?, hasMe: Boolean) {
        header(p, target, hasMe, cards.size, totalMatching, showingAll, canShowAll)
        val numbered = target != null || hasMe || showingAll
        p.add("details", "codekey") {
            add("summary", text = "Throw codes")
            add("div", "codekey-grid") {
                for ((code, meaning) in QuickPicks.pillLegend) {
                    add("span", text = "$code = $meaning")
                }
            }
        }
        p.add("div", "cuegrid") {
            cards.forEachIndexed { i, c -> cueCard(this, c, first = i == 0, numbered = numbered) }
        }
    }

    private fun cueCard(parent: HTMLElement, c: CueCard, first: Boolean, numbered: Boolean) {
        val l = c.lineup
        parent.add("button", if (first) "cue first" else "cue") {
            setAttribute("type", "button")
            val bg = add("span", "cuebg")
            if (l.image != null) {
                Store.loadImage(l.image!!).then { blob -> if (blob != null) bg.style.backgroundImage = "url(\"${URL.createObjectURL(blob)}\")" }
            } else {
                bg.appendChild(fallbackVisualCue(l.grenade.color))
            }
            add("span", "cuebody") {
                add("span", "cuetop") {
                    add("b", "cuetitle", if (numbered) "${c.number}. ${l.title}" else l.title) { style.color = l.grenade.color }
                    val pillDesc = "${c.pill}: ${QuickPicks.pillExplanation(l)}"
                    add("span", if (first) "tpill amber" else "tpill", c.pill) {
                        setAttribute("title", pillDesc)
                        setAttribute("aria-label", pillDesc)
                    }
                }
                if (l.placeholder) add("span", "untag", "Unrecorded")
                add("span", "cueline") { add("b", "stand", "Stand: "); add("span", text = c.stand) }
                add("span", "cueline") { add("b", "aim", "Aim: "); add("span", text = c.aim) }
            }
            addEventListener("click", { Actions.selectLineup(l) })
        }
    }

    /** Subtle tactical crosshair & trajectory motif when a lineup has no aim screenshot yet. */
    private fun fallbackVisualCue(nadeColor: String): Element {
        val ns = "http://www.w3.org/2000/svg"
        fun svgEl(tag: String, vararg attrs: Pair<String, String>) = document.createElementNS(ns, tag).apply {
            for ((k, v) in attrs) setAttribute(k, v)
        }
        return svgEl("svg", "viewBox" to "0 0 160 120", "preserveAspectRatio" to "xMidYMid slice", "class" to "cuefallback", "aria-hidden" to "true").apply {
            appendChild(svgEl("circle", "cx" to "124", "cy" to "40", "r" to "32", "fill" to nadeColor, "fill-opacity" to "0.18"))
            appendChild(svgEl("path", "d" to "M18,106 Q68,34 124,40", "fill" to "none", "stroke" to nadeColor, "stroke-opacity" to "0.35", "stroke-width" to "2", "stroke-dasharray" to "5 4"))
            appendChild(svgEl("circle", "cx" to "124", "cy" to "40", "r" to "13", "fill" to "none", "stroke" to "#5DFF8A", "stroke-opacity" to "0.42", "stroke-width" to "1.5", "stroke-dasharray" to "3 2"))
            appendChild(svgEl("path", "d" to "M106,40 H142 M124,22 V58", "stroke" to "#5DFF8A", "stroke-opacity" to "0.42", "stroke-width" to "1.5"))
        }
    }

    // ---- Simple ----

    fun simple(
        p: HTMLElement,
        cards: List<CueCard>,
        totalMatching: Int,
        showingAll: Boolean,
        canShowAll: Boolean,
        pick: CueCard?,
        target: Target?,
        cueIndex: Int,
        hasMe: Boolean,
    ) {
        if (pick == null) {
            p.add("div", "guidecard") {
                add("b", text = "Explore the essential lineups")
                add("p", text = "Tap a grenade icon to choose a landing spot, or set your position to sort the choices by distance.")
            }
            Views.targetList(p, hint = false)
            return
        }
        if (target != null) {
            header(p, target, hasMe, cards.size, totalMatching, showingAll, canShowAll = false)
        } else {
            val countText = if (totalMatching > cards.size) "Showing ${cards.size} of $totalMatching matching throws"
            else "Showing ${cards.size} of $totalMatching"
            p.add(
                "p",
                "hint",
                when {
                    showingAll -> "$countText · all matching throws"
                    hasMe -> "$countText · nearest suggestion first"
                    else -> "$countText · tap a landing spot or choose a throw"
                },
            )
            if (canShowAll || Actions.targets.isNotEmpty()) {
                p.add("div", "listbar") {
                    if (canShowAll) {
                        button(if (showingAll) "Show fewer" else "Show all matching throws ($totalMatching)", "btn small") {
                            Actions.toggleShowAllMatches()
                        }
                    }
                    if (Actions.targets.isNotEmpty()) {
                        button("Spots list", "link") { Actions.toggleBrowseSpots(true) }
                    }
                }
            }
        }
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
            l.verificationLabel()?.let { add("span", if (l.isVerified) "verbadge on" else "verbadge", it) }
            add("div", "hudtitle", cue.title)
            cue.detail?.let { add("p", "huddetail", it) }
            if (cue.kind == Cue.Kind.AIM) l.image?.let { Views.screenshot(this, it, l.title) }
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
