package com.vast.safestride

import android.content.Context
import org.json.JSONObject
import java.util.PriorityQueue
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Route-Guidance agent: A* on a pre-loaded indoor map, converted to event-based voice steps.
 *
 * Positioning: there is no infrastructure, so the user tells the app where they are ("I am at the entrance")
 * and the app counts footsteps (step detector sensor) to know when a segment is finished and the next
 * instruction should be spoken. The user can also say "next" or "repeat".
 * Assumption: at the start the user faces along the first segment of the route.
 */
class RouteGuidanceAgent(context: Context) {

    data class Node(val id: String, val name: String, val x: Double, val y: Double, val aliases: List<String>)
    private data class Step(val text: String, val metres: Double)

    private val nodes = HashMap<String, Node>()
    private val adjacency = HashMap<String, MutableList<String>>()

    private var current: Node? = null
    private var destination: Node? = null
    private var steps: List<Step> = emptyList()
    private var stepIndex = 0
    private var footsteps = 0

    private val strideMetres = 0.7

    init {
        val json = JSONObject(context.assets.open("map.json").bufferedReader().use { it.readText() })
        val arr = json.getJSONArray("nodes")
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val aliases = ArrayList<String>()
            o.optJSONArray("aliases")?.let { a -> for (j in 0 until a.length()) aliases.add(a.getString(j).lowercase()) }
            val n = Node(o.getString("id"), o.getString("name"), o.getDouble("x"), o.getDouble("y"), aliases)
            nodes[n.id] = n
            adjacency[n.id] = mutableListOf()
        }
        val edges = json.getJSONArray("edges")
        for (i in 0 until edges.length()) {
            val e = edges.getJSONArray(i)
            val a = e.getString(0); val b = e.getString(1)
            adjacency[a]?.add(b); adjacency[b]?.add(a)
        }
    }

    fun isNavigating() = steps.isNotEmpty()
    @Synchronized fun currentPlace(): String? = current?.name
    @Synchronized fun routeSummary(): String? = destination?.let { "to ${it.name}" }

    @Synchronized
    fun setLocation(spoken: String): String {
        val node = findNode(spoken) ?: return "I could not find that place on the map. Try the name of a room or junction."
        current = node
        cancelRoute()
        return "Okay, you are at ${node.name}."
    }

    @Synchronized
    fun startRoute(spoken: String): String {
        val dest = findNode(spoken) ?: return "I could not find that destination on the map."
        val start = current ?: return "First tell me where you are. Say, I am at, and a place name."
        if (start.id == dest.id) return "You are already at ${dest.name}."
        val path = aStar(start, dest) ?: return "I could not find a walkable route to ${dest.name}."

        destination = dest
        steps = buildSteps(path, dest)
        stepIndex = 0
        footsteps = 0
        val total = path.zipWithNext { a, b -> dist(a, b) }.sum().roundToInt()
        return "Route to ${dest.name}, about $total metres. ${steps[0].text}"
    }

    @Synchronized
    fun repeat(): String =
        if (steps.isEmpty()) "There is no active route." else steps[stepIndex].text

    @Synchronized
    fun next(): String = if (steps.isEmpty()) "There is no active route." else advance()

    /** Called for every detected footstep. Returns text to speak when a segment is completed, else null. */
    @Synchronized
    fun onFootstep(): String? {
        if (steps.isEmpty()) return null
        footsteps++
        val needed = ceil(steps[stepIndex].metres / strideMetres).toInt()
        return if (footsteps >= needed) advance() else null
    }

    @Synchronized
    fun cancelRoute() {
        steps = emptyList(); stepIndex = 0; footsteps = 0; destination = null
    }

    private fun advance(): String {
        footsteps = 0
        if (stepIndex >= steps.lastIndex) {
            val dest = destination
            current = dest
            cancelRoute()
            return "You have arrived at ${dest?.name ?: "your destination"}."
        }
        stepIndex++
        return steps[stepIndex].text
    }

    // ---------- map lookup ----------

    private fun findNode(spoken: String): Node? {
        val text = spoken.lowercase()
        nodes.values.firstOrNull { text.contains(it.name.lowercase()) }?.let { return it }
        return nodes.values.firstOrNull { n -> n.aliases.any { text.contains(it) } }
    }

    // ---------- A* ----------

    private fun dist(a: Node, b: Node) = hypot(a.x - b.x, a.y - b.y)

    private fun aStar(start: Node, goal: Node): List<Node>? {
        val g = HashMap<String, Double>().apply { put(start.id, 0.0) }
        val parent = HashMap<String, String>()
        val open = PriorityQueue<Pair<String, Double>>(compareBy { it.second })
        open.add(start.id to dist(start, goal))
        val closed = HashSet<String>()

        while (open.isNotEmpty()) {
            val (id, _) = open.poll()
            if (!closed.add(id)) continue
            if (id == goal.id) {
                val path = ArrayList<Node>()
                var c: String? = id
                while (c != null) { path.add(nodes[c]!!); c = parent[c] }
                return path.reversed()
            }
            for (nb in adjacency[id].orEmpty()) {
                val cost = g[id]!! + dist(nodes[id]!!, nodes[nb]!!)
                if (cost < (g[nb] ?: Double.MAX_VALUE)) {
                    g[nb] = cost
                    parent[nb] = id
                    open.add(nb to cost + dist(nodes[nb]!!, goal))
                }
            }
        }
        return null
    }

    // ---------- path to voice steps ----------

    private fun heading(a: Node, b: Node) = Math.toDegrees(atan2(b.y - a.y, b.x - a.x))

    private fun turnBetween(h1: Double, h2: Double): Double {
        var d = h2 - h1
        while (d > 180) d -= 360
        while (d <= -180) d += 360
        return d      // positive = counter-clockwise = left (x east, y north)
    }

    private fun turnText(d: Double): String? = when {
        d > 135 || d < -135 -> "turn around"
        d > 25 -> "turn left"
        d < -25 -> "turn right"
        else -> null  // almost straight: merge with next segment
    }

    private fun buildSteps(path: List<Node>, dest: Node): List<Step> {
        val result = ArrayList<Step>()
        var accumulated = 0.0
        for (i in 0 until path.size - 1) {
            accumulated += dist(path[i], path[i + 1])
            if (i == path.size - 2) {
                result.add(Step("Walk ${accumulated.roundToInt()} metres. You will arrive at ${dest.name}.", accumulated))
                break
            }
            val turn = turnBetween(heading(path[i], path[i + 1]), heading(path[i + 1], path[i + 2]))
            val text = turnText(turn)
            if (text != null) {
                result.add(Step("Walk ${accumulated.roundToInt()} metres, then $text.", accumulated))
                accumulated = 0.0
            }
        }
        return result
    }
}
