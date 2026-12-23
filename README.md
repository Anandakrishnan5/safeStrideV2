# Safe Stride - Android app

Multi-agent voice-based assistive navigation (Kotlin). Perception, safety alerts, vibration and mapping run on the phone; only the optional talking assistant uses the internet.

## Run it
1. Install Android Studio (Koala or newer) and open this folder. Let Gradle sync.
2. Get the model: on your PC run `pip install ultralytics tensorflow` then `python tools/export_model.py`.
   This puts `yolov8n_float16.tflite` into `app/src/main/assets/`.
2b. Depth model (walls / unknown objects): `sh tools/get_models.sh` or `powershell -File tools\get_models.ps1` (66 MB, one-off).
2c. Talking assistant (optional): copy `local.properties.example` lines `llm.apiKey=...` into `local.properties`.
3. Plug in an Android phone (Android 8.0+, USB debugging on) and press Run.
4. Allow camera, microphone and physical activity permissions.
5. For offline speech: Settings > Google > Voice > Offline speech recognition, download your language.

## Use it
Tap the screen or press Volume Down, then speak:
- "What is around me"
- "Is there a bottle" / "Where is the chair"
- "I am at the main entrance" then "Take me to the library"
- "Next", "Repeat", "Stop", "Help"
Obstacles in the walking path are announced automatically with speech and vibration.

## Code map (matches the report)
- CentralController - checks obstacles first every frame, routes voice commands
- ObstacleAlertAgent - bounding-box rule, 2-frame confirmation, no repeated warnings
- SceneDescriptionAgent / SharedSceneMemory - describes scene, stores recent detections
- QueryResponseAgent - parses spoken commands, answers from shared memory
- RouteGuidanceAgent - A* on assets/map.json, footstep-based progress
- YoloDetector, VoiceOutput, SpeechInput, Haptics - perception and I/O

## Your job next
- Replace assets/map.json with your real department map (x, y in metres).
- Test and record real numbers for Phase II: frames per second, warning delay, detection accuracy.

## Version 2 additions
| Feature | Where |
|---|---|
| See walls and *any* solid object (MiDaS depth -> metres via the floor) | DepthEstimator, DepthGeometry, Fusion |
| Vibrate when something suddenly appears | SuddenAppearanceDetector, Haptics.sudden |
| Free-talking assistant (language model + live sensor data + camera photo on request) | Assistant, LlmClient, AssistantContext |
| Build an indoor map by walking around; save places by voice; route on it | IndoorMapper, PdrTracker, MapNavigator, MapStore, MapView |

New voice commands: "start mapping" / "map this room (called X)", "remember this as my desk", "finish mapping",
"load map X", "list maps", "what have you mapped", "I am at my desk", "take me to the window" (or "to a chair").
Anything else you say goes to the assistant ("what colour is that door", "read the sign", "tell me a joke").

Off-device logic tests (need only kotlinc + JDK): `sh tools/logic-check/run.sh`
