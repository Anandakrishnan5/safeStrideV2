package com.vast.safestride

/**
 * Safety agent. Rule (from report section 3.1.4): ignore low-confidence boxes, ignore objects that are far
 * away or well to the side, warn when a large box overlaps the walking corridor in the centre of the frame.
 * A hazard must appear in two consecutive frames and the same warning is not repeated for a few seconds,
 * so the user is not flooded with speech (event-based feedback).
 */
class ObstacleAlertAgent(
    private val minConfidence: Float = 0.5f,
    private val repeatGapMs: Long = 4000
) {
    private var lastCandidate: String? = null
    private var consecutive = 0
    private val lastSpoken = HashMap<String, Long>()

    /** Returns the warning text, or null if the path is clear. */
    fun check(detections: List<Detection>): String? {
        val hazard = detections
            .filter { it.confidence >= minConfidence }
            .filter { it.left < 0.7f && it.right > 0.3f }   // overlaps the central walking corridor
            .filter { it.isClose() }
            .minWithOrNull(compareBy({ it.distanceM ?: Float.MAX_VALUE }, { -it.area }))   // nearest first, else largest

        if (hazard == null) {
            lastCandidate = null; consecutive = 0
            return null
        }

        val key = hazard.label + hazard.position()
        if (key == lastCandidate) consecutive++ else { lastCandidate = key; consecutive = 1 }
        if (consecutive < 2) return null

        val now = System.currentTimeMillis()
        if (now - (lastSpoken[key] ?: 0L) < repeatGapMs) return null
        lastSpoken[key] = now

        val where = if (hazard.position() == "ahead") "ahead" else hazard.position()
        val dist = hazard.distanceText()?.let { ", $it" } ?: ""
        return "${hazard.label.replaceFirstChar { it.uppercase() }} $where$dist"
    }
}
