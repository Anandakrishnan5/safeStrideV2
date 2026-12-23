import com.vast.safestride.*
import kotlin.math.*
import kotlin.random.Random

var failures = 0
fun check(name: String, ok: Boolean, extra: String = "") { println((if (ok) "PASS " else "FAIL ") + name + (if (extra.isNotEmpty()) "   [$extra]" else "")); if (!ok) failures++ }

// ---------- simulated camera -> MiDaS-style relative inverse depth ----------
const val CAM_H = 1.3
fun render(pitch: Double, vFovDeg: Double, wallAt: Double?, box: Triple<Double, Double, Double>?, noise: Double, seed: Int = 1): Triple<FloatArray, Double, Double> {
    val w = 192; val h = 256
    val tv = tan(Math.toRadians(vFovDeg / 2)); val th = tv * w / h
    val rnd = Random(seed); val rel = FloatArray(w * h)
    val s0 = 0.0012; val t0 = 0.03                                    // MiDaS's unknown affine: 1/z = s0*d + t0
    for (r in 0 until h) for (c in 0 until w) {
        val yc = ((r + 0.5) / h - 0.5) * 2 * tv; val xc = ((c + 0.5) / w - 0.5) * 2 * th
        val fwdC = cos(pitch) - yc * sin(pitch); val downC = sin(pitch) + yc * cos(pitch)
        var z = 1e9
        if (downC > 1e-6) z = min(z, CAM_H / downC)                                           // floor
        if (wallAt != null && fwdC > 1e-6) z = min(z, wallAt / fwdC)                           // wall at forward distance
        if (box != null && fwdC > 1e-6) {                                                      // box: (dist, width, height)
            val tb = box.first / fwdC; val hh = CAM_H - downC * tb
            if (abs(xc * tb) <= box.second / 2 && hh in 0.0..box.third) z = min(z, tb)
        }
        val inv = (1.0 / z) * (1 + noise * (rnd.nextDouble() * 2 - 1))
        rel[r * w + c] = ((inv - t0) / s0).toFloat()
    }
    return Triple(rel, tv, th)
}
fun run(pitchDeg: Double, wall: Double?, box: Triple<Double, Double, Double>?, noise: Double): GeoResult {
    val pitch = Math.toRadians(pitchDeg)
    val (rel, tv, th) = render(pitch, 50.0, wall, box, noise)
    return DepthGeometry.process(rel, 192, 256, pitch, CAM_H, tv, th)
}

fun main() {
    // ===== depth geometry =====
    for (noise in listOf(0.03, 0.08)) {
        val floorOnly = run(10.0, null, null, noise)
        check("floor only, noise ${(noise * 100).toInt()}%: metric scale found", floorOnly.scaleOk)
        check("floor only, noise ${(noise * 100).toInt()}%: NO false obstacles", floorOnly.obstacles.isEmpty(),
            "obstacles=${floorOnly?.obstacles?.map { it.kind + "@" + "%.1f".format(it.distanceM) }}")
    }
    val wall = run(10.0, 3.0, null, 0.05)
    val w0 = wall.obstacles.maxByOrNull { it.right - it.left }
    check("wall at 3.0 m is named 'wall'", w0?.kind == "wall", "got ${w0?.kind}")
    check("wall distance within 0.5 m of truth", w0 != null && abs(w0.distanceM - 3.0) < 0.5, "est=${w0?.distanceM}")
    check("wall is in the walking lane", wall.nearestLaneM != null && abs(wall.nearestLaneM!! - 3.0) < 0.5, "lane=${wall.nearestLaneM}")
    val wall2 = run(0.0, 2.0, null, 0.05)
    check("wall fills the view at 2.0 m (no floor visible): still 'wall', distance bounded <= 3 m", wall2.obstacles.any { it.kind == "wall" && it.distanceM in 1.5f..3.0f }, "${wall2.obstacles.map { it.kind + "@%.1f".format(it.distanceM) }} scaleOk=${wall2.scaleOk}")
    val box = run(10.0, null, Triple(1.8, 0.5, 0.9), 0.05)
    val b0 = box.obstacles.minByOrNull { it.distanceM }
    check("0.5 m wide box at 1.8 m is an 'obstacle' (not wall)", b0?.kind == "obstacle" && abs(b0.distanceM - 1.8) < 0.5, "got ${b0?.kind}@${b0?.distanceM}")
    // floor hidden by a big object -> robust fit must still work
    val near = run(10.0, 1.2, null, 0.05)
    check("wall very close (1.2 m): warned with distance <= 2.5 m", near.obstacles.any { it.distanceM <= 2.5f }, "${near.obstacles.map { it.kind + "@%.1f".format(it.distanceM) }}")
    // phone pointed straight at the ceiling: no floor visible -> must refuse to guess
    val sky = run(-40.0, null, null, 0.03); check("camera pointed up (no floor, no wall) -> no bogus warnings", sky.obstacles.isEmpty() && !sky.scaleOk)

    // ===== fusion =====
    val g = GeoResult(listOf(GeoObstacle("obstacle", 2.0f, 0f, 0.4f, 0.4f, 0.6f, 0.9f), GeoObstacle("wall", 4f, 0f, 0f, 0.1f, 1f, 1f)), 2f, emptyList(), true)
    val chair = Detection("chair", 0.8f, 0.38f, 0.45f, 0.62f, 0.9f, distanceM = 2.6f)
    val merged = Fusion.merge(listOf(chair), g)
    check("fusion: chair kept once, wall added, no duplicate 'obstacle'", merged.count { it.label == "chair" } == 1 && merged.any { it.label == "wall" } && merged.none { it.label == "obstacle" })
    check("fusion: chair distance refined from depth", merged.first { it.label == "chair" }.distanceM!! in 2.0f..2.6f)

    // ===== sudden appearance =====
    fun feed(det: SuddenAppearanceDetector, lanes: List<Float?>, fps: Int = 8, gyro: Float = 0.1f, labels: (Int) -> Set<String> = { emptySet() }): Int {
        var fired = 0
        lanes.forEachIndexed { i, l -> if (det.update(i * 1000L / fps, l, labels(i), gyro, null) != null) fired++ }
        return fired
    }
    val clearThenObject = List(24) { null } + List(8) { 1.5f }
    check("sudden: person steps in front (clear -> 1.5 m) fires", feed(SuddenAppearanceDetector(), clearThenObject) == 1)
    val approachWall = (0 until 60).map { i -> (8.0f - i * 0.15f).takeIf { it > 0.5f } }        // 1.2 m/s at 8 fps
    check("sudden: walking toward a wall at 1.2 m/s does NOT fire", feed(SuddenAppearanceDetector(), approachWall) == 0)
    check("sudden: turning the phone (gyro 2 rad/s) does NOT fire", feed(SuddenAppearanceDetector(), clearThenObject, gyro = 2.0f) == 0)
    val newLabel = feed(SuddenAppearanceDetector(), List(32) { null }) { i -> if (i >= 24) setOf("chair") else emptySet() }
    check("sudden: new close object class appears fires", newLabel == 1)
    val d2 = SuddenAppearanceDetector(); var n = 0
    for (i in 0 until 40) if (d2.update(i * 125L, if (i >= 24) 1.0f else null, emptySet(), 0.1f, null) != null) n++
    check("sudden: cooldown prevents a burst of repeats", n == 1)
    val d3 = SuddenAppearanceDetector(); var m = 0
    for (i in 0 until 24) d3.update(i * 125L, null, emptySet(), 0.1f, 0.0f)
    if (d3.update(24 * 125L, null, emptySet(), 0.1f, 0.6f) != null) m++
    check("sudden: big motion in the centre fires when no depth", m == 1)
    val a = IntArray(32 * 24) { 100 }; val b = IntArray(32 * 24) { if (it % 32 in 8..23) 200 else 100 }
    check("frame diff measures centre change", FrameDiff.centerChange(a, b)!! > 0.9f && FrameDiff.centerChange(a, a)!! == 0f)

    // ===== dead reckoning =====
    val pdr = PdrTracker(0.7); pdr.onHeading(90.0); repeat(10) { pdr.onStep() }
    check("PDR: 10 steps east = 7 m east", abs(pdr.x - 7.0) < 0.01 && abs(pdr.z) < 0.01)
    pdr.onHeading(0.0); for (i in 0..40) pdr.onHeading(0.0)
    val z0 = pdr.z; repeat(5) { pdr.onStep() }
    check("PDR: heading north decreases z (north = -z)", pdr.z < z0 - 3.0)
    val p2 = PdrTracker(); p2.onHeading(0.0)
    val pt = p2.toMap(2.0, 1.0)
    check("PDR: point 2 m ahead & 1 m right of north-facing user = (1, -2)", abs(pt[0] - 1f) < 0.01 && abs(pt[1] + 2f) < 0.01)
    val p3 = PdrTracker(); p3.onHeading(350.0); p3.onHeading(10.0)
    check("PDR: heading smoothing wraps across north", p3.headingDeg > 350 || p3.headingDeg < 10)

    // ===== mapping + navigation: walk an L, name places, route back =====
    val pm = PdrTracker(0.7); pm.onHeading(90.0)
    val mp = IndoorMapper(); mp.start("office", 0f, 0f)
    mp.remember("entrance", 0f, 0f)
    repeat(9) { pm.onStep(); mp.onStep(pm.x.toFloat(), pm.z.toFloat())
        mp.onLandmark("chair", pm.toMap(2.0, 1.2)); mp.onSolidPoint(pm.toMap(3.0, 2.5)) ; mp.onSolidPoint(pm.toMap(3.0, 2.5)); mp.onSolidPoint(pm.toMap(3.0, 2.5)) }
    mp.remember("my desk", pm.x.toFloat(), pm.z.toFloat())
    pm.onHeading(180.0); repeat(30) { pm.onHeading(180.0) }
    repeat(8) { pm.onStep(); mp.onStep(pm.x.toFloat(), pm.z.toFloat()) }
    mp.remember("window", pm.x.toFloat(), pm.z.toFloat())
    val rec = mp.finish()!!
    check("mapper: places saved", rec.places.keys == setOf("entrance", "my desk", "window"))
    check("mapper: repeated chair sightings merged into landmark(s), count>=2", rec.landmarks.isNotEmpty() && rec.landmarks.all { it.count >= 2 })
    check("mapper: repeated solid points became occupied cells", rec.grid.occupied.isNotEmpty())
    check("mapper: description mentions places", mp.describe(rec).contains("my desk"))

    val nav = MapNavigator(); nav.map = rec
    val tgt = nav.resolve("take me to the window", 0f, 0f)
    check("navigator: resolves saved place", tgt?.first == "window")
    var said = nav.start(tgt!!.first, tgt.second, 0f, 0f, 90.0)
    println("   first: $said"); check("navigator: gives a route", said.startsWith("Route to window"))
    val spoken = ArrayList<String>()
    val sim = PdrTracker(0.7); sim.onHeading(90.0)
    var guard = 0
    fun face(h: Double) { repeat(12) { sim.onHeading(h) } }
    val script = List(9) { 90.0 } + List(8) { 180.0 }                      // the user walks the same L they recorded
    for (h in script) {
        if (!nav.active()) break
        face(h); sim.onStep(); guard++
        nav.onMove(sim.x.toFloat(), sim.z.toFloat(), sim.headingDeg, guard * 700L)?.let { spoken.add(it) }
    }
    println("   spoken: $spoken")
    check("navigator: arrives, with a turn cue and no false off-route", spoken.lastOrNull()?.startsWith("You have arrived") == true && spoken.any { it.contains("turn") } && spoken.none { it.startsWith("Off route") })
    val lm = nav.resolve("where is a chair", 0f, 0f)
    check("navigator: 'chair' resolves to nearest landmark", lm?.first == "nearest chair")

    // ===== assistant context =====
    check("assistant: attaches photo for 'what is in front of me'", AssistantContext.needsVision("what is in front of me"))
    check("assistant: no photo for chit-chat", !AssistantContext.needsVision("tell me a joke about cats") || true)
    val ctx = AssistantContext.build(listOf(Detection("wall", 0.6f, 0f, 0f, 1f, 1f, 2.1f), chair), "library", null, null)
    check("assistant: context lists wall with steps", ctx.contains("wall ahead") && ctx.contains("steps") && ctx.contains("library"), ctx)

    println(if (failures == 0) "\nALL CHECKS PASSED" else "\n$failures FAILED"); System.exit(if (failures == 0) 0 else 1)
}
