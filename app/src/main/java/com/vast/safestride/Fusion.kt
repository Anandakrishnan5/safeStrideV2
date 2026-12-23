package com.vast.safestride

import kotlin.math.max
import kotlin.math.min

/** Merges YOLO's named objects with depth-found obstacles so each real thing is reported once. */
object Fusion {
    fun merge(yolo: List<Detection>, geo: GeoResult?): List<Detection> {
        if (geo == null) return yolo
        val out = ArrayList<Detection>(); val used = HashSet<GeoObstacle>()
        for (d in yolo) {
            val m = geo.obstacles.filter { overlaps(d, it) }.minByOrNull { it.distanceM }
            if (m != null) { used.add(m); out.add(if (geo.scaleOk) refine(d, m.distanceM) else d) } else out.add(d)
        }
        // anything solid that YOLO did not name: wall / obstacle
        for (g in geo.obstacles) if (g !in used)
            out.add(Detection(g.kind, 0.6f, g.left, g.top, g.right, g.bottom, g.distanceM))
        return out
    }

    private fun overlaps(d: Detection, g: GeoObstacle): Boolean {
        val iw = min(d.right, g.right) - max(d.left, g.left)
        val ih = min(d.bottom, g.bottom) - max(d.top, g.top)
        return iw > 0.3f * min(d.width, g.right - g.left) && ih > 0f
    }

    /** Metric depth beats the size/ground guess; if both exist and disagree, keep the nearer (safer). */
    private fun refine(d: Detection, depthM: Float): Detection {
        val old = d.distanceM ?: return d.copy(distanceM = depthM)
        val merged = if (max(old, depthM) / min(old, depthM) < 1.5f) (old + depthM) / 2f else min(old, depthM)
        return d.copy(distanceM = merged)
    }
}
