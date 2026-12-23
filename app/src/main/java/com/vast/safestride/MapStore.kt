package com.vast.safestride

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Saves / loads user-recorded maps as JSON in the app's private storage (filesDir/maps). */
class MapStore(context: Context) {
    private val dir = File(context.filesDir, "maps").apply { mkdirs() }
    private fun file(name: String) = File(dir, name.lowercase().replace(Regex("[^a-z0-9_-]+"), "_") + ".json")

    fun names(): List<String> = (dir.listFiles { f -> f.extension == "json" } ?: emptyArray())
        .mapNotNull { runCatching { JSONObject(it.readText()).getString("name") }.getOrNull() }.sorted()

    fun save(m: RecordedMap) {
        val o = JSONObject().put("name", m.name).put("cell", m.grid.cell.toDouble())
        o.put("trajectory", JSONArray().also { a -> m.trajectory.forEach { a.put(JSONArray().put(it[0].toDouble()).put(it[1].toDouble())) } })
        o.put("corridor", JSONArray().also { a -> m.grid.corridor.forEach { a.put(it) } })
        o.put("occupied", JSONArray().also { a -> m.grid.occupied.forEach { a.put(it) } })
        o.put("places", JSONObject().also { p -> m.places.forEach { (k, v) -> p.put(k, JSONArray().put(v[0].toDouble()).put(v[1].toDouble())) } })
        o.put("landmarks", JSONArray().also { a -> m.landmarks.forEach {
            a.put(JSONObject().put("label", it.label).put("x", it.x.toDouble()).put("z", it.z.toDouble()).put("n", it.count)) } })
        file(m.name).writeText(o.toString())
    }

    /** Finds a map by (part of) its spoken name. */
    fun load(spoken: String): RecordedMap? {
        val want = spoken.lowercase().trim()
        val name = names().firstOrNull { it.lowercase() == want } ?: names().firstOrNull { want.contains(it.lowercase()) || it.lowercase().contains(want) } ?: return null
        val f = file(name); if (!f.exists()) return null
        val o = JSONObject(f.readText()); val m = RecordedMap(o.getString("name"))
        o.getJSONArray("trajectory").let { a -> for (i in 0 until a.length()) m.trajectory.add(floatArrayOf(a.getJSONArray(i).getDouble(0).toFloat(), a.getJSONArray(i).getDouble(1).toFloat())) }
        o.getJSONArray("corridor").let { a -> for (i in 0 until a.length()) m.grid.corridor.add(a.getLong(i)) }
        o.getJSONArray("occupied").let { a -> for (i in 0 until a.length()) m.grid.occupied.add(a.getLong(i)) }
        o.getJSONObject("places").let { p -> p.keys().forEach { k -> m.places[k] = floatArrayOf(p.getJSONArray(k).getDouble(0).toFloat(), p.getJSONArray(k).getDouble(1).toFloat()) } }
        o.getJSONArray("landmarks").let { a -> for (i in 0 until a.length()) { val l = a.getJSONObject(i)
            m.landmarks.add(Landmark(l.getString("label"), l.getDouble("x").toFloat(), l.getDouble("z").toFloat(), l.getInt("n"))) } }
        return m
    }
}
