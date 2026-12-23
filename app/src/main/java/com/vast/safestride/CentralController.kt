package com.vast.safestride

import com.vast.safestride.VoiceOutput.Priority
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin

/**
 * Central Controller (report section 3.2). Every camera frame goes to the safety checks FIRST:
 *   1. sudden-appearance detector -> vibration at once (always on, never waits for speech)
 *   2. obstacle agent             -> spoken warning with HIGH priority (interrupts everything)
 * Everything else (mapping, routes, the talking assistant) runs after, so none of it can delay a warning.
 */
class CentralController(
    private val voice: VoiceOutput,
    private val haptics: Haptics,
    val memory: SharedSceneMemory,
    private val sceneAgent: SceneDescriptionAgent,
    private val obstacleAgent: ObstacleAlertAgent,
    private val routeAgent: RouteGuidanceAgent,
    private val queryAgent: QueryResponseAgent,
    private val assistant: Assistant?,
    private val mapStore: MapStore
) {
    /** Extra per-frame inputs gathered by the activity. */
    class FrameInfo(val geo: GeoResult?, val gyroRad: Float, val centerChange: Float?, val tanHalfH: Double)

    /** Automatic obstacle announcements stay OFF until the user says start or describe. */
    @Volatile var monitoring = false

    private val lock = Any()
    val pdr = PdrTracker()
    val mapper = IndoorMapper()
    val mapNav = MapNavigator()
    private val sudden = SuddenAppearanceDetector()

    /** Called for every analysed camera frame (background thread). */
    fun onFrame(detections: List<Detection>, info: FrameInfo? = null) {
        memory.update(detections)

        if (info != null) {
            // (1) something suddenly appeared -> vibrate immediately; speak only if monitoring is on
            val closeNamed = detections.filter {
                it.confidence >= 0.5f && it.left < 0.7f && it.right > 0.3f && it.isClose() && it.label !in Labels.GEOMETRY
            }.map { it.label }.toSet()
            val ev = sudden.update(System.currentTimeMillis(), info.geo?.nearestLaneM, closeNamed, info.gyroRad, info.centerChange)
            if (ev != null) {
                haptics.sudden(ev.distanceM)
                if (monitoring) voice.speak("Careful, ${ev.reason}", Priority.HIGH)
            }
            // (3) feed the map while the user is mapping
            if (mapper.active) feedMapper(detections, info)
        }

        if (!monitoring) return
        val warning = obstacleAgent.check(detections)
        if (warning != null) {
            haptics.warn()
            voice.speak(warning, Priority.HIGH)
        }
    }

    private fun feedMapper(detections: List<Detection>, info: FrameInfo) {
        synchronized(lock) {
            val geo = info.geo
            if (geo != null && geo.scaleOk) for (p in geo.points) mapper.onSolidPoint(pdr.toMap(p[0].toDouble(), p[1].toDouble()))
            for (d in detections) {
                val dist = d.distanceM ?: continue
                if (d.confidence < 0.5f || dist > 5f || d.label in IndoorMapper.IGNORED) continue
                val bearing = atan((d.centerX - 0.5) * 2 * info.tanHalfH)
                mapper.onLandmark(d.label, pdr.toMap(dist * cos(bearing), dist * sin(bearing)))
            }
        }
    }

    /** Called when the user finished speaking (main thread). */
    fun onUserSpeech(text: String) {
        when (val cmd = queryAgent.parse(text)) {
            is QueryResponseAgent.Command.Start -> { monitoring = true; voice.speak("Started. I will warn you about obstacles.") }
            is QueryResponseAgent.Command.Describe -> { monitoring = true; voice.speak(sceneAgent.describe()) }
            is QueryResponseAgent.Command.Find -> voice.speak(queryAgent.answerFind(cmd))
            is QueryResponseAgent.Command.SetLocation -> setLocation(cmd.place)
            is QueryResponseAgent.Command.GoTo -> goTo(cmd.place)
            is QueryResponseAgent.Command.Next ->
                voice.speak(if (mapNav.active()) "Keep walking. I will tell you when to turn." else routeAgent.next())
            is QueryResponseAgent.Command.Repeat -> voice.speak(if (mapNav.active()) mapNav.repeat() else routeAgent.repeat())
            is QueryResponseAgent.Command.Stop -> { monitoring = false; mapNav.cancel(); routeAgent.cancelRoute(); voice.speak("Okay, stopped.") }
            is QueryResponseAgent.Command.Help -> voice.speak(HELP)
            is QueryResponseAgent.Command.StartMapping -> startMapping(cmd.name)
            is QueryResponseAgent.Command.FinishMapping -> finishMapping()
            is QueryResponseAgent.Command.Remember -> remember(cmd.name)
            is QueryResponseAgent.Command.LoadMap -> loadMap(cmd.name)
            is QueryResponseAgent.Command.ListMaps -> {
                val n = mapStore.names()
                voice.speak(if (n.isEmpty()) "You have no saved maps. Say start mapping to make one." else "Your maps are: ${n.joinToString(", ")}.")
            }
            is QueryResponseAgent.Command.DescribeMap -> {
                val m = synchronized(lock) { mapper.map ?: mapNav.map }
                voice.speak(if (m != null) mapper.describe(m) else sceneAgent.describe())
            }
            is QueryResponseAgent.Command.Unknown -> talk(text)
        }
    }

    // ---------- free conversation ----------

    private fun talk(text: String) {
        val a = assistant
        if (a == null) voice.speak("Sorry, I did not understand. Say help to hear what I can do.")
        else a.ask(text) { reply -> voice.speak(reply) }
    }

    /** What the assistant is told about the user's surroundings. */
    fun assistantContext(): String {
        val m = synchronized(lock) { mapper.map ?: mapNav.map }
        val route = if (mapNav.active()) "to ${mapNav.destination}" else routeAgent.routeSummary()
        return AssistantContext.build(memory.recent(), routeAgent.currentPlace(), route, m?.let { mapper.describe(it) })
    }

    // ---------- mapping ----------

    private fun startMapping(name: String?) {
        val n = name ?: ("map " + java.text.SimpleDateFormat("d MMM HH mm", java.util.Locale.getDefault()).format(java.util.Date()))
        synchronized(lock) { mapNav.cancel(); mapper.start(n, pdr.x.toFloat(), pdr.z.toFloat()) }
        monitoring = true
        voice.speak("Mapping $n. Walk around and touch things you want me to know about. " +
            "Say remember this as, and a name, to save a place. Say finish mapping when you are done.")
    }

    private fun remember(name: String) {
        if (!mapper.active) { voice.speak("Say start mapping first."); return }
        synchronized(lock) { mapper.remember(name, pdr.x.toFloat(), pdr.z.toFloat()) }
        haptics.tick(); voice.speak("Saved $name.")
    }

    private fun finishMapping() {
        val m = synchronized(lock) { mapper.finish() }
        if (m == null) { voice.speak("I am not mapping right now."); return }
        mapStore.save(m); synchronized(lock) { mapNav.map = m }
        voice.speak("Map saved. " + mapper.describe(m))
    }

    private fun loadMap(name: String) {
        val m = mapStore.load(name)
        if (m == null) { voice.speak("I could not find a map called $name. Say list maps to hear yours."); return }
        synchronized(lock) { mapNav.map = m; mapNav.cancel() }
        voice.speak("Loaded ${m.name}. " + (if (m.places.isEmpty()) "" else "Places: ${m.places.keys.joinToString(", ")}. ") +
            "Tell me where you are, for example, I am at ${m.places.keys.firstOrNull() ?: "the entrance"}.")
    }

    private fun setLocation(spoken: String) {
        val m = mapNav.map
        val hit = m?.places?.entries?.firstOrNull { spoken.contains(it.key) }
        if (hit != null) {
            synchronized(lock) { pdr.setPosition(hit.value[0].toDouble(), hit.value[1].toDouble()); mapNav.cancel() }
            voice.speak("Okay, you are at ${hit.key}.")
        } else voice.speak(routeAgent.setLocation(spoken))
    }

    private fun goTo(spoken: String) {
        val tgt = synchronized(lock) { mapNav.resolve(spoken, pdr.x.toFloat(), pdr.z.toFloat()) }
        if (tgt != null) {
            val msg = synchronized(lock) { mapNav.start(tgt.first, tgt.second, pdr.x.toFloat(), pdr.z.toFloat(), pdr.headingDeg) }
            voice.speak(msg)
        } else voice.speak(routeAgent.startRoute(spoken))
    }

    // ---------- sensors ----------

    fun onHeading(azimuthDeg: Double) = synchronized(lock) { pdr.onHeading(azimuthDeg) }

    /** Called for each footstep from the step detector. */
    fun onFootstep() {
        val say = synchronized(lock) {
            pdr.onStep()
            if (mapper.active) mapper.onStep(pdr.x.toFloat(), pdr.z.toFloat())
            mapNav.onMove(pdr.x.toFloat(), pdr.z.toFloat(), pdr.headingDeg, System.currentTimeMillis())
        }
        say?.let { voice.speak(it) }
        routeAgent.onFootstep()?.let { voice.speak(it) }
    }

    fun mapViewData(): MapView.Data? = synchronized(lock) {
        val building = mapper.active
        val m = mapper.map ?: mapNav.map ?: return null
        MapView.Data(m, pdr.x.toFloat(), pdr.z.toFloat(), pdr.headingDeg, building)
    }

    fun onError(message: String) = voice.speak(message)

    companion object {
        const val HELP = "Say start to begin obstacle warnings, and stop to end them. You can ask: what is around me. Is there a wall ahead. " +
            "To make a map, say start mapping, then walk around and say remember this as, and a name. Say finish mapping to save it. " +
            "Say load map, and its name, then I am at, and a place, then take me to, and a place. " +
            "You can also just talk to me about anything."
    }
}
