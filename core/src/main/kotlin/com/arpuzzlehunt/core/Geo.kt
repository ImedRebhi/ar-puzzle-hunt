package com.arpuzzlehunt.core

import kotlin.math.*

data class LatLng(val lat: Double, val lng: Double)

/** Short-range geodesy. Accurate to well under GPS noise for hunts of a few hundred metres. */
object Geo {
    private const val EARTH_RADIUS_M = 6_371_000.0

    fun distanceMeters(a: LatLng, b: LatLng): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLng = Math.toRadians(b.lng - a.lng)
        val h = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLng / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(min(1.0, sqrt(h)))
    }

    /** Initial bearing from [a] to [b], degrees clockwise from true north, 0 until 360. */
    fun bearingDegrees(a: LatLng, b: LatLng): Double {
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val dLng = Math.toRadians(b.lng - a.lng)
        val y = sin(dLng) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    /** The point [eastM] metres east and [northM] metres north of [origin]. */
    fun offset(origin: LatLng, eastM: Double, northM: Double): LatLng {
        val dLat = Math.toDegrees(northM / EARTH_RADIUS_M)
        val dLng = Math.toDegrees(eastM / (EARTH_RADIUS_M * cos(Math.toRadians(origin.lat))))
        return LatLng(origin.lat + dLat, origin.lng + dLng)
    }
}

/** Wraps any angle into -180 (inclusive) .. 180 (exclusive). */
fun wrapDegrees(deg: Double): Double = ((deg + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
