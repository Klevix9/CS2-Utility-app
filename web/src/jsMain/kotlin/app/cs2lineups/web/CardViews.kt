package app.cs2lineups.web

import app.cs2lineups.core.ExecStep
import app.cs2lineups.core.InstructionCard
import app.cs2lineups.core.Level
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.LineupCards
import app.cs2lineups.core.RadarProjection
import kotlinx.browser.window
import org.w3c.dom.CanvasRenderingContext2D
import org.w3c.dom.HTMLCanvasElement
import org.w3c.dom.HTMLElement
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** The optional cards layout (same as Android's InstructionCards): location, aim and throw panels. */
object CardViews {
    /** Throw instructions in whichever layout the player picked. */
    fun instructions(p: HTMLElement, l: Lineup) {
        if (Store.cardLayout) cards(p, l) else Views.steps(p, l)
    }

    fun cards(p: HTMLElement, l: Lineup) {
        p.add("div", "cards") {
            for (card in LineupCards.of(l, Actions.map.radar)) {
                panel(this, card.kind.title) {
                    when (card.kind) {
                        InstructionCard.Kind.LOCATION -> spotMap(this, l)
                        InstructionCard.Kind.AIM -> l.image?.let { Views.screenshot(this, it) }
                        InstructionCard.Kind.THROW -> {}
                    }
                    text(this, card.headline, card.lines)
                    card.command?.let { cmd ->
                        add("code", "cmdline", cmd)
                        button("Copy practice command", "link") { copy(cmd, "Command copied") }
                    }
                }
            }
        }
    }

    /** One execute / playlist step as a single card. */
    fun step(p: HTMLElement, s: ExecStep) {
        panel(p, LineupCards.kindOf(s.kind).title) {
            when (s.kind) {
                ExecStep.Kind.POSITION -> spotMap(this, s.lineup)
                ExecStep.Kind.AIM -> s.lineup.image?.let { Views.screenshot(this, it) }
                ExecStep.Kind.THROW -> {}
            }
            text(this, s.title, s.detail?.split("\n").orEmpty())
            if (s.kind == ExecStep.Kind.THROW) s.at?.let { add("small", text = "At +${it.toInt()} s in team mode") }
        }
    }

    /** Small inline switch, so the layout can be flipped right where it's read. */
    fun switch(p: HTMLElement, onChange: () -> Unit) {
        p.add("label", "toggle cardswitch") {
            add("span", "grow muted", "Card view")
            val box = add("input") { setAttribute("type", "checkbox"); setAttribute("role", "switch") } as org.w3c.dom.HTMLInputElement
            box.checked = Store.cardLayout
            box.addEventListener("change", { Store.cardLayout = box.checked; onChange() })
        }
    }

    private fun panel(p: HTMLElement, title: String, body: HTMLElement.() -> Unit) {
        p.add("section", "card") {
            add("h3", "cardtitle", title)
            add("div", "cardbox", block = body)
        }
    }

    private fun text(p: HTMLElement, headline: String, lines: List<String>) {
        p.add("b", "cardhead", headline)
        for (line in lines) {
            if (line.startsWith("setpos ")) p.add("code", "cmdline", line) else p.add("p", "cardline", line)
        }
    }

    /** A crop of the radar around the throw spot and where it lands. */
    private fun spotMap(p: HTMLElement, l: Lineup) {
        val radar = Actions.map.radar
        val lower = radar.hasLowerLevel && l.fromLevel(radar) == Level.LOWER
        val img = Actions.radarImage(lower) ?: return
        val canvas = p.add("canvas", "spotmap") { setAttribute("aria-label", "Throw spot on the map") } as HTMLCanvasElement
        val proj = RadarProjection(radar)
        val (fx, fy) = proj.toRadar(l.from)
        val (tx, ty) = proj.toRadar(l.target)
        val span = min(1.0, max(0.22, max(abs(fx - tx), abs(fy - ty)) * 1.6))
        val cx = ((fx + tx) / 2).coerceIn(span / 2, 1 - span / 2)
        val cy = ((fy + ty) / 2).coerceIn(span / 2, 1 - span / 2)
        val color = l.grenade.color
        fun draw() {
            val css = canvas.clientWidth.toDouble().takeIf { it > 0 } ?: 320.0
            val dpr = window.devicePixelRatio
            canvas.width = (css * dpr).toInt(); canvas.height = (css * dpr).toInt()
            val ctx = canvas.getContext("2d") as CanvasRenderingContext2D
            ctx.setTransform(dpr, 0.0, 0.0, dpr, 0.0, 0.0)
            val w = img.naturalWidth.toDouble()
            ctx.drawImage(img, (cx - span / 2) * w, (cy - span / 2) * w, span * w, span * w, 0.0, 0.0, css, css)
            fun at(u: Double, v: Double) = ((u - (cx - span / 2)) / span * css) to ((v - (cy - span / 2)) / span * css)
            val (ax, ay) = at(fx, fy)
            val (bx, by) = at(tx, ty)
            ctx.save()
            ctx.setLineDash(arrayOf(10.0, 6.0)); ctx.strokeStyle = color; ctx.lineWidth = 2.0
            ctx.beginPath(); ctx.moveTo(ax, ay); ctx.lineTo(bx, by); ctx.stroke()
            ctx.restore()
            ctx.beginPath(); ctx.arc(ax, ay, 10.0, 0.0, 2 * PI); ctx.fillStyle = "#FFFFFF"; ctx.fill()
            ctx.lineWidth = 3.0; ctx.strokeStyle = color; ctx.stroke()
            ctx.beginPath(); ctx.arc(bx, by, 12.0, 0.0, 2 * PI); ctx.fillStyle = color; ctx.fill()
        }
        // Wait a frame so the canvas has its laid-out width.
        if (img.complete && img.naturalWidth > 0) window.requestAnimationFrame { draw() }
        else img.addEventListener("load", { if (canvas.isConnected) draw() })
    }
}
