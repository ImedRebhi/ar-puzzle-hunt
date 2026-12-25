package com.arpuzzlehunt.sensors

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import com.arpuzzlehunt.core.AngleSmoother
import com.arpuzzlehunt.core.headingFromAxes

/** True-north heading from the rotation vector sensor. */
class CompassSource(context: Context, private val onHeading: (Double) -> Unit) : SensorEventListener {
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val smoother = AngleSmoother(0.15)
    private val matrix = FloatArray(9)
    private var declination = 0f
    private var running = false

    val available: Boolean get() = sensor != null
    var needsCalibration = false
        private set

    fun start() {
        if (running || sensor == null) return
        running = true
        manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
    }

    fun stop() {
        if (!running) return
        running = false
        manager.unregisterListener(this)
    }

    fun updateLocation(l: Location) {
        declination = GeomagneticField(
            l.latitude.toFloat(), l.longitude.toFloat(), l.altitude.toFloat(), System.currentTimeMillis(),
        ).declination
    }

    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(matrix, event.values)
        // Columns of the matrix are device axes in (east, north, up). "Back" is minus Z.
        val heading = headingFromAxes(matrix[1], matrix[4], -matrix[2], -matrix[5]) ?: return
        onHeading(smoother.add(heading + declination))
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        needsCalibration = accuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW
    }
}
