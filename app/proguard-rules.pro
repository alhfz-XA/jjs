# MediaPipe task classes are accessed through public APIs and model metadata.
-keep class com.google.mediapipe.** { *; }
-dontwarn com.google.mediapipe.**

# Preserve accessibility service declarations and annotated Android components.
-keep class com.motionflow.airgesture.** extends android.accessibilityservice.AccessibilityService { *; }
-keep class com.motionflow.airgesture.** extends android.service.quicksettings.TileService { *; }
