package com.vast.safestride

/**
 * Decides when something has SUDDENLY appeared in front of the camera (a person stepping out, a door opening,
 * an object dropped in the path) and the phone should vibrate at once.
 *
 * It must NOT fire when the user simply walks toward a wall (distance shrinks slowly) or turns the phone (scenery
 * sweeps past), so it compares the last ~0.35 s with a baseline from 0.35–0.9 s ago and is gated by the gyroscope.
 *   A  depth jump  : walking lane was clear/far, now something is < 2.2 m and the drop is > 1 m  (closing speed > ~1.5 m/s)
 *   B  new object  : a close object class appears in the centre that was absent in the baseline
 *   C  motion      : a big part of the centre of the picture changed while the phone was steady (works without depth)
 */
class SuddenAppearanceDetector(private val cooldownMs: Long = 1500) {
    class Event(val reason: String, val distanceM: Float?)
    private class Sample(val t: Long, val lane: Float, val labels: Set<String>)
    private val hist = ArrayDeque<Sample>()
    private var lastFire = -1_000_000L
    private var lastTurn = -1_000_000L

    fun update(nowMs: Long, laneNearestM: Float?, closeCenterLabels: Set<String>, gyroRad: Float, centerChange: Float?): Event? {
        hist.addLast(Sample(nowMs, laneNearestM ?: Float.POSITIVE_INFINITY, closeCenterLabels))
        while (hist.isNotEmpty() && nowMs - hist.first().t > 1200) hist.removeFirst()
        if (gyroRad > 1.0f) lastTurn = nowMs
        if (nowMs - lastFire < cooldownMs || nowMs - lastTurn < 1000) return null   // turning: scenery sweeps past, nothing 'appeared'

        val baseline = hist.filter { nowMs - it.t in 350..900 }
        val recent = hist.filter { nowMs - it.t < 350 }
        if (baseline.size < 3 || recent.isEmpty()) return null

        val cur = recent.map { it.lane }.sorted()[recent.size / 2]
        val base = baseline.map { it.lane }.sorted()[baseline.size / 2]
        val newLabels = recent.last().labels - baseline.flatMap { it.labels }.toSet()

        val ev = when {
            cur < 2.2f && base - cur > 1.0f -> Event("something close appeared", cur)
            newLabels.isNotEmpty() -> Event("${newLabels.first()} appeared", cur.takeIf { it.isFinite() })
            centerChange != null && centerChange > 0.35f && gyroRad < 0.5f -> Event("movement ahead", cur.takeIf { it.isFinite() })
            else -> null
        }
        if (ev != null) lastFire = nowMs
        return ev
    }
}

/** Cheap frame-difference cue: fraction of the centre of a 32x24 grey frame that changed noticeably. */
object FrameDiff {
    const val W = 32
    const val H = 24
    fun centerChange(prev: IntArray?, cur: IntArray): Float? {
        if (prev == null || prev.size != cur.size) return null
        var changed = 0; var total = 0
        for (y in 4 until 20) for (x in 8 until 24) { total++; if (kotlin.math.abs(cur[y * W + x] - prev[y * W + x]) > 30) changed++ }
        return changed.toFloat() / total
    }
}
