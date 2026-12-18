package app.cs2lineups.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.cs2lineups.core.Grenade

private val smokePath = Path().apply {
    // Cloud puff + flat base in a 24x24 viewbox.
    moveTo(6.5f, 18f)
    lineTo(17.7f, 18f)
    cubicTo(19.9f, 18f, 21.6f, 16.2f, 21.5f, 14f)
    cubicTo(21.4f, 12.1f, 20.0f, 10.7f, 18.25f, 10.44f)
    cubicTo(17.6f, 7.2f, 14.8f, 5f, 11.5f, 5.5f)
    cubicTo(9.4f, 5.8f, 7.9f, 7.1f, 7.4f, 8.75f)
    cubicTo(4.7f, 9.0f, 2.8f, 11.3f, 2.8f, 13.8f)
    cubicTo(2.8f, 16.1f, 4.4f, 18f, 6.5f, 18f)
    close()
}

private val flashPath = Path().apply {
    // 8-point flashbang starburst in a 24x24 viewbox.
    val pts = listOf(
        12f to 2f,
        13.8f to 8.2f,
        18.8f to 5.2f,
        15.8f to 10.2f,
        22f to 12f,
        15.8f to 13.8f,
        18.8f to 18.8f,
        13.8f to 15.8f,
        12f to 22f,
        10.2f to 15.8f,
        5.2f to 18.8f,
        8.2f to 13.8f,
        2f to 12f,
        8.2f to 10.2f,
        5.2f to 5.2f,
        10.2f to 8.2f,
    )
    pts.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x, y) else lineTo(x, y) }
    close()
}

private val molotovPath = Path().apply {
    fillType = PathFillType.EvenOdd
    // Outer flame silhouette.
    moveTo(13.5f, 2.5f)
    cubicTo(13.9f, 6.2f, 10.5f, 7.8f, 10.2f, 10.6f)
    cubicTo(9.1f, 9.8f, 8.7f, 8.4f, 8.9f, 7.0f)
    cubicTo(6.4f, 8.9f, 5.0f, 11.7f, 5.0f, 14.3f)
    cubicTo(5.0f, 18.3f, 8.1f, 21.5f, 12.0f, 21.5f)
    cubicTo(15.9f, 21.5f, 19.0f, 18.3f, 19.0f, 14.3f)
    cubicTo(19.0f, 10.3f, 16.8f, 5.6f, 13.5f, 2.5f)
    close()
    // Inner cutout.
    moveTo(12.0f, 19.0f)
    cubicTo(10.1f, 19.0f, 8.7f, 17.6f, 8.7f, 15.8f)
    cubicTo(8.7f, 14.4f, 9.5f, 13.4f, 10.8f, 12.6f)
    cubicTo(10.9f, 13.8f, 11.7f, 14.4f, 12.4f, 14.5f)
    cubicTo(12.1f, 12.8f, 13.1f, 11.2f, 14.3f, 10.2f)
    cubicTo(15.1f, 11.6f, 15.5f, 13.5f, 15.5f, 15.2f)
    cubicTo(15.5f, 17.4f, 13.9f, 19.0f, 12.0f, 19.0f)
    close()
}

private val hePath = Path().apply {
    fillType = PathFillType.EvenOdd
    // Lever + collar + frag body.
    moveTo(9.5f, 4.5f)
    lineTo(15.6f, 4.5f)
    lineTo(19.0f, 7.8f)
    lineTo(17.6f, 9.2f)
    lineTo(15.0f, 6.8f)
    lineTo(14.0f, 6.8f)
    lineTo(14.0f, 8.4f)
    cubicTo(16.4f, 9.1f, 18.0f, 11.5f, 18.0f, 14.4f)
    cubicTo(18.0f, 18.1f, 15.4f, 21.0f, 12.0f, 21.0f)
    cubicTo(8.6f, 21.0f, 6.0f, 18.1f, 6.0f, 14.4f)
    cubicTo(6.0f, 11.5f, 7.6f, 9.1f, 10.0f, 8.4f)
    lineTo(10.0f, 6.8f)
    lineTo(9.5f, 6.8f)
    close()
    // Pull ring outer & inner cutout.
    addOval(Rect(5.3f, 5.4f, 9.1f, 9.2f))
    addOval(Rect(6.4f, 6.5f, 8.0f, 8.1f))
}

private fun pathFor(g: Grenade): Path = when (g) {
    Grenade.SMOKE -> smokePath
    Grenade.FLASH -> flashPath
    Grenade.HE -> hePath
    Grenade.MOLOTOV -> molotovPath
}

fun DrawScope.drawGrenadeGlyph(g: Grenade, center: Offset, glyphSize: Float, color: Color) {
    val s = glyphSize / 24f
    withTransform({
        translate(center.x - 12f * s, center.y - 12f * s)
        scale(s, s, pivot = Offset.Zero)
    }) {
        drawPath(pathFor(g), color = color)
    }
}

fun DrawScope.drawGrenadeMarker(
    g: Grenade,
    at: Offset,
    alpha: Float,
    radius: Float = 14.dp.toPx(),
) {
    val bg = Color(0xFF11100E)
    drawCircle(g.color.copy(alpha = alpha), radius, at)
    drawCircle(bg.copy(alpha = 0.85f * alpha), radius, at, style = Stroke(1.75.dp.toPx()))
    drawGrenadeGlyph(g, at, radius * 1.35f, bg.copy(alpha = alpha))
}

@Composable
fun GrenadeIcon(
    grenade: Grenade,
    modifier: Modifier = Modifier,
    tint: Color = grenade.color,
    size: Dp = 18.dp,
) {
    Canvas(modifier.size(size)) {
        drawGrenadeGlyph(grenade, Offset(this.size.width / 2f, this.size.height / 2f), this.size.minDimension, tint)
    }
}
