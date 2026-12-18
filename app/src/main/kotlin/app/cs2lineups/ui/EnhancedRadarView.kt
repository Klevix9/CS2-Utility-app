package app.cs2lineups.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.cs2lineups.core.Area
import app.cs2lineups.core.CueCard
import app.cs2lineups.core.Grenade
import app.cs2lineups.core.Layout
import app.cs2lineups.core.Level
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.MapData
import app.cs2lineups.core.RadarProjection
import app.cs2lineups.core.Target
import app.cs2lineups.core.WorldPos

/** Zoom and pan of a radar, hoisted so the screen can float its own "Reset zoom" chip over it. */
class RadarZoom {
    var zoom by mutableFloatStateOf(1f)
    var pan by mutableStateOf(Offset.Zero)
    val zoomed: Boolean get() = zoom > 1.001f
    fun reset() { zoom = 1f; pan = Offset.Zero }
}

/**
 * The radar map.
 *
 * Browsing: a grenade icon on every landing spot (faded when nothing near
 * [me] can reach it). With a [selectedTarget], its throw spots show as
 * numbered markers with dashed lines to where the grenade lands.
 * With [cards] (from your position): each card is a trajectory from its
 * throw spot to a numbered marker where it lands; tapping a marker calls [onCardTap].
 * With [path] (Simple): the picked lineup, "Stand here" to "Lands: ...".
 * Adding a lineup ([picking] = true): every tap is a map position.
 * Pass [zoomState] to hoist zoom/pan (the caller then shows its own reset control).
 */
@Composable
fun EnhancedRadarView(
    map: MapData,
    radarImage: ImageBitmap?,
    targets: List<Target>,
    reachable: (Target) -> Boolean,
    selectedTarget: Target?,
    options: List<Lineup>,
    me: WorldPos?,
    picking: Boolean,
    draft: List<WorldPos>,
    onMapTap: (WorldPos) -> Unit,
    onTargetTap: (Target) -> Unit,
    onOptionTap: (Lineup) -> Unit,
    modifier: Modifier = Modifier,
    level: Level? = null,
    highlighted: Lineup? = null,
    cards: List<CueCard> = emptyList(),
    onCardTap: (Lineup) -> Unit = {},
    path: Lineup? = null,
    zoomState: RadarZoom? = null,
    zoomable: Boolean = true,
    quarterTurns: Int = 0,
) {
    val normalizedTurns = ((quarterTurns % 4) + 4) % 4
    val proj = RadarProjection(map.radar)
    val onLevel: (Lineup) -> Boolean = { l -> level == null || l.fromLevel(map.radar) == level }
    val shownTargets = targets.filter { t -> t.lineups.any(onLevel) }
    val shownOptions = options.filter(onLevel)
    val shownCards = cards.filter { onLevel(it.lineup) }
    val textMeasurer = rememberTextMeasurer()
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    // Pinch to zoom, drag to pan; markers keep their size so close spots separate when zoomed.
    val ownZoom = remember(map.id) { RadarZoom() }
    val z = zoomState ?: ownZoom
    val state by rememberUpdatedState(
        EnhancedTapState(shownTargets, selectedTarget, shownOptions, shownCards, picking, normalizedTurns, onMapTap, onTargetTap, onOptionTap, onCardTap)
    )

    val radarSummary = buildString {
        append(map.displayName)
        if (level != null) append(if (level == Level.LOWER) ", lower floor" else ", upper floor")
        append(". ")
        if (picking) {
            append(if (draft.isEmpty()) "Tap to pick throw spot." else "Tap to pick landing spot.")
        } else {
            append("${shownTargets.size} landing spot${if (shownTargets.size == 1) "" else "s"} shown")
            selectedTarget?.let { append(", selected ${it.name} with ${shownOptions.size} throw options") }
            if (me != null) append(", your position is marked")
            append(". Tap the radar or use the selectable list below.")
        }
    }

    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .background(MaterialTheme.colorScheme.surface)
            .clipToBounds()
            .semantics {
                contentDescription = radarSummary
                if (zoomable && z.zoomed) {
                    customActions = listOf(CustomAccessibilityAction("Reset radar zoom") { z.reset(); true })
                }
            },
    ) {
        Canvas(
            Modifier
                .fillMaxSize()
                .then(
                    if (!zoomable) Modifier
                    else Modifier.pointerInput(map.id, z) {
                        detectTransformGestures { centroid, panBy, zoomBy, _ ->
                            val zNew = (z.zoom * zoomBy).coerceIn(1f, MAX_ZOOM)
                            val p = (z.pan - centroid) * (zNew / z.zoom) + centroid + panBy
                            z.zoom = zNew
                            z.pan = Offset(
                                p.x.coerceIn(size.width * (1 - zNew), 0f),
                                p.y.coerceIn(size.height * (1 - zNew), 0f),
                            )
                        }
                    }
                )
                .pointerInput(map.id, z) {
                    detectTapGestures { o ->
                        val s = state
                        fun px(p: WorldPos): Offset {
                            val (u, v) = proj.toRadar(p, s.quarterTurns)
                            return Offset((u * size.width).toFloat(), (v * size.height).toFloat()) * z.zoom + z.pan
                        }
                        val c = (o - z.pan) / z.zoom
                        val world = proj.toWorld(c.x.toDouble() / size.width, c.y.toDouble() / size.height, s.quarterTurns)
                        if (s.picking) {
                            s.onMapTap(world); return@detectTapGestures
                        }
                        val hit = 22.dp.toPx()
                        val card = cardMarkers(s.cards, ::px, MARKER_GAP.dp.toPx())
                            .minByOrNull { (it.second - o).getDistance() }
                            ?.takeIf { (it.second - o).getDistance() <= hit }?.first
                        val option = s.options.minByOrNull { (px(it.from) - o).getDistance() }
                            ?.takeIf { (px(it.from) - o).getDistance() <= hit }
                        val target = s.targets.minByOrNull { (px(it.pos) - o).getDistance() }
                            ?.takeIf { (px(it.pos) - o).getDistance() <= hit }
                        when {
                            card != null -> s.onCardTap(card.lineup)
                            option != null -> s.onOptionTap(option)
                            target != null -> s.onTargetTap(target)
                            else -> s.onMapTap(world)
                        }
                    }
                },
        ) {
            val zoom = z.zoom
            val pan = z.pan
            fun at(p: WorldPos): Offset {
                val (u, v) = proj.toRadar(p, normalizedTurns)
                return Offset((u * size.width).toFloat(), (v * size.height).toFloat()) * zoom + pan
            }

            val layout = map.layout
            when {
                radarImage != null -> {
                    val imgW = size.width * zoom
                    val imgH = size.height * zoom
                    if (normalizedTurns == 0) {
                        drawImage(
                            radarImage,
                            dstOffset = IntOffset(pan.x.toInt(), pan.y.toInt()),
                            dstSize = IntSize(imgW.toInt(), imgH.toInt()),
                        )
                    } else {
                        withTransform({
                            translate(pan.x + imgW / 2f, pan.y + imgH / 2f)
                            rotate(degrees = normalizedTurns * 90f, pivot = Offset.Zero)
                            translate(-imgW / 2f, -imgH / 2f)
                        }) {
                            drawImage(
                                radarImage,
                                dstOffset = IntOffset.Zero,
                                dstSize = IntSize(imgW.toInt(), imgH.toInt()),
                            )
                        }
                    }
                }
                layout != null -> drawLayout(layout, textMeasurer, primary, secondary, surfaceVariant, ::at)
                else -> drawEnhancedGrid()
            }

            val dimmed = selectedTarget != null || shownCards.isNotEmpty()
            for (t in shownTargets) {
                if (t.id == selectedTarget?.id) continue
                val alpha = if (dimmed) 0.3f else if (reachable(t)) 1f else 0.35f
                drawGrenadeIcon(textMeasurer, t.grenade, at(t.pos), alpha)
            }

            selectedTarget?.let { t ->
                val c = t.grenade.color
                options.forEachIndexed { i, l ->
                    if (!onLevel(l)) return@forEachIndexed
                    drawLine(
                        c.copy(alpha = 0.9f), at(l.from), at(t.pos), strokeWidth = 2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)),
                    )
                    drawCircle(if (l.id == highlighted?.id) c else Color.White, 13.dp.toPx(), at(l.from))
                    drawCircle(c, 13.dp.toPx(), at(l.from), style = Stroke(2.dp.toPx()))
                    drawCentredText(textMeasurer, "${i + 1}", at(l.from), Color.Black)
                }
                drawCircle(Color.White, 19.dp.toPx(), at(t.pos), style = Stroke(2.dp.toPx()))
                drawGrenadeIcon(textMeasurer, t.grenade, at(t.pos), 1f)
            }

            // Trajectories: throw spot -> numbered landing marker, solid for smokes, dashed otherwise.
            if (shownCards.isNotEmpty()) {
                val markers = cardMarkers(shownCards, ::at, MARKER_GAP.dp.toPx())
                for ((card, end) in markers) {
                    val l = card.lineup
                    val c = l.grenade.color
                    drawLine(
                        c.copy(alpha = 0.85f), at(l.from), end, strokeWidth = 2.dp.toPx(),
                        pathEffect = if (l.grenade == Grenade.SMOKE) null else PathEffect.dashPathEffect(floatArrayOf(12f, 8f)),
                    )
                    drawCircle(c, 4.dp.toPx(), at(l.from))
                }
                for ((card, end) in markers) {
                    val c = card.lineup.grenade.color
                    val sel = card.lineup.id == highlighted?.id
                    drawCircle(c, 11.dp.toPx(), end)
                    drawCircle(
                        if (sel) Color.White else Color.Black.copy(alpha = 0.7f), 11.dp.toPx(), end,
                        style = Stroke((if (sel) 2.5f else 1.5f).dp.toPx()),
                    )
                    drawCentredText(textMeasurer, "${card.number}", end, Color.Black)
                }
            }

            // Simple: the picked lineup, from "Stand here" to where it lands.
            path?.let { l ->
                val a = at(l.from)
                val b = at(l.target)
                drawLine(
                    secondary, a, b, strokeWidth = 3.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f)),
                )
                drawCircle(secondary, 7.dp.toPx(), a)
                drawCircle(Color.White, 7.dp.toPx(), a, style = Stroke(2.dp.toPx()))
                drawGrenadeIcon(textMeasurer, l.grenade, b, 1f)
                drawLabel(textMeasurer, "Stand here", a + Offset(0f, -22.dp.toPx()), secondary)
                drawLabel(textMeasurer, "Lands: ${l.targetName}", b + Offset(0f, -26.dp.toPx()), l.grenade.color)
            }

            me?.let {
                drawCircle(Color.White, 8.dp.toPx(), at(it))
                drawCircle(primary, 6.dp.toPx(), at(it), style = Stroke(2.dp.toPx()))
            }

            if (draft.size == 2) {
                drawLine(primary.copy(alpha = 0.7f), at(draft[0]), at(draft[1]), strokeWidth = 3.dp.toPx())
            }
            draft.forEachIndexed { i, p ->
                if (i == 0) drawCircle(primary, 8.dp.toPx(), at(p))
                else drawCircle(primary, 12.dp.toPx(), at(p), style = Stroke(2.dp.toPx()))
            }
        }
        if (zoomState == null && zoomable && z.zoomed) {
            TextButton(
                onClick = { z.reset() },
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), MaterialTheme.shapes.small),
            ) { Text("Reset zoom") }
        }
        if (radarImage == null && map.layout == null) {
            Text(
                "No radar image yet: Menu, Settings, Use my own image",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.6f),
                modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
            )
        }
    }
}

private const val MAX_ZOOM = 6f
/** Minimum distance (dp) between two numbered landing markers. */
private const val MARKER_GAP = 24

/**
 * Where each card's numbered marker goes: on its landing spot, or, when an earlier
 * marker is already there (two throws to one spot), stepped back along its own line.
 */
private fun cardMarkers(cards: List<CueCard>, at: (WorldPos) -> Offset, gap: Float): List<Pair<CueCard, Offset>> {
    val placed = mutableListOf<Pair<CueCard, Offset>>()
    for (c in cards) {
        val end = at(c.lineup.target)
        val back = at(c.lineup.from) - end
        val len = back.getDistance()
        var p = end
        var k = 0
        while (k < 6 && placed.any { (it.second - p).getDistance() < gap }) {
            k++
            p = if (len > 0f) end + back * (gap * k / len) else end + Offset(gap * k, 0f)
        }
        placed += c to p
    }
    return placed
}

private class EnhancedTapState(
    val targets: List<Target>,
    val selectedTarget: Target?,
    val options: List<Lineup>,
    val cards: List<CueCard>,
    val picking: Boolean,
    val quarterTurns: Int,
    val onMapTap: (WorldPos) -> Unit,
    val onTargetTap: (Target) -> Unit,
    val onOptionTap: (Lineup) -> Unit,
    val onCardTap: (Lineup) -> Unit,
)

/** A short label on a dark rounded backing, centred on [center] and kept inside the radar. */
private fun DrawScope.drawLabel(tm: TextMeasurer, text: String, center: Offset, color: Color) {
    val layout = tm.measure(text, TextStyle(color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold))
    val pad = 4.dp.toPx()
    val w = layout.size.width + pad * 2
    val h = layout.size.height + pad
    val topLeft = Offset(
        (center.x - w / 2f).coerceIn(0f, (size.width - w).coerceAtLeast(0f)),
        (center.y - h / 2f).coerceIn(0f, (size.height - h).coerceAtLeast(0f)),
    )
    drawRoundRect(
        color = Color.Black.copy(alpha = 0.75f),
        topLeft = topLeft,
        size = Size(w, h),
        cornerRadius = CornerRadius(4.dp.toPx()),
    )
    drawText(layout, topLeft = topLeft + Offset(pad, pad / 2f))
}

private fun DrawScope.drawGrenadeIcon(tm: TextMeasurer, g: Grenade, at: Offset, alpha: Float) {
    drawCircle(g.color.copy(alpha = alpha), 13.dp.toPx(), at)
    drawCircle(Color.Black.copy(alpha = 0.7f * alpha), 13.dp.toPx(), at, style = Stroke(1.5.dp.toPx()))
    drawCentredText(tm, g.letter, at, Color.Black.copy(alpha = alpha))
}

private fun DrawScope.drawCentredText(tm: TextMeasurer, text: String, at: Offset, color: Color) {
    val layout = tm.measure(text, TextStyle(color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold))
    drawText(layout, topLeft = at - Offset(layout.size.width / 2f, layout.size.height / 2f))
}

/** Draws the original schematic map with enhanced visual elements. */
internal fun DrawScope.drawLayout(
    layout: Layout, tm: TextMeasurer,
    primary: Color, secondary: Color, surfaceVariant: Color,
    at: (WorldPos) -> Offset,
) {
    fun path(a: Area) = Path().apply {
        a.points.forEachIndexed { i, p -> val o = at(p); if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) }
        close()
    }
    val corner = PathEffect.cornerPathEffect(8.dp.toPx())
    // Soft outline first so the joined floor reads as one shape.
    for (a in layout.areas) drawPath(path(a), surfaceVariant.copy(alpha = 0.6f), style = Stroke(8.dp.toPx(), pathEffect = corner))
    for (a in layout.areas) {
        val fill = when (a.kind) {
            "site" -> primary.copy(alpha = 0.15f)
            "spawn" -> secondary.copy(alpha = 0.2f)
            else -> surfaceVariant.copy(alpha = 0.3f)
        }
        drawPath(path(a), fill)
    }
    for (a in layout.areas.filter { it.kind == "site" }) {
        drawPath(path(a), primary.copy(alpha = 0.45f), style = Stroke(2.dp.toPx(), pathEffect = corner))
    }
    val style = TextStyle(color = Color.White.copy(alpha = 0.7f), fontSize = 10.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.8.sp)
    for (c in layout.callouts) {
        val l = tm.measure(c.name.uppercase(), style)
        drawText(l, topLeft = at(c.pos) - Offset(l.size.width / 2f, l.size.height / 2f))
    }
}

private fun DrawScope.drawEnhancedGrid() {
    val lines = 10
    for (i in 1 until lines) {
        val f = i / lines.toFloat()
        drawLine(Color.White.copy(alpha = 0.08f), Offset(f * size.width, 0f), Offset(f * size.width, size.height))
        drawLine(Color.White.copy(alpha = 0.08f), Offset(0f, f * size.height), Offset(size.width, f * size.height))
    }
}