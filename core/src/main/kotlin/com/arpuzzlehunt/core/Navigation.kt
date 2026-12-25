package com.arpuzzlehunt.core

import kotlin.math.*

enum class Heat { FREEZING, COLD, WARM, HOT, BURNING }

object Rules {
    const val AR_RANGE_M = 15.0
    const val COLLECT_BASE_M = 10.0
    const val AIM_TOLERANCE_DEG = 22.0

    /** Widens with poor GPS, but never beyond [AR_RANGE_M]. */
    fun collectRadius(accuracyM: Float): Double =
        accuracyM.toDouble().coerceIn(COLLECT_BASE_M, AR_RANGE_M)

    fun heat(distanceM: Double): Heat = when {
        distanceM <= AR_RANGE_M -> Heat.BURNING
        distanceM <= 30 -> Heat.HOT
        distanceM <= 60 -> Heat.WARM
        distanceM <= 120 -> Heat.COLD
        else -> Heat.FREEZING
    }
}

/**
 * Compass heading of where the player is facing, from the horizontal parts of two device axes:
 * "up" (top of the screen) and "back" (where the rear camera looks). Flat phone: only "up" is
 * horizontal. Upright phone: only "back" is. In between they agree, so their sum works at any tilt.
 * Returns null when the direction is undefined (screen facing the ground, or upside down).
 */
fun headingFromAxes(upEast: Float, upNorth: Float, backEast: Float, backNorth: Float): Double? {
    val e = (upEast + backEast).toDouble()
    val n = (upNorth + backNorth).toDouble()
    if (hypot(e, n) < 0.25) return null
    return (Math.toDegrees(atan2(e, n)) + 360.0) % 360.0
}

/** Low-pass filter for angles that behaves correctly across the 359/0 boundary. */
class AngleSmoother(private val alpha: Double) {
    private var x = 0.0
    private var y = 0.0
    private var started = false

    fun add(deg: Double): Double {
        val r = Math.toRadians(deg)
        if (!started) {
            x = cos(r); y = sin(r); started = true
        } else {
            x += alpha * (cos(r) - x)
            y += alpha * (sin(r) - y)
        }
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }
}

/** A point or direction in ARCore world space: Y is up, and -Z is wherever the session started. */
data class Vec3(val x: Float, val y: Float, val z: Float)

object ArMath {
    /** Yaw of a world-space direction, degrees clockwise from -Z seen from above. */
    fun yawDegrees(x: Float, z: Float): Double = (Math.toDegrees(atan2(x.toDouble(), -z.toDouble())) + 360) % 360

    /**
     * Where to draw a piece. [northOffsetDeg] is (compass heading) - (AR yaw), measured at the same
     * moment. Distance is clamped so the piece stays visible and roughly the same size.
     */
    fun place(camera: Vec3, bearingDeg: Double, northOffsetDeg: Double, distanceM: Double): Vec3 {
        val yaw = Math.toRadians(bearingDeg - northOffsetDeg)
        val d = distanceM.coerceIn(2.0, 6.0)
        return Vec3(camera.x + (d * sin(yaw)).toFloat(), camera.y, camera.z - (d * cos(yaw)).toFloat())
    }

    /** Angle between where the camera looks and the direction to [target]. */
    fun aimErrorDegrees(camera: Vec3, forward: Vec3, target: Vec3): Double {
        val dx = target.x - camera.x
        val dy = target.y - camera.y
        val dz = target.z - camera.z
        val len = sqrt(dx * dx + dy * dy + dz * dz) * sqrt(forward.x * forward.x + forward.y * forward.y + forward.z * forward.z)
        if (len == 0f) return 180.0
        val dot = (dx * forward.x + dy * forward.y + dz * forward.z) / len
        return Math.toDegrees(acos(dot.coerceIn(-1f, 1f).toDouble()))
    }
}
