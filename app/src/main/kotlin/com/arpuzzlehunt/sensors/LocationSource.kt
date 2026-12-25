package com.arpuzzlehunt.sensors

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.os.Looper
import com.google.android.gms.location.*

/** High-accuracy GPS once a second. The caller must already hold ACCESS_FINE_LOCATION. */
class LocationSource(context: Context, private val onFix: (Location) -> Unit) {
    private val client = LocationServices.getFusedLocationProviderClient(context.applicationContext)
    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let(onFix)
        }
    }
    private var running = false

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        running = true
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000)
            .setMinUpdateIntervalMillis(500)
            .build()
        client.requestLocationUpdates(request, callback, Looper.getMainLooper())
    }

    fun stop() {
        if (!running) return
        running = false
        client.removeLocationUpdates(callback)
    }
}
