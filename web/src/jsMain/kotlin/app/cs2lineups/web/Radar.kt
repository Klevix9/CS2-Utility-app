package app.cs2lineups.web

import app.cs2lineups.core.Grenade
import app.cs2lineups.core.Level
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.MapData
import app.cs2lineups.core.RadarProjection
import app.cs2lineups.core.Target
import app.cs2lineups.core.WorldPos
import kotlinx.browser.window
import org.w3c.dom.CanvasRenderingContext2D
import org.w3c.dom.CENTER
import org.w3c.dom.CanvasTextAlign
import org.w3c.dom.CanvasTextBaseline
import org.w3c.dom.HTMLCanvasElement
import org.w3c.dom.HTMLImageElement
import org.w3c.dom.MIDDLE
import org.w3c.dom.events.Event
import org.w3c.dom.pointerevents.PointerEvent
import kotlin.math.PI
import kotlin.math.hypot

/** What the radar shows; rebuilt by the app on every change (port of the Android EnhancedRadarView). */
class RadarScene(
    val map: MapData,
    val image: HTMLImageElement?,
    val targets: List<Target>,
    val reachable: (Target) -> Boolean,
    val selectedTarget: Target?,
    val options: List<Lineup>,
    val me: WorldPos?,
    val picking: Boolean,
    val draft: List<WorldPos>,
    val level: Level?,
    val highlighted: Lineup?,
)

/** The map canvas: draws a [RadarScene], pans with one finger, pinch- or wheel-zooms, and reports taps. */
class Radar(
    private val canvas: HTMLCanvasElement,
    private val onMapTap: (WorldPos) -> Unit,
    private val onTargetTap: (Target) -> Unit,
    private val onOptionTap: (Lineup) -> Unit,
    private val onZoomChanged: (Boolean) -> Unit,
) {
    var scene: RadarScene? = null
        set(v) {
            if (v?.map?.id != field?.map?.id) resetZoom()
            field = v
            draw()
        }

    private val ctx = canvas.getContext("2d") as CanvasRenderingContext2D
    private var zoom = 1.0
    private var panX = 0.0
    private var panY = 0.0
    private val pointers = mutableMapOf<Int, Pair<Double, Double>>()
    private var downAt: Pair<Double, Double>? = null
    private var moved = false

    private val size get() = canvas.clientWidth.toDouble()

    init {
        canvas.addEventListener("pointerdown", { e -> e as PointerEvent
            canvas.setPointerCapture(e.pointerId)
            pointers[e.pointerId] = pos(e)
            if (pointers.size == 1) { downAt = pos(e); moved = false } else moved = true
        })
        canvas.addEventListener("pointermove", { e -> e as PointerEvent
            val before = pointers[e.pointerId] ?: return@addEventListener
            val now = pos(e)
            if (pointers.size == 1) {
                val start = downAt ?: now
                if (hypot(now.first - start.first, now.second - start.second) > 8) moved = true
                if (moved) panBy(now.first - before.first, now.second - before.second)
            } else if (pointers.size == 2) {
                val other = pointers.entries.first { it.key != e.pointerId }.value
                val d0 = hypot(before.first - other.first, before.second - other.second)
                val d1 = hypot(now.first - other.first, now.second - other.second)
                if (d0 > 0) zoomAt((now.first + other.first) / 2, (now.second + other.second) / 2, d1 / d0)
                panBy((now.first - before.first) / 2, (now.second - before.second) / 2)
            }
            pointers[e.pointerId] = now
        })
        val up = { e: Event -> e as PointerEvent
            val wasTap = pointers.size == 1 && !moved && e.type == "pointerup"
            pointers.remove(e.pointerId)
            if (wasTap) tap(pos(e))
        }
        canvas.addEventListener("pointerup", up)
        canvas.addEventListener("pointercancel", up)
        canvas.addEventListener("wheel", { e ->
            e.preventDefault()
            val w = e.asDynamic()
            val r = canvas.getBoundingClientRect()
            zoomAt((w.clientX as Double) - r.left, (w.clientY as Double) - r.top, if ((w.deltaY as Double) < 0) 1.15 else 1 / 1.15)
        }, js("({passive: false})"))
        window.addEventListener("resize", { draw() })
    }

    fun resetZoom() { zoom = 1.0; panX = 0.0; panY = 0.0; onZoomChanged(false); draw() }

    private fun pos(e: PointerEvent): Pair<Double, Double> {
        val r = canvas.getBoundingClientRect()
        return e.clientX - r.left to e.clientY - r.top
    }

    private fun zoomAt(cx: Double, cy: Double, by: Double) {
        val z = (zoom * by).coerceIn(1.0, MAX_ZOOM)
        panX = (panX - cx) * (z / zoom) + cx
        panY = (panY - cy) * (z / zoom) + cy
        zoom = z
        clamp(); onZoomChanged(zoom > 1.0); draw()
    }

    private fun panBy(dx: Double, dy: Double) { panX += dx; panY += dy; clamp(); draw() }

    private fun clamp() {
        panX = panX.coerceIn(size * (1 - zoom), 0.0)
        panY = panY.coerceIn(size * (1 - zoom), 0.0)
    }

    private fun at(s: RadarScene, p: WorldPos): Pair<Double, Double> {
        val (u, v) = RadarProjection(s.map.radar).toRadar(p)
        return u * size * zoom + panX to v * size * zoom + panY
    }

    private fun onLevel(s: RadarScene, l: Lineup) = s.level == null || l.fromLevel(s.map.radar) == s.level

    private fun tap(o: Pair<Double, Double>) {
        val s = scene ?: return
        val world = RadarProjection(s.map.radar).toWorld((o.first - panX) / zoom / size, (o.second - panY) / zoom / size)
        if (s.picking) { onMapTap(world); return }
        fun dist(p: WorldPos) = at(s, p).let { hypot(it.first - o.first, it.second - o.second) }
        val option = s.options.filter { onLevel(s, it) }.minByOrNull { dist(it.from) }?.takeIf { dist(it.from) <= HIT }
        val target = s.targets.filter { t -> t.lineups.any { onLevel(s, it) } }.minByOrNull { dist(it.pos) }?.takeIf { dist(it.pos) <= HIT }
        when {
            option != null -> onOptionTap(option)
            target != null -> onTargetTap(target)
            else -> onMapTap(world)
        }
    }

    fun draw() {
        val s = scene ?: return
        // Backing store at device pixels for sharp lines on Retina screens; drawing stays in CSS pixels.
        val dpr = window.devicePixelRatio
        val px = (size * dpr).toInt()
        if (canvas.width != px) { canvas.width = px; canvas.height = px }
        ctx.setTransform(dpr, 0.0, 0.0, dpr, 0.0, 0.0)
        ctx.fillStyle = "#11100E"
        ctx.fillRect(0.0, 0.0, size, size)
        if (s.image != null && s.image.complete) ctx.drawImage(s.image, panX, panY, size * zoom, size * zoom)
        else grid()

        s.me?.let { m -> at(s, m).let { (x, y) -> circle(x, y, 8.0, fill = "#FFFFFF"); circle(x, y, 6.0, stroke = PRIMARY, width = 2.0) } }

        for (t in s.targets) {
            if (t.id == s.selectedTarget?.id || t.lineups.none { onLevel(s, it) }) continue
            val alpha = if (s.selectedTarget != null) 0.3 else if (s.reachable(t)) 1.0 else 0.35
            at(s, t.pos).let { (x, y) -> icon(t.grenade, x, y, alpha) }
        }

        s.selectedTarget?.let { t ->
            val (tx, ty) = at(s, t.pos)
            s.options.forEachIndexed { i, l ->
                if (!onLevel(s, l)) return@forEachIndexed
                val (x, y) = at(s, l.from)
                ctx.save()
                ctx.setLineDash(arrayOf(12.0, 8.0))
                ctx.strokeStyle = t.grenade.color; ctx.lineWidth = 2.0; ctx.globalAlpha = 0.9
                ctx.beginPath(); ctx.moveTo(x, y); ctx.lineTo(tx, ty); ctx.stroke()
                ctx.restore()
                circle(x, y, 13.0, fill = if (l.id == s.highlighted?.id) t.grenade.color else "#FFFFFF")
                circle(x, y, 13.0, stroke = t.grenade.color, width = 2.0)
                text("${i + 1}", x, y, "#000000")
            }
            circle(tx, ty, 19.0, stroke = "#FFFFFF", width = 2.0)
            icon(t.grenade, tx, ty, 1.0)
        }

        if (s.draft.size == 2) {
            val (a, b) = at(s, s.draft[0]) to at(s, s.draft[1])
            ctx.save(); ctx.globalAlpha = 0.7; ctx.strokeStyle = PRIMARY; ctx.lineWidth = 3.0
            ctx.beginPath(); ctx.moveTo(a.first, a.second); ctx.lineTo(b.first, b.second); ctx.stroke(); ctx.restore()
        }
        s.draft.forEachIndexed { i, p ->
            val (x, y) = at(s, p)
            if (i == 0) circle(x, y, 8.0, fill = PRIMARY) else circle(x, y, 12.0, stroke = PRIMARY, width = 2.0)
        }
    }

    private fun icon(g: Grenade, x: Double, y: Double, alpha: Double) {
        ctx.save(); ctx.globalAlpha = alpha
        circle(x, y, 13.0, fill = g.color)
        ctx.globalAlpha = 0.7 * alpha
        circle(x, y, 13.0, stroke = "#000000", width = 1.5)
        ctx.globalAlpha = alpha
        text(g.letter, x, y, "#000000")
        ctx.restore()
    }

    private fun circle(x: Double, y: Double, r: Double, fill: String? = null, stroke: String? = null, width: Double = 1.0) {
        ctx.beginPath(); ctx.arc(x, y, r, 0.0, 2 * PI)
        if (fill != null) { ctx.fillStyle = fill; ctx.fill() }
        if (stroke != null) { ctx.strokeStyle = stroke; ctx.lineWidth = width; ctx.stroke() }
    }

    private fun text(t: String, x: Double, y: Double, color: String) {
        ctx.fillStyle = color
        ctx.font = "bold 12px system-ui, -apple-system, sans-serif"
        ctx.textAlign = CanvasTextAlign.CENTER
        ctx.textBaseline = CanvasTextBaseline.MIDDLE
        ctx.fillText(t, x, y + 0.5)
    }

    private fun grid() {
        ctx.strokeStyle = "rgba(255,255,255,0.08)"; ctx.lineWidth = 1.0
        for (i in 1 until 10) {
            val f = i / 10.0 * size
            ctx.beginPath(); ctx.moveTo(f, 0.0); ctx.lineTo(f, size); ctx.moveTo(0.0, f); ctx.lineTo(size, f); ctx.stroke()
        }
    }

    companion object {
        const val PRIMARY = "#F0B54A"
        private const val MAX_ZOOM = 6.0
        private const val HIT = 22.0
    }
}
