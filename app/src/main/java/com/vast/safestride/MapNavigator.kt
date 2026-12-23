package com.vast.safestride

import kotlin.math.abs
import kotlin.math.roundToInt

/** Live guidance on a RecordedMap: A* on the walked corridor, turn cues from the compass, re-plan if off route. */
class MapNavigator {
    var map: RecordedMap? = null
    var destination: String? = null; private set
    private var goal = floatArrayOf(0f, 0f)
    private var wps: List<FloatArray> = emptyList(); private var idx = 1
    private var cued = -1; private var lastHint = 0L
    private var pos = floatArrayOf(0f, 0f); private var fwd = floatArrayOf(0f, -1f)

    fun active() = destination != null
    fun targets(): List<String> = map?.let { it.places.keys + it.landmarks.map { l -> l.label } }?.distinct() ?: emptyList()

    /** Resolve "library" / "my desk" (saved place) or "chair" (nearest landmark of that kind). */
    fun resolve(text: String, x: Float, z: Float): Pair<String, FloatArray>? {
        val m = map ?: return null; val t = text.lowercase()
        m.places.entries.firstOrNull { t.contains(it.key) }?.let { return it.key to it.value }
        val label = m.landmarks.map { it.label }.distinct().firstOrNull { Regex("\\b$it\\b").containsMatchIn(t) } ?: return null
        val l = m.landmarks.filter { it.label == label }.minByOrNull { Geo.dist(floatArrayOf(x, z), floatArrayOf(it.x, it.z)) } ?: return null
        return "nearest $label" to floatArrayOf(l.x, l.z)
    }

    fun start(name: String, target: FloatArray, x: Float, z: Float, headingDeg: Double): String {
        val m = map ?: return "No map is loaded."
        pos = floatArrayOf(x, z); fwd = headingVec(headingDeg)
        val p = PathPlanner.plan(m.grid, x, z, target[0], target[1])
            ?: return "I can't find a walked path to $name from here. Tell me where you are, for example, I am at the desk."
        destination = name; goal = target; wps = p; idx = 1; cued = -1
        val total = (1 until p.size).sumOf { Geo.dist(p[it - 1], p[it]).toDouble() }
        return "Route to $name, about ${total.roundToInt()} metres. " + firstInstruction()
    }

    private fun headingVec(deg: Double) = floatArrayOf(Math.sin(Math.toRadians(deg)).toFloat(), (-Math.cos(Math.toRadians(deg))).toFloat())
    private fun turnWord(a: Float) = when {
        abs(a) < 25 -> null; abs(a) < 60 -> "slightly " + if (a > 0) "right" else "left"
        abs(a) < 135 -> if (a > 0) "right" else "left"; else -> "around" }
    private fun segAngle(i: Int) = Geo.signedAngle(Geo.unit(wps[i - 1], wps[i]), Geo.unit(wps[i], wps[i + 1]))
    private fun steps(m: Float) = (m / 0.7f).roundToInt().coerceAtLeast(1)

    private fun firstInstruction(): String {
        val w = turnWord(Geo.signedAngle(fwd, Geo.unit(pos, wps[1])))
        return (if (w != null) "Turn $w, then walk" else "Walk") + " about ${steps(Geo.dist(wps[0], wps[1]))} steps."
    }

    fun repeat(): String {
        if (destination == null) return "There is no active route."
        val w = turnWord(Geo.signedAngle(fwd, Geo.unit(pos, wps[idx])))
        return (if (w != null) "Turn $w, then walk" else "Walk") + " about ${steps(Geo.dist(pos, wps[idx]))} steps."
    }

    fun cancel() { destination = null; wps = emptyList() }

    /** Call after every footstep (position from PDR). Returns text to speak, or null. */
    fun onMove(x: Float, z: Float, headingDeg: Double, nowMs: Long): String? {
        val d = destination ?: return null
        pos = floatArrayOf(x, z); fwd = headingVec(headingDeg)
        if (Geo.dist(pos, goal) < 1.0f) { destination = null; return "You have arrived at $d." }
        while (idx < wps.size - 1 && Geo.dist(pos, wps[idx]) < 0.9f) {
            idx++
            val w = turnWord(segAngle(idx - 1))
            return (if (w != null) "Turn $w, then walk" else "Continue") + " about ${steps(Geo.dist(wps[idx - 1], wps[idx]))} steps."
        }
        if (Geo.distToSegment(pos, wps[idx - 1], wps[idx]) > 1.6f) {
            val m = map ?: return null
            val p = PathPlanner.plan(m.grid, x, z, goal[0], goal[1]) ?: return "I lost the route. Say where you are."
            wps = p; idx = 1; cued = -1
            return "Off route. New path. " + firstInstruction()
        }
        val remain = Geo.dist(pos, wps[idx])
        if (idx < wps.size - 1 && remain < 2.0f && cued != idx) {
            cued = idx; turnWord(segAngle(idx))?.let { return "In ${steps(remain)} steps, turn $it." }
        }
        val a = Geo.signedAngle(fwd, Geo.unit(pos, wps[idx]))
        if (abs(a) > 40 && remain > 1.2f && nowMs - lastHint > 3500) { lastHint = nowMs; return if (a > 0) "Turn slightly right." else "Turn slightly left." }
        return null
    }
}
