package com.vast.safestride

import kotlin.math.*

/**
 * Pedestrian dead-reckoning: each detected footstep moves the position one stride along the compass heading.
 * Map frame: x = east, z = SOUTH (so heading 0° = north = −z). Same frame the planner uses.
 */
class PdrTracker(var strideM: Double = 0.7) {
    var x = 0.0; private set
    var z = 0.0; private set
    var headingDeg = 0.0; private set
    private var haveHeading = false

    fun setPosition(nx: Double, nz: Double) { x = nx; z = nz }

    /** Circular low-pass so compass jitter does not bend the track. */
    fun onHeading(azimuthDeg: Double) {
        if (!haveHeading) { headingDeg = azimuthDeg; haveHeading = true; return }
        var d = azimuthDeg - headingDeg
        while (d > 180) d -= 360; while (d < -180) d += 360
        headingDeg = (headingDeg + 0.25 * d + 360) % 360
    }

    fun onStep() { val a = Math.toRadians(headingDeg); x += strideM * sin(a); z -= strideM * cos(a) }

    fun forward() = floatArrayOf(sin(Math.toRadians(headingDeg)).toFloat(), (-cos(Math.toRadians(headingDeg))).toFloat())

    /** Camera-relative point (forward m, lateral m, + = right) to map coordinates. */
    fun toMap(fwd: Double, lat: Double): FloatArray {
        val a = Math.toRadians(headingDeg)
        return floatArrayOf((x + fwd * sin(a) + lat * cos(a)).toFloat(), (z - fwd * cos(a) + lat * sin(a)).toFloat())
    }
}
