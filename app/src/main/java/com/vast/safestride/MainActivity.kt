package com.vast.safestride

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.widget.TextView
import com.vast.safestride.BuildConfig
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var statusView: TextView
    private lateinit var previewView: PreviewView
    private lateinit var mapView: MapView

    private var voice: VoiceOutput? = null
    private var speechInput: SpeechInput? = null
    private var controller: CentralController? = null
    private var detector: YoloDetector? = null
    private var estimator: DistanceEstimator? = null
    private var depth: DepthEstimator? = null
    private var assistant: Assistant? = null
    private var mapStore: MapStore? = null
    @Volatile private var lastFrame: Bitmap? = null      // newest upright camera frame (the assistant may send it as a photo)
    @Volatile private var gyroRad = 0f
    private var prevGray: IntArray? = null
    private var frameCount = 0
    private var lastGeo: GeoResult? = null
    private var sensorManager: SensorManager? = null
    private var listening = false

    private val analysisExecutor = Executors.newSingleThreadExecutor()

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result[Manifest.permission.CAMERA] == true && result[Manifest.permission.RECORD_AUDIO] == true) {
                startApp()
            } else {
                statusView.text = "Camera and microphone permission are required."
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        statusView = findViewById(R.id.status)
        previewView = findViewById(R.id.preview)
        mapView = findViewById(R.id.mapView)
        findViewById<android.view.View>(R.id.root).setOnClickListener { startListening() }

        val needed = buildList {
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 29) add(Manifest.permission.ACTIVITY_RECOGNITION)
        }
        if (needed.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }) {
            startApp()
        } else {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun startApp() {
        val haptics = Haptics(this)
        val memory = SharedSceneMemory()

        voice = VoiceOutput(this) {
            voice?.speak("Safe Stride is ready. Tap the screen or press volume down, then ask a question. Say help for options.")
        }

        try {
            detector = YoloDetector(this)
        } catch (e: Exception) {
            statusView.text = "Model missing: add yolov8n.tflite to app/src/main/assets (see README)."
            voice?.speak("The detection model is missing.")
        }

        estimator = DistanceEstimator(this)

        // Depth model = the "see everything" layer (walls, unknown objects). App still runs on YOLO alone without it.
        depth = try { DepthEstimator(this) } catch (e: Exception) {
            statusView.text = "Depth model missing (walls will not be detected): run tools/get_models to add midas_small.tflite"
            null
        }

        val store = MapStore(this)
        mapStore = store
        val llm = LlmClient(BuildConfig.LLM_API_KEY, BuildConfig.LLM_MODEL)
        assistant = Assistant(llm, { lastFrame }, { controller?.assistantContext() ?: "" })

        val ctrl = CentralController(
            voice!!, haptics, memory,
            SceneDescriptionAgent(memory), ObstacleAlertAgent(),
            RouteGuidanceAgent(this), QueryResponseAgent(memory),
            assistant, store
        )
        controller = ctrl

        speechInput = SpeechInput(
            this,
            onText = { text -> finishListening(); statusView.text = "You: $text"; ctrl.onUserSpeech(text) },
            onFailure = { msg -> finishListening(); statusView.text = msg; ctrl.onError(msg) }
        )

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        registerStepSensor()
        startCamera(ctrl)
    }

    private fun startCamera(ctrl: CentralController) {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(analysisExecutor) { proxy -> analyse(proxy, ctrl) }
            provider.unbindAll()
            provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyse(proxy: ImageProxy, ctrl: CentralController) {
        try {
            val bitmap = proxy.toBitmap()
            val rot = proxy.imageInfo.rotationDegrees
            val upright = if (rot != 0) {
                val m = Matrix().apply { postRotate(rot.toFloat()) }
                Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
            } else bitmap
            lastFrame = upright
            val est = estimator ?: return

            // 1) YOLO: names what it knows (chair, person, tv ...)
            val named = (detector?.detect(upright) ?: emptyList()).map { est.enrich(it, rot) }

            // 2) Depth geometry: finds ANY solid thing (wall, pillar, unknown object) with a distance. Every 2nd frame.
            val tv = est.tanHalfV(rot)
            val th = tv * upright.width / upright.height
            frameCount++
            val d = depth
            if (d != null && frameCount % 2 == 0) {
                lastGeo = DepthGeometry.process(d.estimate(upright), d.size, d.size, est.pitchDownRadians, est.phoneHeightM, tv, th)
            }
            val detections = Fusion.merge(named, lastGeo)

            // 3) cheap motion cue for the "something suddenly appeared" vibration
            val gray = grayThumb(upright)
            val change = FrameDiff.centerChange(prevGray, gray)
            prevGray = gray

            ctrl.onFrame(detections, CentralController.FrameInfo(lastGeo, gyroRad, change, th))
            runOnUiThread {
                statusView.text = if (detections.isEmpty()) "Nothing detected"
                else detections.take(4).joinToString("\n") {
                    "${it.label} ${(it.confidence * 100).toInt()}% ${it.position()}" +
                        (it.distanceM?.let { m -> " %.1fm".format(m) } ?: "")
                }
                val md = ctrl.mapViewData()
                mapView.visibility = if (md != null) android.view.View.VISIBLE else android.view.View.GONE
                mapView.data = md; mapView.invalidate()
            }
        } finally {
            proxy.close()
        }
    }

    private fun grayThumb(src: Bitmap): IntArray {
        val t = Bitmap.createScaledBitmap(src, FrameDiff.W, FrameDiff.H, true)
        val px = IntArray(FrameDiff.W * FrameDiff.H); t.getPixels(px, 0, FrameDiff.W, 0, 0, FrameDiff.W, FrameDiff.H)
        if (t !== src) t.recycle()
        return IntArray(px.size) { i -> val p = px[i]; (((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF)) / 3 }
    }

    private fun startListening() {
        if (controller == null || listening) return
        listening = true
        voice?.muted = true          // stop the app from talking while the mic is open
        voice?.stop()
        statusView.text = "Listening..."
        Haptics(this).tick()
        // short pause so the last spoken syllables and the vibration are over before the mic opens
        Handler(Looper.getMainLooper()).postDelayed({ speechInput?.listen() }, 500)
    }

    private fun finishListening() {
        listening = false
        voice?.muted = false
    }

    // Volume down = listen button, easier to find than the screen for a blind user.
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) { startListening(); return true }
        return super.onKeyDown(keyCode, event)
    }

    // ---------- footstep sensor for route progress, gravity sensor for distance estimation ----------

    private fun registerStepSensor() {
        val sensor = sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)
        if (sensor != null) sensorManager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        val gravity = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        if (gravity != null) sensorManager?.registerListener(this, gravity, SensorManager.SENSOR_DELAY_GAME)
        // compass heading (for the map and turn cues) and gyroscope (so turning the phone is not mistaken for something appearing)
        sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_STEP_DETECTOR) controller?.onFootstep()
        if (event?.sensor?.type == Sensor.TYPE_GRAVITY) estimator?.onGravity(event.values)
        if (event?.sensor?.type == Sensor.TYPE_GYROSCOPE) {
            val v = event.values; gyroRad = Math.sqrt((v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).toDouble()).toFloat()
        }
        if (event?.sensor?.type == Sensor.TYPE_ROTATION_VECTOR) {
            // direction the BACK CAMERA faces, valid with the phone held upright (portrait)
            val r = FloatArray(9); val r2 = FloatArray(9); val o = FloatArray(3)
            SensorManager.getRotationMatrixFromVector(r, event.values)
            SensorManager.remapCoordinateSystem(r, SensorManager.AXIS_X, SensorManager.AXIS_Z, r2)
            SensorManager.getOrientation(r2, o)
            controller?.onHeading((Math.toDegrees(o[0].toDouble()) + 360.0) % 360.0)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onDestroy() {
        super.onDestroy()
        sensorManager?.unregisterListener(this)
        speechInput?.destroy()
        voice?.shutdown()
        detector?.close()
        depth?.close()
        analysisExecutor.shutdown()
    }
}
