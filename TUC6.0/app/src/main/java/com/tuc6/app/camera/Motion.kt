package com.tuc6.app.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import com.tuc6.core.vision.Aim
import kotlin.math.abs
import kotlin.math.max

/** How the phone is held, moment by moment, so that a swing of the hand can be told from a thing that moves. */
class Motion(context: Context) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val sensor = manager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private val lens = runCatching { lens(context) }.getOrNull()
    private val times = LongArray(KEPT)
    private val holds = arrayOfNulls<FloatArray>(KEPT)
    private var at = 0

    fun start() { sensor?.let { manager?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) } }
    fun stop() { manager?.unregisterListener(this); synchronized(this) { holds.fill(null) } }

    override fun onSensorChanged(e: SensorEvent) {
        val r = FloatArray(9)
        SensorManager.getRotationMatrixFromVector(r, e.values)
        synchronized(this) { times[at] = e.timestamp; holds[at] = r; at = (at + 1) % KEPT }
    }
    override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}

    /** How the camera looked when a picture was taken at [time] (its own time stamp); [wide]: the upright picture's width / height. */
    @Synchronized fun aim(time: Long, wide: Float): Aim? {
        val (focal, long) = lens ?: return null
        var best = -1
        for (i in 0 until KEPT) if (holds[i] != null && (best < 0 || abs(times[i] - time) < abs(times[best] - time))) best = i
        if (best < 0) return null
        // Some cameras count time from another start: then the newest reading is the nearest there is.
        val r = if (abs(times[best] - time) < NEAR) holds[best] else holds[(at + KEPT - 1) % KEPT]
        return Aim(r ?: return null, focal / (long * wide))
    }

    private fun lens(context: Context): Pair<Float, Float>? {
        val m = context.getSystemService(CameraManager::class.java) ?: return null
        for (id in m.cameraIdList) {
            val c = m.getCameraCharacteristics(id)
            if (c.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) continue
            val f = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: continue
            val s = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: continue
            return f to max(s.width, s.height)
        }
        return null
    }

    private companion object {
        const val KEPT = 48
        const val NEAR = 60_000_000L
    }
}
