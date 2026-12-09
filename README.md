# MotionFlow 1.0.1 — Android Air Gesture Control

MotionFlow is a native Android application that detects open-hand movement with the front camera and maps four directional movements to Android actions.

## Project targets

- Minimum Android version: Android 8.0 (API 26)
- Compile SDK: 35
- Target SDK: 35
- Language: Kotlin
- Camera pipeline: CameraX ImageAnalysis
- Hand landmarks: MediaPipe Tasks Vision Hand Landmarker
- System actions: Android AccessibilityService
- Runtime inference: on-device; no video upload and no recording

## Gestures and default actions

| Hand movement | Default action |
|---|---|
| Left | Back |
| Right | Recent apps |
| Up | Scroll page down |
| Down | Scroll page up |

Every direction can be remapped in the app. Available actions are No action, Back, Home, Recent apps, Notifications, Quick settings, Scroll page up, and Scroll page down.

The detector uses a movement threshold, a dominant-axis check, an action cooldown, and a release/neutral-state gate to avoid repeatedly firing while the hand remains in motion. Open-palm filtering is enabled by default and can be disabled in settings.

## Source layout

```text
MotionFlow/
├── .github/workflows/build.yml
├── app/
│   ├── build.gradle.kts
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── java/com/motionflow/airgesture/
│       │   │   ├── MainActivity.kt
│       │   │   ├── MotionFlowTileService.kt
│       │   │   ├── accessibility/GestureAccessibilityService.kt
│       │   │   ├── camera/YuvBitmapConverter.kt
│       │   │   ├── gesture/GesturePreferences.kt
│       │   │   ├── gesture/HandGestureEngine.kt
│       │   │   └── service/MotionFlowCameraService.kt
│       │   └── res/
│       └── test/java/com/motionflow/airgesture/gesture/HandGestureEngineTest.kt
├── build.gradle.kts
├── gradle.properties
└── settings.gradle.kts
