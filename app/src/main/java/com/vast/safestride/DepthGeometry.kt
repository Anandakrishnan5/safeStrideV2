package com.vast.safestride

import kotlin.math.*

/** A solid thing found from depth alone — no class list needed, so walls and unknown objects are included. */
class GeoObstacle(
    val kind: String,          // "wall" or "obstacle"
    val distanceM: Float,      // metres from the phone to the nearest point
    val lateralM: Float,       // + = right of the phone's heading
    val left: Float, val top: Float, val right: Float, val bottom: Float   // normalised box in the upright frame
)

class GeoResult(
    val obstacles: List<GeoObstacle>,
    val nearestLaneM: Float?,                 // nearest solid point in the ~1 m wide walking lane, null = nothing within 8 m
    val points: List<FloatArray>,             // per image column: [forward m, lateral m] of the nearest solid point (for the map)
    val scaleOk: Boolean                      // false = floor could not be found, so metric depth is not trustworthy
)

/** Depth in metres along the optical axis for each pixel of the (upright) frame. */
class MetricDepth(val w: Int, val h: Int, val z: FloatArray, val residual: Float)

/**
 * Turns MiDaS's *relative* inverse depth into metres, then finds obstacles.
 *
 *  1. Ground-plane anchoring: the phone height above the floor and its pitch (gravity sensor) tell us the true
 *     distance of every floor pixel. MiDaS output is affine in 1/z (1/z = s*d + t), so a robust line fit over the
 *     floor rows gives s and t, i.e. metric depth for the WHOLE image. Outliers (an obstacle covering the lower rows)
 *     are rejected by Theil–Sen.
 *  2. Back-projection: each pixel becomes (forward, lateral, height-above-floor). Anything between ~30 cm and head
 *     height is a solid obstacle, whatever it is.
 *  3. Grouping: adjacent columns at similar distance form one obstacle. Tall and wide (floor-to-head, >1.2 m wide) = wall.
 */
object DepthGeometry {
    private const val MIN_Z = 0.25
    private const val MAX_Z = 15.0
    const val MIN_HEIGHT = 0.30      // ignore floor texture / curbs below this
    const val MAX_HEIGHT = 1.90      // ignore ceiling

    fun anchor(rel: FloatArray, w: Int, h: Int, pitchDownRad: Double, camHeightM: Double, tanHalfV: Double): MetricDepth? {
        val xs = ArrayList<Double>(); val ys = ArrayList<Double>()
        val c0 = (w * 0.1).toInt(); val c1 = (w * 0.9).toInt()
        val tmp = FloatArray(c1 - c0)
        for (r in 0 until h) {
            val phi = atan(((r + 0.5) / h - 0.5) * 2 * tanHalfV)
            val theta = pitchDownRad + phi
            if (theta < Math.toRadians(6.0)) continue                       // too close to the horizon to trust as floor
            val zFloor = camHeightM * cos(phi) / sin(theta)
            if (zFloor < 0.4 || zFloor > 12) continue
            for (c in c0 until c1) tmp[c - c0] = rel[r * w + c]
            tmp.sort()
            xs.add(tmp[tmp.size / 4].toDouble()); ys.add(1.0 / zFloor)   // low percentile: floor is the FARTHEST surface on that ray
        }
        if (xs.size < 20) return null
        // A wall above the floor contaminates the upper rows, so fit only the longest run of rows (counted from the
        // bottom of the image) that really is a floor ramp. Strict tolerance first, then a looser one.
        for (tol in doubleArrayOf(0.12, 0.25)) {
            var len = xs.size
            while (len >= 20) {
                val fit = fitLine(xs.subList(xs.size - len, xs.size), ys.subList(ys.size - len, ys.size))
                if (fit != null && fit[2] <= tol) {
                    val s = fit[0]; val t = fit[1]
                    val z = FloatArray(w * h) { k ->
                        val inv = s * rel[k] + t
                        (if (inv <= 1.0 / MAX_Z) MAX_Z else (1.0 / inv).coerceIn(MIN_Z, MAX_Z)).toFloat()
                    }
                    return MetricDepth(w, h, z, fit[2].toFloat())
                }
                len -= 10
            }
        }
        return null                                                         // no consistent floor in view
    }

    /** Robust line 1/z = s*d + t through (xs, ys) by Theil–Sen. Returns [s, t, median relative residual] or null. */
    private fun fitLine(xs: List<Double>, ys: List<Double>): DoubleArray? {
        if (pearson(xs, ys) < 0.9) return null                              // inverse depth must grow steadily down the image
        val slopes = ArrayList<Double>(); val step = max(1, xs.size / 60)
        var i = 0
        while (i < xs.size) {
            var j = i + step
            while (j < xs.size) { val dx = xs[j] - xs[i]; if (abs(dx) > 1e-6) slopes.add((ys[j] - ys[i]) / dx); j += step }
            i += step
        }
        if (slopes.isEmpty()) return null
        slopes.sort(); val s = slopes[slopes.size / 2]
        if (s <= 0) return null
        val offs = xs.indices.map { ys[it] - s * xs[it] }.sorted(); val t = offs[offs.size / 2]
        val res = xs.indices.map { abs(s * xs[it] + t - ys[it]) / ys[it] }.sorted()[xs.size / 2]
        return doubleArrayOf(s, t, res)
    }

    private fun pearson(a: List<Double>, b: List<Double>): Double {
        val ma = a.average(); val mb = b.average()
        var sab = 0.0; var saa = 0.0; var sbb = 0.0
        for (i in a.indices) { sab += (a[i] - ma) * (b[i] - mb); saa += (a[i] - ma) * (a[i] - ma); sbb += (b[i] - mb) * (b[i] - mb) }
        return if (saa < 1e-12 || sbb < 1e-12) 0.0 else sab / sqrt(saa * sbb)
    }

    /**
     * Fallback when no floor is visible because something (typically a wall) fills the lower view.
     * A vertical surface has the SAME inverse depth on every row, a floor never does. If the lower rows are flat,
     * the surface must be nearer than where the floor would have appeared at the bottom of the image -> upper bound.
     */
    fun blockedView(rel: FloatArray, w: Int, h: Int, pitchDownRad: Double, camHeightM: Double, tanHalfV: Double): GeoObstacle? {
        val phiB = atan(((h - 0.5) / h - 0.5) * 2 * tanHalfV)
        val thetaB = pitchDownRad + phiB
        if (thetaB < Math.toRadians(6.0)) return null                          // bottom of the image would not see floor anyway
        val bound = (camHeightM * cos(phiB) / sin(thetaB)).coerceIn(0.5, 8.0)
        val r0 = (h * 0.6).toInt()
        fun flat(c0: Int, c1: Int): Boolean {
            val v = ArrayList<Double>()
            for (r in r0 until h) { val t = FloatArray(c1 - c0) { rel[r * w + c0 + it] }; t.sort(); v.add(t[t.size / 2].toDouble()) }
            val m = v.average(); if (m < 1e-6) return false
            return sqrt(v.sumOf { (it - m) * (it - m) } / v.size) / m < 0.12
        }
        if (!flat((w * 0.35).toInt(), (w * 0.65).toInt())) return null
        val wide = flat((w * 0.1).toInt(), (w * 0.9).toInt())
        return GeoObstacle(if (wide) "wall" else "obstacle", bound.toFloat(), 0f, if (wide) 0.1f else 0.3f, 0.5f, if (wide) 0.9f else 0.7f, 1f)
    }

    /** Whole pipeline: relative depth -> metric depth -> obstacles; falls back to blockedView when the floor is hidden. */
    fun process(rel: FloatArray, w: Int, h: Int, pitchDownRad: Double, camH: Double, tanHalfV: Double, tanHalfH: Double): GeoResult {
        val md = anchor(rel, w, h, pitchDownRad, camH, tanHalfV)
        if (md != null) return analyse(md, pitchDownRad, camH, tanHalfV, tanHalfH)
        val b = blockedView(rel, w, h, pitchDownRad, camH, tanHalfV)
        return if (b != null) GeoResult(listOf(b), b.distanceM, emptyList(), false) else GeoResult(emptyList(), null, emptyList(), false)
    }

    private class Col(val fwd: Double, val lat: Double, val dist: Double,
                      val hMin: Double, val hMax: Double, val rMin: Int, val rMax: Int, val n: Int)

    fun analyse(md: MetricDepth, pitchDownRad: Double, camH: Double, tanHalfV: Double, tanHalfH: Double): GeoResult {
        val cols = 24; val rows = 32
        val sinP = sin(pitchDownRad); val cosP = cos(pitchDownRad)
        val colData = arrayOfNulls<Col>(cols)
        var lane = Double.MAX_VALUE
        for (ci in 0 until cols) {
            val c = ((ci + 0.5) / cols * md.w).toInt()
            class S(val fwd: Double, val lat: Double, val dist: Double, val h: Double, val row: Int)
            val ss = ArrayList<S>()
            for (ri in 0 until rows) {
                val r = ((ri + 0.5) / rows * md.h).toInt()
                val z = md.z[r * md.w + c].toDouble()
                val xc = ((c + 0.5) / md.w - 0.5) * 2 * tanHalfH * z
                val yc = ((r + 0.5) / md.h - 0.5) * 2 * tanHalfV * z
                val fwd = z * cosP - yc * sinP
                val down = z * sinP + yc * cosP
                val height = camH - down
                if (fwd < 0.3 || fwd > 8.0 || height < MIN_HEIGHT || height > MAX_HEIGHT) continue
                val d = hypot(fwd, xc)
                ss.add(S(fwd, xc, d, height, ri))
                if (abs(xc) < 0.5) lane = min(lane, d)
            }
            if (ss.size < 2) continue
            val near = ss.minByOrNull { it.dist }!!
            val band = ss.filter { abs(it.fwd - near.fwd) < 0.4 }
            if (band.size < 2) continue
            colData[ci] = Col(near.fwd, near.lat, near.dist, band.minOf { it.h }, band.maxOf { it.h },
                band.minOf { it.row }, band.maxOf { it.row }, band.size)
        }

        val obstacles = ArrayList<GeoObstacle>()
        var start = -1
        fun close(from: Int, to: Int) {
            val cs = (from..to).mapNotNull { colData[it] }
            val total = cs.sumOf { it.n }
            if (cs.size < 2 && total < 4) return
            val nearest = cs.minByOrNull { it.dist }!!
            val width = cs.maxOf { it.lat } - cs.minOf { it.lat }
            val extent = cs.maxOf { it.hMax } - cs.minOf { it.hMin }
            val kind = if (extent >= 1.0 && (width >= 1.2 || cs.size >= 6)) "wall" else "obstacle"
            obstacles.add(GeoObstacle(kind, nearest.dist.toFloat(), nearest.lat.toFloat(),
                from / cols.toFloat(), cs.minOf { it.rMin } / rows.toFloat(),
                (to + 1) / cols.toFloat(), (cs.maxOf { it.rMax } + 1) / rows.toFloat()))
        }
        for (ci in 0..cols) {
            val cur = if (ci < cols) colData[ci] else null
            val prev = if (ci > 0) colData[ci - 1] else null
            if (cur != null && start >= 0 && prev != null && abs(cur.fwd - prev.fwd) < 0.5) continue
            if (start >= 0) close(start, ci - 1)
            start = if (cur != null) ci else -1
        }
        return GeoResult(obstacles, if (lane == Double.MAX_VALUE) null else lane.toFloat(),
            colData.filterNotNull().map { floatArrayOf(it.fwd.toFloat(), it.lat.toFloat()) }, true)
    }
}
