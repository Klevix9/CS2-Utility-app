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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.cs2lineups.core.Area
import app.cs2lineups.core.Grenade
import app.cs2lineups.core.Layout
import app.cs2lineups.core.Level
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.MapData
import app.cs2lineups.core.RadarProjection
import app.cs2lineups.core.Target
import app.cs2lineups.core.WorldPos

/**
 * Enhanced radar map with better visual elements and interactions.
 *
 * Browsing: a grenade icon on every landing spot (faded when nothing near
 * [me] can reach it). With a [selectedTarget], its throw spots show as
 * numbered markers with dashed lines to where the grenade lands.
 * Adding a lineup ([picking] = true): every tap is a map position.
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
) {
    val proj = RadarProjection(map.radar)
    val onLevel: (Lineup) -> Boolean = { l -> level == null || l.fromLevel(map.radar) == level }
    val shownTargets = targets.filter { t -> t.lineups.any(onLevel) }
    val shownOptions = options.filter(onLevel)
    val textMeasurer = rememberTextMeasurer()
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    // Pinch to zoom, drag to pan; markers keep their size so close spots separate when zoomed.
    var zoom by remember(map.id) { mutableFloatStateOf(1f) }
    var pan by remember(map.id) { mutableStateOf(Offset.Zero) }
    val state by rememberUpdatedState(
        EnhancedTapState(shownTargets, selectedTarget, shownOptions, picking, onMapTap, onTargetTap, onOptionTap)
    )

    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .background(MaterialTheme.colorScheme.surface)
            .clipToBounds(),
    ) {
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(map.id) {
                    detectTransformGestures { centroid, panBy, zoomBy, _ ->
                        val z = (zoom * zoomBy).coerceIn(1f, MAX_ZOOM)
                        val p = (pan - centroid) * (z / zoom) + centroid + panBy
                        zoom = z
                        pan = Offset(
                            p.x.coerceIn(size.width * (1 - z), 0f),
                            p.y.coerceIn(size.height * (1 - z), 0f),
                        )
                    }
                }
                .pointerInput(map.id) {
                    detectTapGestures { o ->
                        val s = state
                        fun px(p: WorldPos): Offset {
                            val (u, v) = proj.toRadar(p)
                            return Offset((u * size.width).toFloat(), (v * size.height).toFloat()) * zoom + pan
                        }
                        val c = (o - pan) / zoom
                        val world = proj.toWorld(c.x.toDouble() / size.width, c.y.toDouble() / size.height)
                        if (s.picking) {
                            s.onMapTap(world); return@detectTapGestures
                        }
                        val hit = 22.dp.toPx()
                        val option = s.options.minByOrNull { (px(it.from) - o).getDistance() }
                            ?.takeIf { (px(it.from) - o).getDistance() <= hit }
                        val target = s.targets.minByOrNull { (px(it.pos) - o).getDistance() }
                            ?.takeIf { (px(it.pos) - o).getDistance() <= hit }
                        when {
                            option != null -> s.onOptionTap(option)
                            target != null -> s.onTargetTap(target)
                            else -> s.onMapTap(world)
                        }
                    }
                },
        ) {
            fun at(p: WorldPos): Offset {
                val (u, v) = proj.toRadar(p)
                return Offset((u * size.width).toFloat(), (v * size.height).toFloat()) * zoom + pan
            }

            val layout = map.layout
            when {
                radarImage != null ->
                    drawImage(
                        radarImage,
                        dstOffset = IntOffset(pan.x.toInt(), pan.y.toInt()),
                        dstSize = IntSize((size.width * zoom).toInt(), (size.height * zoom).toInt()),
                    )
                layout != null -> drawLayout(layout, textMeasurer, primary, secondary, surfaceVariant, ::at)
                else -> drawEnhancedGrid()
            }

            me?.let {
                drawCircle(Color.White, 8.dp.toPx(), at(it))
                drawCircle(primary, 6.dp.toPx(), at(it), style = Stroke(2.dp.toPx()))
            }

            for (t in shownTargets) {
                if (t.id == selectedTarget?.id) continue
                val alpha = if (selectedTarget != null) 0.3f else if (reachable(t)) 1f else 0.35f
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

            if (draft.size == 2) {
                drawLine(primary.copy(alpha = 0.7f), at(draft[0]), at(draft[1]), strokeWidth = 3.dp.toPx())
            }
            draft.forEachIndexed { i, p ->
                if (i == 0) drawCircle(primary, 8.dp.toPx(), at(p))
                else drawCircle(primary, 12.dp.toPx(), at(p), style = Stroke(2.dp.toPx()))
            }
        }
        if (zoom > 1f) {
            TextButton(
                onClick = { zoom = 1f; pan = Offset.Zero },
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), MaterialTheme.shapes.small),
            ) { Text("Reset zoom") }
        }
        if (radarImage == null && map.layout == null) {
            Text(
                "No radar image yet: ☰ → Use my own radar image",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.6f),
                modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
            )
        }
    }
}

private const val MAX_ZOOM = 6f

private class EnhancedTapState(
    val targets: List<Target>,
    val selectedTarget: Target?,
    val options: List<Lineup>,
    val picking: Boolean,
    val onMapTap: (WorldPos) -> Unit,
    val onTargetTap: (Target) -> Unit,
    val onOptionTap: (Lineup) -> Unit,
)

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