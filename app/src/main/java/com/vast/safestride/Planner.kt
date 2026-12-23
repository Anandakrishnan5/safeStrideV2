package com.vast.safestride

import java.util.PriorityQueue
import kotlin.math.*

/** Sparse 2-D grid in the map frame (x right, z back). Pure Kotlin so it can be unit-tested off-device. */
class GridMap(val cell: Float = 0.2f) {
    val corridor = HashSet<Long>()   // cells the guide walked (dilated) = where the user may be routed
    val occupied = HashSet<Long>()   // cells where depth saw walls/furniture

    fun key(cx: Int, cz: Int): Long = (cx.toLong() shl 32) or (cz.toLong() and 0xFFFFFFFFL)
    fun cx(k: Long) = (k shr 32).toInt()
    fun cz(k: Long) = k.toInt()
    fun cellOf(v: Float) = floor(v / cell).toInt()
    fun walkable(cx: Int, cz: Int): Boolean { val k = key(cx, cz); return k in corridor && k !in occupied }
    fun point(k: Long) = floatArrayOf((cx(k) + 0.5f) * cell, (cz(k) + 0.5f) * cell)

    fun addDisc(x: Float, z: Float, r: Float) {
        val c0 = cellOf(x); val c1 = cellOf(z); val n = ceil(r / cell).toInt()
        for (i in -n..n) for (j in -n..n) if (hypot(i * cell, j * cell) <= r) corridor.add(key(c0 + i, c1 + j))
    }
}

object Geo {
    /** Signed angle (degrees) from heading f to direction d. Positive = turn right, negative = left. */
    fun signedAngle(f: FloatArray, d: FloatArray): Float {
        val side = -d[0] * f[1] + d[1] * f[0]
        val fwd = d[0] * f[0] + d[1] * f[1]
        return Math.toDegrees(atan2(side.toDouble(), fwd.toDouble())).toFloat()
    }
    fun dist(a: FloatArray, b: FloatArray) = hypot(a[0] - b[0], a[1] - b[1])
    fun unit(a: FloatArray, b: FloatArray): FloatArray {
        val d = dist(a, b).coerceAtLeast(1e-6f); return floatArrayOf((b[0] - a[0]) / d, (b[1] - a[1]) / d)
    }
    fun distToSegment(p: FloatArray, a: FloatArray, b: FloatArray): Float {
        val dx = b[0] - a[0]; val dz = b[1] - a[1]; val l2 = dx * dx + dz * dz
        if (l2 < 1e-6f) return dist(p, a)
        val t = (((p[0] - a[0]) * dx + (p[1] - a[1]) * dz) / l2).coerceIn(0f, 1f)
        return hypot(p[0] - (a[0] + t * dx), p[1] - (a[1] + t * dz))
    }
}

object PathPlanner {
    private val DIRS = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1),
        intArrayOf(1, 1), intArrayOf(1, -1), intArrayOf(-1, 1), intArrayOf(-1, -1))

    private fun h(ax: Int, az: Int, bx: Int, bz: Int): Float {
        val dx = abs(ax - bx).toFloat(); val dz = abs(az - bz).toFloat()
        return dx + dz - 0.5858f * min(dx, dz)           // octile distance (admissible)
    }

    fun snap(g: GridMap, x: Float, z: Float, maxM: Float = 1.5f): IntArray? {
        val c0 = g.cellOf(x); val c1 = g.cellOf(z); val n = ceil(maxM / g.cell).toInt()
        var best: IntArray? = null; var bd = Float.MAX_VALUE
        for (i in -n..n) for (j in -n..n) if (g.walkable(c0 + i, c1 + j)) {
            val d = hypot(i.toFloat(), j.toFloat()); if (d < bd) { bd = d; best = intArrayOf(c0 + i, c1 + j) }
        }
        return best
    }

    private fun los(g: GridMap, a: Long, b: Long): Boolean {
        val ax = g.cx(a); val az = g.cz(a); val bx = g.cx(b); val bz = g.cz(b)
        val n = max(abs(bx - ax), abs(bz - az)).coerceAtLeast(1)
        for (s in 0..n) {
            val x = (ax + (bx - ax) * s / n.toFloat()).roundToInt(); val z = (az + (bz - az) * s / n.toFloat()).roundToInt()
            if (!g.walkable(x, z)) return false
        }
        return true
    }

    /** A* on the walked corridor, 8-connected, then string-pulled into a few waypoints (map metres). */
    fun plan(g: GridMap, sx: Float, sz: Float, gx: Float, gz: Float): List<FloatArray>? {
        val s = snap(g, sx, sz) ?: return null
        val t = snap(g, gx, gz) ?: return null
        val sk = g.key(s[0], s[1]); val tk = g.key(t[0], t[1])
        class Node(val k: Long, val f: Float)
        val open = PriorityQueue<Node>(compareBy<Node> { it.f })
        val gs = HashMap<Long, Float>(); val parent = HashMap<Long, Long>(); val closed = HashSet<Long>()
        gs[sk] = 0f; open.add(Node(sk, h(s[0], s[1], t[0], t[1])))
        while (open.isNotEmpty()) {
            val cur = open.poll()!!.k
            if (!closed.add(cur)) continue
            if (cur == tk) break
            val cx = g.cx(cur); val cz = g.cz(cur); val cg = gs[cur]!!
            for (d in DIRS) {
                val nx = cx + d[0]; val nz = cz + d[1]
                if (!g.walkable(nx, nz)) continue
                val diag = d[0] != 0 && d[1] != 0
                if (diag && !(g.walkable(cx + d[0], cz) && g.walkable(cx, cz + d[1]))) continue
                val nk = g.key(nx, nz); val ng = cg + if (diag) 1.4142f else 1f
                if (ng < (gs[nk] ?: Float.MAX_VALUE)) { gs[nk] = ng; parent[nk] = cur; open.add(Node(nk, ng + h(nx, nz, t[0], t[1]))) }
            }
        }
        if (sk != tk && tk !in parent) return null
        val cells = ArrayList<Long>(); var k = tk; cells.add(k)
        while (k != sk) { k = parent[k]!!; cells.add(k) }
        cells.reverse()
        val out = ArrayList<FloatArray>(); out.add(floatArrayOf(sx, sz))
        var i = 0
        while (i < cells.size - 1) {
            var j = cells.size - 1
            while (j > i + 1 && !los(g, cells[i], cells[j])) j--
            out.add(g.point(cells[j])); i = j
        }
        out[out.size - 1] = floatArrayOf(gx, gz)
        return out
    }
}
