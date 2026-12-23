package com.vast.safestride

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Estimates metric distance to each detection, fully on-device, using two cheap cues:
 *  1. SIZE cue    : pinhole model, d = realHeight / (2 * tan(vFov/2) * boxHeightNormalised)
 *  2. GROUND cue  : for floor-standing objects, d = cameraHeight / tan(angle of box bottom below horizon),
 *                   with the angle taken from the phone's gravity sensor (pitch) plus the pixel offset.
 * Results are fused (conservative when they disagree), smoothed over frames, and a closing speed / time-to-collision is added.
 *
 * Threading: enrich() is called from the camera analysis thread only; onGravity() from the sensor thread.
 */
class DistanceEstimator(
    context: Context,
    private val cameraHeightM: Float = 1.3f,   // phone held at chest height; tune per user
    private val sizeCalibration: Float = 1.0f  // multiply size-based distance; tune after a tape-measure test
) {
    // Fallbacks for a typical phone main camera (1/2.55" sensor, f = 4.3 mm). Overwritten from Camera2 if available.
    private var sensorWmm = 5.6f
    private var sensorHmm = 4.2f
    private var focalMm = 4.3f

    @Volatile private var pitchDownRad = 0.0   // + = camera looks below the horizon

    private class Track(var dist: Float, var time: Long, var speed: Float)
    private val tracks = HashMap<String, Track>()

    init {
        try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            for (id in cm.cameraIdList) {
                val c = cm.getCameraCharacteristics(id)
                if (c.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) continue
                val f = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: continue
                val size = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: continue
                focalMm = f; sensorWmm = size.width; sensorHmm = size.height
                break   // first back camera = normally the main one that CameraX's DEFAULT_BACK_CAMERA uses
            }
        } catch (_: Exception) { /* keep defaults */ }
    }

    /** Vertical field of view of the UPRIGHT frame. Sensor is landscape, so a 90/270 rotation makes its long side vertical. */
    fun tanHalfV(rotationDegrees: Int) = vFovTanHalf(rotationDegrees)
    val pitchDownRadians: Double get() = pitchDownRad
    val phoneHeightM: Double get() = cameraHeightM.toDouble()

    private fun vFovTanHalf(rotationDegrees: Int): Double {
        val sensorVertical = if (rotationDegrees % 180 == 90) sensorWmm else sensorHmm
        return (sensorVertical / (2.0 * focalMm))
    }

    /** Feed TYPE_GRAVITY values. Phone upright in portrait -> pitch 0; camera pointing at the floor -> 90 deg. */
    fun onGravity(v: FloatArray) {
        val n = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        if (n < 1f) return
        pitchDownRad = asin((v[2] / n).toDouble().coerceIn(-1.0, 1.0))
    }

    fun enrich(d: Detection, rotationDegrees: Int): Detection {
        val tanHalf = vFovTanHalf(rotationDegrees)
        val cutTop = d.top < 0.02f
        val cutBottom = d.bottom > 0.98f

        // 1) size cue (needs the whole object in frame, otherwise the box is too short and distance is overestimated)
        val realH = REAL_HEIGHT_M[d.label]
        val sizeDist: Float? =
            if (realH != null && !cutTop && !cutBottom && d.height > 0.03f)
                (realH / (2.0 * tanHalf * d.height) * sizeCalibration).toFloat()
            else null

        // 2) ground cue (needs the object's base visible on the floor)
        val groundDist: Float? =
            if (d.label in FLOOR_OBJECTS && !cutBottom) {
                val below = pitchDownRad + atan((d.bottom - 0.5) * 2.0 * tanHalf)
                if (below > Math.toRadians(3.0)) (cameraHeightM / tan(below)).toFloat() else null
            } else null

        val raw = when {
            sizeDist != null && groundDist != null ->
                // agree -> average; disagree -> trust the nearer one (safer for warnings)
                if (max(sizeDist, groundDist) / min(sizeDist, groundDist) < 1.4f) (sizeDist + groundDist) / 2f
                else min(sizeDist, groundDist)
            else -> sizeDist ?: groundDist
        } ?: return d    // no usable cue: Detection.isClose() falls back to the old box-size rule

        return smooth(d, raw.coerceIn(0.3f, 15f))
    }

    private fun smooth(d: Detection, dist: Float): Detection {
        val now = System.currentTimeMillis()
        tracks.entries.removeAll { now - it.value.time > 2000 }
        val key = d.label + d.position()
        val t = tracks[key]
        if (t == null) {
            tracks[key] = Track(dist, now, 0f)
            return d.copy(distanceM = dist)
        }
        val dt = (now - t.time) / 1000f
        if (dt < 0.05f) return d.copy(distanceM = t.dist)          // second box with same key in one frame

        val smoothed = 0.6f * dist + 0.4f * t.dist
        val speed = 0.5f * t.speed + 0.5f * ((t.dist - smoothed) / dt)   // + = getting closer (includes your own walking)
        t.dist = smoothed; t.time = now; t.speed = speed
        val ttc = if (speed > 0.3f) smoothed / speed else null
        return d.copy(distanceM = smoothed, ttcS = ttc)
    }

    companion object {
        /** Typical full height of the COCO class as it appears in the box (metres). Only reliable classes are listed. */
        val REAL_HEIGHT_M = mapOf(
            "person" to 1.7f, "chair" to 0.9f, "couch" to 0.85f, "bench" to 0.85f, "dining table" to 0.75f,
            "potted plant" to 0.6f, "bicycle" to 1.0f, "motorcycle" to 1.1f, "car" to 1.5f, "bus" to 3.0f,
            "truck" to 3.0f, "refrigerator" to 1.8f, "tv" to 0.5f, "dog" to 0.5f, "suitcase" to 0.6f,
            "backpack" to 0.45f, "bottle" to 0.25f, "cup" to 0.10f, "fire hydrant" to 0.7f,
            "traffic light" to 0.9f, "stop sign" to 0.75f, "toilet" to 0.4f
        )

        /** Objects that stand on the floor, so the bottom edge of the box lies on the ground plane. */
        val FLOOR_OBJECTS = setOf(
            "person", "chair", "couch", "bench", "potted plant", "bicycle", "motorcycle", "car", "bus",
            "truck", "refrigerator", "dog", "suitcase", "fire hydrant", "toilet"
        )
    }
}
