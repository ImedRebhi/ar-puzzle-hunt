package com.arpuzzlehunt.core

import kotlin.math.*
import kotlin.random.Random

/**
 * Deterministic placement: both phones run this on the same [HuntConfig] and get the same pieces.
 * Both phones must run the same build; [Protocol.VERSION] is checked on join.
 */
object PieceGenerator {
    fun minStartDistance(radiusM: Int): Double = max(15.0, radiusM * 0.2)

    fun minSpacing(radiusM: Int): Double = min(25.0, radiusM * 0.25)

    fun generate(config: HuntConfig): List<Piece> {
        val random = Random(config.seed)
        val inner = minStartDistance(config.radiusM)
        val outer = config.radiusM.toDouble()
        var spacing = minSpacing(config.radiusM)
        val points = mutableListOf<Pair<Double, Double>>() // east, north
        var failures = 0
        while (points.size < config.pieceCount) {
            // sqrt keeps the points uniform over the area of the ring
            val r = sqrt(inner * inner + random.nextDouble() * (outer * outer - inner * inner))
            val a = random.nextDouble() * 2 * PI
            val p = r * sin(a) to r * cos(a)
            if (points.all { hypot(it.first - p.first, it.second - p.second) >= spacing }) {
                points += p
                failures = 0
            } else if (++failures > 200) {
                spacing *= 0.9 // crowded settings: relax rather than loop forever
                failures = 0
            }
        }
        return points.mapIndexed { i, (e, n) -> Piece(i, i, Geo.offset(config.origin, e, n)) }
    }
}
