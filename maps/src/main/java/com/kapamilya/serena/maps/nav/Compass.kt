package com.kapamilya.serena.maps.nav

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.kapamilya.serena.maps.core.Geo
import com.kapamilya.serena.maps.core.LatLng
import kotlin.math.abs

/** Which way the phone points: its top edge when it lies flat, its back when it is held upright. */
class Compass(context: Context) : SensorEventListener {
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rotation = FloatArray(9)
    private val remapped = FloatArray(9)
    private val orientation = FloatArray(3)
    private var declination = 0.0
    private var value: Double? = null
    private var reliable = true

    /** True bearing in degrees, or null when the phone has no compass or it is disturbed. */
    val heading: Double? get() = if (reliable) value else null

    fun start(): Boolean {
        val s = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: return false
        return manager.registerListener(this, s, SensorManager.SENSOR_DELAY_UI)
    }

    fun stop() {
        manager.unregisterListener(this)
        value = null
    }

    /** Magnetic north is several degrees off true north; depends on the place. */
    fun setPlace(p: LatLng) {
        declination = GeomagneticField(p.lat.toFloat(), p.lon.toFloat(), 0f, System.currentTimeMillis()).declination.toDouble()
    }

    override fun onSensorChanged(event: SensorEvent) {
        // Some phones send more values than getRotationMatrixFromVector accepts.
        val v = if (event.values.size > 4) event.values.copyOf(4) else event.values
        SensorManager.getRotationMatrixFromVector(rotation, v)
        SensorManager.getOrientation(rotation, orientation)
        val flat = abs(Math.toDegrees(orientation[1].toDouble())) < 45
        if (!flat) {
            SensorManager.remapCoordinateSystem(rotation, SensorManager.AXIS_X, SensorManager.AXIS_Z, remapped)
            SensorManager.getOrientation(remapped, orientation)
        }
        value = Geo.normalize360(Math.toDegrees(orientation[0].toDouble()) + declination)
        // The fifth value is the phone's own guess of the error in radians.
        if (event.values.size > 4 && event.values[4] >= 0f) reliable = event.values[4] < Math.toRadians(40.0)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE) reliable = false
        else if (accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM) reliable = true
    }
}
