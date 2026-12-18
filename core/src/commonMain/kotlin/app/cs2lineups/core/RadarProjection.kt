package app.cs2lineups.core

import kotlin.math.abs

/** Converts between world units and radar coordinates (0..1 normalized, top-left origin). */
class RadarProjection(private val radar: Radar) {
    private val sizeWorld = radar.scale * radar.sizePx

    /** World position to normalized radar position (0..1 on both axes). */
    fun toRadar(pos: WorldPos): Pair<Double, Double> =
        (pos.x - radar.posX) / sizeWorld to (radar.posY - pos.y) / sizeWorld

    /** World position to rotated normalized radar position (0..1 on both axes). */
    fun toRadar(pos: WorldPos, quarterTurns: Int): Pair<Double, Double> {
        val (u, v) = toRadar(pos)
        return RadarOrientation.rotate(u, v, quarterTurns)
    }

    /** Normalized radar position (0..1) to world position. */
    fun toWorld(u: Double, v: Double): WorldPos =
        WorldPos(radar.posX + u * sizeWorld, radar.posY - v * sizeWorld)

    /** Rotated normalized radar position (0..1) to world position. */
    fun toWorld(u: Double, v: Double, quarterTurns: Int): WorldPos {
        val (ru, rv) = RadarOrientation.unrotate(u, v, quarterTurns)
        return toWorld(ru, rv)
    }

    /** Converts a distance on the radar (normalized) to world units. */
    fun radarDistanceToWorld(d: Double): Double = d * sizeWorld
}

/** Side-based radar orientation helpers so T vs CT views keep the opposing spawn/sites at the bottom. */
object RadarOrientation {
    /**
     * Clockwise 90-degree turns for [map] when filtering by [side]:
     * - [Side.T]: CT spawn side rotated to the bottom of the radar.
     * - [Side.CT]: T spawn side rotated to the bottom of the radar.
     * - `null` or [Side.BOTH]: default upright orientation (`0`).
     */
    fun quarterTurns(map: MapData, side: Side?): Int {
        if (side == null || side == Side.BOTH) return 0
        val ctAtBottom = ctAtBottomTurns(map)
        return when (side) {
            Side.T -> ctAtBottom
            Side.CT -> (ctAtBottom + 2) % 4
            Side.BOTH -> 0
        }
    }

    fun rotate(u: Double, v: Double, quarterTurns: Int): Pair<Double, Double> = when (normalizeTurns(quarterTurns)) {
        1 -> (1.0 - v) to u
        2 -> (1.0 - u) to (1.0 - v)
        3 -> v to (1.0 - u)
        else -> u to v
    }

    fun unrotate(u: Double, v: Double, quarterTurns: Int): Pair<Double, Double> {
        val turns = normalizeTurns(quarterTurns)
        return rotate(u, v, (4 - turns) % 4)
    }

    private fun normalizeTurns(quarterTurns: Int): Int = ((quarterTurns % 4) + 4) % 4

    private fun ctAtBottomTurns(map: MapData): Int {
        when (map.id) {
            "de_dust2", "de_ancient", "de_anubis" -> return 2
            "de_cache", "de_mirage" -> return 3
            "de_nuke", "de_inferno" -> return 1
        }
        val proj = RadarProjection(map.radar)
        val ctPoints = map.lineups.filter { "ct spawn" in it.fromName.lowercase() }
            .ifEmpty { map.lineups.filter { it.side == Side.CT } }
        val tPoints = map.lineups.filter {
            val fn = it.fromName.lowercase()
            "t spawn" in fn && "ct spawn" !in fn
        }.ifEmpty { map.lineups.filter { it.side == Side.T } }
        if (ctPoints.isEmpty() || tPoints.isEmpty()) return 0

        val ctAvg = averageRadarPos(proj, ctPoints)
        val tAvg = averageRadarPos(proj, tPoints)
        val dx = ctAvg.first - tAvg.first
        val dy = ctAvg.second - tAvg.second
        return if (abs(dy) >= abs(dx)) {
            if (dy >= 0.0) 0 else 2
        } else {
            if (dx >= 0.0) 1 else 3
        }
    }

    private fun averageRadarPos(proj: RadarProjection, lineups: List<Lineup>): Pair<Double, Double> {
        var sumU = 0.0
        var sumV = 0.0
        for (l in lineups) {
            val (u, v) = proj.toRadar(l.from)
            sumU += u
            sumV += v
        }
        return (sumU / lineups.size) to (sumV / lineups.size)
    }
}
