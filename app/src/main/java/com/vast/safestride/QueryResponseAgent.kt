package com.vast.safestride

/** Understands the user's spoken request and answers questions from shared scene memory. */
class QueryResponseAgent(private val memory: SharedSceneMemory) {

    sealed class Command {
        object Start : Command()
        object Describe : Command()
        data class Find(val label: String, val spokenName: String) : Command()
        data class GoTo(val place: String) : Command()
        data class SetLocation(val place: String) : Command()
        object Next : Command()
        object Repeat : Command()
        object Stop : Command()
        object Help : Command()
        data class StartMapping(val name: String?) : Command()
        object FinishMapping : Command()
        data class Remember(val name: String) : Command()
        data class LoadMap(val name: String) : Command()
        object ListMaps : Command()
        object DescribeMap : Command()
        object Unknown : Command()
    }

    private val aliases = linkedMapOf(
        "water bottle" to "bottle", "phone" to "cell phone", "mobile" to "cell phone",
        "table" to "dining table", "desk" to "dining table", "sofa" to "couch",
        "television" to "tv", "monitor" to "tv", "screen" to "tv", "plant" to "potted plant",
        "glass" to "cup", "mug" to "cup", "people" to "person", "someone" to "person",
        "anyone" to "person", "anybody" to "person", "man" to "person", "woman" to "person",
        "fridge" to "refrigerator", "bag" to "backpack", "stool" to "chair"
    )

    fun parse(raw: String): Command {
        val t = raw.lowercase().trim()
        return when {
            t.isEmpty() -> Command.Unknown
            // ---- mapping (checked before 'start' / 'stop' so "stop mapping" is not read as plain stop) ----
            Regex("\\b(start|begin)\\b.*\\bmapping\\b|\\bbuild a map\\b|\\b(map|scan)\\b.*\\b(this|the|my)\\b.*\\b(room|office|place|area|floor|lab|house)\\b").containsMatchIn(t) ->
                Command.StartMapping(Regex("(?:called|named)\\s+(.+)$").find(t)?.groupValues?.get(1)?.trim())
            Regex("\\b(finish|stop|end|save|done|complete)\\b.*\\b(mapping|map)\\b").containsMatchIn(t) -> Command.FinishMapping
            Regex("\\b(remember|save|mark|call)\\s+(?:this|here)(?:\\s+(?:place|spot|location))?\\s+(?:as\\s+)?(.+)$").find(t) != null ->
                Command.Remember(Regex("\\b(remember|save|mark|call)\\s+(?:this|here)(?:\\s+(?:place|spot|location))?\\s+(?:as\\s+)?(.+)$").find(t)!!.groupValues[2].trim())
            Regex("\\b(list|which|what)\\b.*\\bmaps\\b").containsMatchIn(t) -> Command.ListMaps
            Regex("\\b(load|use|open)\\s+(?:the\\s+)?(?:map\\s+)?(.+?)(?:\\s+map)?$").find(t) != null && t.contains("map") ->
                Command.LoadMap(Regex("\\b(load|use|open)\\s+(?:the\\s+)?(?:map\\s+)?(.+?)(?:\\s+map)?$").find(t)!!.groupValues[2].trim())
            Regex("what.*(have you mapped|is in this (room|place|office))|describe the map|what is mapped").containsMatchIn(t) -> Command.DescribeMap
            Regex("\\b(stop|cancel|end navigation)\\b").containsMatchIn(t) -> Command.Stop
            Regex("\\b(help|what can you do)\\b").containsMatchIn(t) -> Command.Help
            Regex("\\b(next|continue)\\b").containsMatchIn(t) -> Command.Next
            Regex("\\b(repeat|say again)\\b").containsMatchIn(t) -> Command.Repeat
            Regex("\\b(i am at|i'm at|i am in|i'm in|start from|my location is)\\b").containsMatchIn(t) ->
                Command.SetLocation(t.substringAfter(" at ").ifEmpty { t })
            Regex("\\b(take me to|go to|navigate to|guide me to|route to|way to)\\b").containsMatchIn(t) ->
                Command.GoTo(t)
            Regex("\\b(start|begin|activate)\\b").containsMatchIn(t) -> Command.Start
            Regex("\\b(what|describe|around me|in front|surroundings|see)\\b").containsMatchIn(t) &&
                labelIn(t) == null -> Command.Describe
            else -> labelIn(t)?.let { Command.Find(it, spokenNameOf(t, it)) } ?: Command.Unknown
        }
    }

    fun answerFind(cmd: Command.Find): String {
        val d = memory.find(cmd.label)
        val name = cmd.spokenName
        return if (d == null) {
            "I cannot see a $name right now."
        } else {
            val near = if (d.isClose()) ", close to you" else ""
            "Yes, there is a $name ${d.position()}$near."
        }
    }

    private fun labelIn(t: String): String? {
        for ((word, label) in aliases) if (Regex("\\b$word\\b").containsMatchIn(t)) return label
        return Labels.ALL.sortedByDescending { it.length }
            .firstOrNull { Regex("\\b$it\\b").containsMatchIn(t) }
    }

    private fun spokenNameOf(t: String, label: String): String =
        aliases.entries.firstOrNull { it.value == label && Regex("\\b${it.key}\\b").containsMatchIn(t) }?.key ?: label
}
