package app.cs2lineups.ui

import android.provider.Settings
import android.widget.VideoView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.cs2lineups.core.Lineup
import app.cs2lineups.core.LineupSteps
import app.cs2lineups.core.MapData
import app.cs2lineups.core.RadarProjection
import app.cs2lineups.core.WorldPos
import kotlinx.coroutines.delay
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

private val DURATIONS = intArrayOf(6000, 4500, 4500)
private const val AIM_LOCK = 0.7f
private const val THROW_CUE = 0.45f
private val accent = Color(0xFFEF9F27)
private val player = Color(0xFF5DCAA5)
private val crosshair = Color(0xFF5DFF8A)

private fun ease(t: Float) = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

/**
 * Walks the player through a lineup in three steps: walk to the spot (radar),
 * aim (the aim screenshot, crosshair centred on the landmark), throw (cue, then
 * the arc on the radar, or the lineup's video). With [animate] off, or the
 * system's animations turned off, every step shows as its final still.
 */
@Composable
fun LineupWalkthrough(
    l: Lineup,
    map: MapData,
    radarImage: ImageBitmap?,
    me: WorldPos?,
    aimImage: ImageBitmap?,
    videoPath: String?,
    animate: Boolean,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val moving = animate && remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
    }
    var step by remember { mutableIntStateOf(0) }
    var replay by remember { mutableIntStateOf(0) }
    var fullscreenAim by remember { mutableStateOf(false) }
    val progress = remember { Animatable(0f) }
    LaunchedEffect(step, replay, moving) {
        progress.snapTo(if (moving) 0f else 1f)
        if (!moving) return@LaunchedEffect
        progress.animateTo(1f, tween(DURATIONS[step], easing = LinearEasing))
        delay(1200)
        if (step < 2) step++
    }
    val k = progress.value
    val tm = rememberTextMeasurer()
    val scheme = MaterialTheme.colorScheme
    val proj = remember(map.id) { RadarProjection(map.radar) }
    val instructions = LineupSteps.of(l, map.radar)
    val near = me?.let { m -> map.layout?.callouts?.minByOrNull { it.pos.distanceTo(m) }?.name }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.safeDrawingPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(l.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Close") }
            }
            ChoiceChips(listOf(0, 1, 2), step, { listOf("1 Walk", "2 Aim", "3 Throw")[it] }, { step = it })

            // Takes the height the controls leave, so landscape keeps captions and buttons on screen.
            Box(
                Modifier.weight(1f, fill = false).fillMaxWidth().aspectRatio(4f / 3f, matchHeightConstraintsFirst = true).clip(MaterialTheme.shapes.medium).background(Palette.ground).clipToBounds(),
            ) {
                when {
                    step == 0 -> Canvas(Modifier.fillMaxSize()) { walk(l, map, proj, radarImage, me, tm, scheme, k) }
                    step == 1 && aimImage != null -> Canvas(
                        Modifier
                            .fillMaxSize()
                            .clickable(onClickLabel = "Open aim screenshot fullscreen") { fullscreenAim = true },
                    ) { aim(l, aimImage, tm, k) }
                    step == 1 -> NoScreenshot(l)
                    videoPath != null -> ThrowVideo(videoPath)
                    else -> Canvas(Modifier.fillMaxSize()) { throwArc(l, map, proj, radarImage, aimImage, tm, scheme, k) }
                }
            }

            Text(
                when (step) {
                    0 -> if (me != null && k < 0.5f && near != l.fromName) "You're near ${near ?: "your spot"}. Walk to ${l.fromName}."
                    else instructions[0].detail.orEmpty()
                    1 -> when {
                        aimImage == null -> instructions[1].detail.orEmpty()
                        k < AIM_LOCK -> "Find: ${LineupSteps.aimText(l)}"
                        else -> "Aim locked: ${LineupSteps.aimText(l)}"
                    }
                    else -> instructions[2].detail.orEmpty() + "\nLands on ${l.targetName}."
                },
                style = MaterialTheme.typography.bodyLarge,
            )
            val showCue = step == 2 || (step == 1 && (k >= AIM_LOCK || aimImage == null))
            if (showCue) {
                val hi = if (step == 2 && moving && videoPath == null && k < THROW_CUE) (k / THROW_CUE * 3).toInt().coerceAtMost(2) else -1
                ThrowCue(l, hi)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (moving) TextButton(onClick = { replay++ }) { Text("Replay") }
                if (step < 2) Button(onClick = { step++ }) { Text("Next") }
            }
        }
        if (fullscreenAim && aimImage != null) {
            FullscreenImageViewer(
                image = aimImage,
                title = "${l.title} — Aim point",
                onClose = { fullscreenAim = false },
            )
        }
    }
}

/** Stance, movement and click as badges; [highlight] lights one up in order during the throw. */
@Composable
private fun ThrowCue(l: Lineup, highlight: Int) {
    val parts = listOf(l.stance.label, l.movement.label, l.click.label.substringBefore(" ("))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        parts.forEachIndexed { i, t ->
            val on = i == highlight
            Text(
                t,
                color = if (on) Color(0xFF2B1A02) else MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .background(if (on) accent else MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun NoScreenshot(l: Lineup) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(
            "${LineupSteps.aimText(l)}\n\nAim screenshot not added yet.",
            color = Color.White.copy(alpha = 0.8f),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun ThrowVideo(path: String) {
    AndroidView(
        factory = { ctx ->
            VideoView(ctx).apply {
                setOnPreparedListener { it.isLooping = true; it.setVolume(0f, 0f); start() }
                setVideoPath(path)
            }
        },
        onRelease = { it.stopPlayback() },
        modifier = Modifier.fillMaxSize(),
    )
}

/** Maps world positions to the canvas for a camera centred on (cu, cv) radar units, [s] px per radar width. */
private fun DrawScope.radar(
    map: MapData, proj: RadarProjection, radarImage: ImageBitmap?, tm: TextMeasurer, scheme: ColorScheme,
    cu: Float, cv: Float, s: Float,
): (WorldPos) -> Offset {
    val at = { p: WorldPos ->
        val (u, v) = proj.toRadar(p)
        Offset((u.toFloat() - cu) * s + size.width / 2, (v.toFloat() - cv) * s + size.height / 2)
    }
    val origin = at(proj.toWorld(0.0, 0.0))
    when {
        radarImage != null -> drawImage(
            radarImage,
            dstOffset = IntOffset(origin.x.roundToInt(), origin.y.roundToInt()),
            dstSize = IntSize(s.roundToInt(), s.roundToInt()),
        )
        map.layout != null -> drawLayout(map.layout!!, tm, scheme.primary, scheme.secondary, scheme.surfaceVariant, at)
    }
    return at
}

private fun DrawScope.playerDot(at: Offset, angle: Float) {
    drawCircle(player, 8.dp.toPx(), at)
    drawLine(player, at, at + Offset(cos(angle), sin(angle)) * 22.dp.toPx(), strokeWidth = 3.dp.toPx())
}

private fun angle(from: Offset, to: Offset) = atan2(to.y - from.y, to.x - from.x)

private fun DrawScope.label(tm: TextMeasurer, text: String, at: Offset, color: Color = Color.White) {
    val layout = tm.measure(
        text, TextStyle(color = color, fontSize = 13.sp, fontWeight = FontWeight.Medium),
        constraints = Constraints(maxWidth = (size.width * 0.6f).toInt()),
    )
    val x = at.x.coerceIn(4f, size.width - layout.size.width - 12f)
    val y = at.y.coerceIn(4f, size.height - layout.size.height - 12f)
    drawRect(Color.Black.copy(alpha = 0.7f), Offset(x - 6f, y - 4f), androidx.compose.ui.geometry.Size(layout.size.width + 12f, layout.size.height + 8f))
    drawText(layout, topLeft = Offset(x, y))
}

/** Step 1: walk from where you tapped to the throw spot, then zoom in on it. */
private fun DrawScope.walk(
    l: Lineup, map: MapData, proj: RadarProjection, radarImage: ImageBitmap?, me: WorldPos?,
    tm: TextMeasurer, scheme: ColorScheme, k: Float,
) {
    val full = size.minDimension
    // Without a known start there is nothing to walk: go straight to the zoom.
    val walkK = if (me == null) 1f else ease(k / 0.45f)
    val zoomK = if (me == null) ease(k / 0.3f) else ease((k - 0.5f) / 0.25f)
    val (fu, fv) = proj.toRadar(l.from)
    val at = radar(
        map, proj, radarImage, tm, scheme,
        lerp(0.5f, fu.toFloat(), zoomK), lerp(0.5f, fv.toFloat(), zoomK), lerp(full, full * 4f, zoomK),
    )
    val spot = at(l.from)
    val target = at(l.target)
    // shortcut: straight line from your tap to the spot, no pathfinding through walls; upgrade if routes get confusing.
    val pos = me?.let { val m = at(it); Offset(lerp(m.x, spot.x, walkK), lerp(m.y, spot.y, walkK)) } ?: spot
    me?.let {
        drawLine(accent, at(it), spot, strokeWidth = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)))
    }
    drawCircle(accent, 13.dp.toPx(), spot, style = Stroke(2.dp.toPx()))
    drawLine(accent.copy(alpha = 0.5f), spot, target, strokeWidth = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 10f)))
    playerDot(pos, if (walkK < 1f && me != null) angle(at(me), spot) else angle(spot, target))
    if (zoomK >= 1f) label(tm, "Stand here, face ${l.targetName}", spot + Offset(18.dp.toPx(), -8.dp.toPx()), accent)
}

/** Step 2: pan the screenshot until the crosshair (screenshot centre) sits on the landmark. */
private fun DrawScope.aim(l: Lineup, image: ImageBitmap, tm: TextMeasurer, k: Float) {
    // shortcut: the aim point is the screenshot centre, since it's taken while lined up; store a point if players crop theirs.
    val sc = max(size.width / image.width, size.height / image.height) * 1.35f
    val e = ease(k / AIM_LOCK)
    val ox = lerp(size.width * 0.14f, 0f, e)
    val oy = lerp(size.height * 0.12f, 0f, e)
    val w = image.width * sc
    val h = image.height * sc
    drawImage(
        image,
        dstOffset = IntOffset((size.width / 2 - w / 2 + ox).roundToInt(), (size.height / 2 - h / 2 + oy).roundToInt()),
        dstSize = IntSize(w.roundToInt(), h.roundToInt()),
    )
    val c = center
    if (k < AIM_LOCK) {
        val mark = c + Offset(ox, oy)
        drawCircle(accent, 14.dp.toPx(), mark, style = Stroke(2.dp.toPx()))
        drawLine(accent, mark + Offset(10.dp.toPx(), 10.dp.toPx()), mark + Offset(40.dp.toPx(), 36.dp.toPx()), strokeWidth = 2.dp.toPx())
        label(tm, LineupSteps.aimText(l), mark + Offset(40.dp.toPx(), 36.dp.toPx()))
    } else {
        magnifier(image, sc)
    }
    crosshairAt(c, 1f)
}

private fun DrawScope.crosshairAt(c: Offset, scale: Float) {
    val a = 4.dp.toPx() * scale
    val b = 12.dp.toPx() * scale
    for ((dx, dy) in listOf(1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f)) {
        drawLine(crosshair, c + Offset(dx * a, dy * a), c + Offset(dx * b, dy * b), strokeWidth = 2.dp.toPx())
    }
}

/** A 3x close-up of the screenshot around the crosshair, top right. */
private fun DrawScope.magnifier(image: ImageBitmap, sc: Float) {
    val r = size.minDimension * 0.18f
    val mc = Offset(size.width - r - 12.dp.toPx(), r + 12.dp.toPx())
    val m = sc * 3f
    val src = (2 * r / m).roundToInt().coerceAtLeast(1)
    val circle = Path().apply { addOval(androidx.compose.ui.geometry.Rect(mc, r)) }
    clipPath(circle) {
        drawImage(
            image,
            srcOffset = IntOffset((image.width / 2 - src / 2).coerceAtLeast(0), (image.height / 2 - src / 2).coerceAtLeast(0)),
            srcSize = IntSize(src.coerceAtMost(image.width), src.coerceAtMost(image.height)),
            dstOffset = IntOffset((mc.x - r).roundToInt(), (mc.y - r).roundToInt()),
            dstSize = IntSize((2 * r).roundToInt(), (2 * r).roundToInt()),
        )
    }
    drawCircle(accent, r, mc, style = Stroke(2.dp.toPx()))
    crosshairAt(mc, 1.5f)
}

/** Step 3: the jump/click cue over the aim view, then the grenade's arc on the radar. */
private fun DrawScope.throwArc(
    l: Lineup, map: MapData, proj: RadarProjection, radarImage: ImageBitmap?, aimImage: ImageBitmap?,
    tm: TextMeasurer, scheme: ColorScheme, k: Float,
) {
    if (k < THROW_CUE && aimImage != null) {
        aim(l, aimImage, tm, 1f)
        return
    }
    val at = radar(map, proj, radarImage, tm, scheme, 0.5f, 0.5f, size.minDimension)
    val a = at(l.from)
    val b = at(l.target)
    playerDot(a, angle(a, b))
    // Bow the path sideways so it reads as a throw rather than a walk.
    val ctrl = (a + b) / 2f + Offset(-(b.y - a.y), b.x - a.x) * 0.2f
    fun bezier(t: Float) = a * ((1 - t) * (1 - t)) + ctrl * (2 * (1 - t) * t) + b * (t * t)
    val j = if (aimImage == null) ease(k / 0.9f) else ease((k - THROW_CUE) / 0.45f)
    val path = Path().apply {
        moveTo(a.x, a.y)
        var t = 0f
        while (t < j) { t = (t + 0.03f).coerceAtMost(j); val p = bezier(t); lineTo(p.x, p.y) }
    }
    drawPath(path, Color.White, style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 10f))))
    drawCircle(Color.White, 5.dp.toPx(), bezier(j))
    if (k > 0.9f) drawCircle(l.grenade.color.copy(alpha = 0.6f), lerp(6f, 26f, ease((k - 0.9f) / 0.1f)).dp.toPx(), b)
}
