package com.kapamilya.serena.guide.device

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.SystemClock
import com.kapamilya.serena.guide.core.Attitude
import com.kapamilya.serena.guide.core.Angles
import com.kapamilya.serena.guide.core.StepCounter
import kotlin.math.abs

/** How the phone is held, and how many steps were taken. No permission needed. */
internal class GuideSensors(context: Context, private val handler: Handler) : SensorEventListener {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val stepCounter = StepCounter()
    private val times = LongArray(SIZE)
    private val poses = arrayOfNulls<Attitude>(SIZE)
    private var head = 0
    private var count = 0

    /** False on the few phones without the sensor: directions behind cannot be remembered then. */
    var hasTurning = false
        private set
    val steps: Int get() = synchronized(this) { stepCounter.steps }

    fun start() {
        val m = sm ?: return
        // The game rotation sensor leaves out the compass, so magnets and steel do not swing the directions.
        val rot = m.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: m.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        hasTurning = rot != null && m.registerListener(this, rot, SensorManager.SENSOR_DELAY_GAME, handler)
        m.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { m.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME, handler) }
    }

    fun stop() { try { sm?.unregisterListener(this) } catch (_: Exception) {} }

    override fun onSensorChanged(e: SensorEvent) {
        synchronized(this) {
            if (e.sensor.type == Sensor.TYPE_ACCELEROMETER) {
                stepCounter.add(e.timestamp / 1_000_000, e.values[0], e.values[1], e.values[2])
            } else {
                val r = FloatArray(9)
                SensorManager.getRotationMatrixFromVector(r, e.values)
                times[head] = e.timestamp; poses[head] = Attitude(r)
                head = (head + 1) % SIZE; if (count < SIZE) count++
            }
        }
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    fun now(): Attitude = synchronized(this) { if (count == 0) Attitude.upright() else poses[(head + SIZE - 1) % SIZE]!! }

    /** The pose when a picture was taken. Cameras stamp pictures with one of two clocks; both are understood. */
    fun at(pictureNanos: Long): Attitude = synchronized(this) {
        if (count == 0) return Attitude.upright()
        val real = SystemClock.elapsedRealtimeNanos()
        val t = if (abs(real - pictureNanos) < 2_000_000_000L) pictureNanos
            else pictureNanos + (real - System.nanoTime())
        if (abs(real - t) > 2_000_000_000L) return now()
        var best = (head + SIZE - 1) % SIZE
        for (i in 0 until count) if (abs(times[i] - t) < abs(times[best] - t)) best = i
        poses[best]!!
    }

    /** Degrees per second the phone is turning now; writing is not read from a smeared picture. */
    fun turningSpeed(): Float = synchronized(this) {
        if (count < 8) return 0f
        val a = (head + SIZE - 1) % SIZE; val b = (head + SIZE - 8) % SIZE
        val dt = (times[a] - times[b]) / 1e9f
        if (dt <= 0f) 0f else abs(Angles.wrap(poses[a]!!.heading - poses[b]!!.heading)) / dt
    }

    private companion object { const val SIZE = 96 }
}
