package com.vast.safestride

/** Turns the objects in shared memory into a short spoken sentence. */
class SceneDescriptionAgent(private val memory: SharedSceneMemory) {

    fun describe(maxObjects: Int = 5): String {
        val objects = memory.recent().filter { it.confidence >= 0.4f }.take(maxObjects)
        if (objects.isEmpty()) return "I cannot see any objects clearly. Try pointing the camera forward."
        val parts = objects.map { d ->
            val near = if (d.isClose()) ", close to you" else ""
            "${article(d.label)} ${d.label} ${d.position()}$near"
        }
        return "I can see " + joinNatural(parts) + "."
    }

    private fun article(label: String) = if (label.first() in "aeiou") "an" else "a"

    private fun joinNatural(parts: List<String>): String = when (parts.size) {
        1 -> parts[0]
        2 -> "${parts[0]} and ${parts[1]}"
        else -> parts.dropLast(1).joinToString(", ") + " and " + parts.last()
    }
}
