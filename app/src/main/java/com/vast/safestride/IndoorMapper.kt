package com.vast.safestride

import kotlin.math.hypot

class Landmark(val label: String, var x: Float, var z: Float, var count: Int)

/** A map the user built by walking around: walkable corridor, solid cells (walls/furniture), named places, landmarks. */
class RecordedMap(val name: String) {
    val grid = GridMap()
    val trajectory = ArrayList<FloatArray>()
    val places = LinkedHashMap<String, FloatArray>()
    val landmarks = ArrayList<Landmark>()
}

/**
 * Builds a RecordedMap while the user moves and interacts with the room:
 *  - every step adds to the walkable corridor (only places the user really walked are routable)
 *  - depth obstacles are projected into grid cells; a cell becomes "solid" after repeated sightings
 *  - YOLO objects (chair, table, tv...) become landmarks, merged when seen again near the same spot
 *  - the user can name the current spot by voice ("remember this as my desk")
 */
class IndoorMapper {
    var map: RecordedMap? = null; private set
    val active get() = map != null
    private val hits = HashMap<Long, Int>()
    private var last: FloatArray? = null

    fun start(name: String, x: Float, z: Float) {
        map = RecordedMap(name); hits.clear(); last = null
        onStep(x, z)
    }

    fun onStep(x: Float, z: Float) {
        val m = map ?: return
        val l = last
        if (l == null || hypot(x - l[0], z - l[1]) >= 0.3f) {
            m.trajectory.add(floatArrayOf(x, z)); m.grid.addDisc(x, z, 0.6f); last = floatArrayOf(x, z)
        }
    }

    /** A solid point seen by depth, already converted to map coordinates. */
    fun onSolidPoint(p: FloatArray) {
        val m = map ?: return
        val k = m.grid.key(m.grid.cellOf(p[0]), m.grid.cellOf(p[1])); hits[k] = (hits[k] ?: 0) + 1
    }

    fun onLandmark(label: String, p: FloatArray) {
        val m = map ?: return
        if (label in IGNORED) return
        val near = m.landmarks.firstOrNull { it.label == label && hypot(it.x - p[0], it.z - p[1]) < 0.9f }
        if (near != null) { near.x = (near.x * near.count + p[0]) / (near.count + 1); near.z = (near.z * near.count + p[1]) / (near.count + 1); near.count++ }
        else m.landmarks.add(Landmark(label, p[0], p[1], 1))
    }

    fun remember(name: String, x: Float, z: Float) {
        val m = map ?: return
        m.places[name.lowercase().trim()] = floatArrayOf(x, z); m.grid.addDisc(x, z, 0.6f)
    }

    fun finish(): RecordedMap? {
        val m = map ?: return null
        val g = m.grid; val walked = HashSet<Long>()
        for (p in m.trajectory) { val c0 = g.cellOf(p[0]); val c1 = g.cellOf(p[1]); for (i in -2..2) for (j in -2..2) walked.add(g.key(c0 + i, c1 + j)) }
        for ((k, n) in hits) if (n >= 3 && k !in walked) g.occupied.add(k)     // seen solid repeatedly, and not where the user stood
        m.landmarks.removeAll { it.count < 2 }                                    // one-off detections are probably noise
        map = null; hits.clear(); last = null
        return m
    }

    fun describe(m: RecordedMap): String {
        val parts = m.landmarks.groupingBy { it.label }.eachCount().entries.sortedByDescending { it.value }.take(6)
            .joinToString(", ") { "${it.value} ${it.key}${if (it.value > 1) "s" else ""}" }
        val places = m.places.keys.joinToString(", ")
        val area = m.grid.corridor.size * m.grid.cell * m.grid.cell
        return "Map ${m.name}: about ${area.toInt()} square metres walked" +
            (if (parts.isNotEmpty()) ", with $parts" else "") + (if (places.isNotEmpty()) ". Saved places: $places" else "") + "."
    }

    companion object { val IGNORED = setOf("person", "dog", "cat", "bird", "wall", "obstacle") }
}
