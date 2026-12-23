package com.vast.safestride

import java.util.ArrayDeque

/**
 * Shared Scene Memory (Level 1 data-flow diagram). The Scene-Description agent and the controller
 * write the latest detections here; the Query-Response agent reads from it instead of running its own detection.
 */
class SharedSceneMemory(private val windowMs: Long = 2000) {
    private data class Frame(val time: Long, val detections: List<Detection>)

    private val frames = ArrayDeque<Frame>()

    @Synchronized
    fun update(detections: List<Detection>) {
        val now = System.currentTimeMillis()
        frames.addLast(Frame(now, detections))
        while (frames.isNotEmpty() && now - frames.first().time > windowMs) frames.removeFirst()
    }

    /** Most recent distinct objects seen in the last couple of seconds (newest frame wins). */
    @Synchronized
    fun recent(): List<Detection> {
        val seen = HashSet<String>()
        val result = ArrayList<Detection>()
        for (f in frames.descendingIterator()) {
            for (d in f.detections) {
                if (seen.add(d.label + d.position())) result.add(d)
            }
        }
        return result.sortedByDescending { it.area }
    }

    @Synchronized
    fun find(label: String): Detection? = recent().firstOrNull { it.label == label }
}
