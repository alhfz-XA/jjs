package com.motionflow.airgesture

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.content.ContextCompat
import com.motionflow.airgesture.gesture.GesturePreferences
import com.motionflow.airgesture.service.MotionFlowCameraService

/** Quick Settings tile used as a user-visible on/off switch for the camera service. */
class MotionFlowTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        val tile = qsTile ?: return
        if (MotionFlowCameraService.isRunning) {
            stopGestureService()
            return
        }
        if (!hasMinimumPermissions()) {
            openConfigurationScreen()
            updateTileState()
            return
        }
        startGestureService()
        tile.state = Tile.STATE_ACTIVE
        tile.label = "MotionFlow"
        setTileSubtitle(tile, "Starting")
        tile.updateTile()
    }

    private fun hasMinimumPermissions(): Boolean {
        val cameraGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        val accessibilityEnabled = GesturePreferences.isAccessibilityServiceEnabled(this)
        return cameraGranted && accessibilityEnabled
    }

    private fun startGestureService() {
        try {
            MotionFlowCameraService.start(this)
            Log.i(TAG, "Quick Settings started gesture control")
        } catch (exception: Exception) {
            Log.e(TAG, "Quick Settings could not start camera service", exception)
            openConfigurationScreen()
        }
    }

    private fun stopGestureService() {
        try {
            MotionFlowCameraService.stop(this)
            Log.i(TAG, "Quick Settings stopped gesture control")
        } catch (exception: Exception) {
            Log.e(TAG, "Quick Settings could not stop camera service", exception)
        }
        updateTileState()
    }

    private fun openConfigurationScreen() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        try {
            startActivityAndCollapse(intent)
        } catch (exception: Exception) {
            Log.w(TAG, "Could not open MotionFlow settings from tile", exception)
            try {
                startActivity(intent)
            } catch (secondException: Exception) {
                Log.e(TAG, "Could not launch app activity", secondException)
            }
        }
    }

    private fun updateTileState() {
        val tile = qsTile ?: return
        val running = MotionFlowCameraService.isRunning
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "MotionFlow"
        setTileSubtitle(tile, if (running) "Gesture control on" else "Gesture control off")
        setTileContentDescription(
            tile,
            if (running) "Turn MotionFlow gesture control off" else "Turn MotionFlow gesture control on"
        )
        tile.updateTile()
    }

    override fun onStopListening() {
        super.onStopListening()
        Log.v(TAG, "Quick Settings tile stopped listening")
    }

    override fun onTileAdded() {
        super.onTileAdded()
        updateTileState()
    }

    override fun onTileRemoved() {
        super.onTileRemoved()
        Log.i(TAG, "MotionFlow Quick Settings tile removed")
    }

    override fun onDestroy() {
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        updateTileState()
        return super.onStartCommand(intent, flags, startId)
    }

    private fun hasCameraPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasAccessibilityPermission(): Boolean {
        return GesturePreferences.isAccessibilityServiceEnabled(this)
    }

    private fun hasOverlayPermission(): Boolean {
        return GesturePreferences.hasOverlayPermission(this)
    }

    private fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun updateTileForMissingSetup() {
        val tile = qsTile ?: return
        val cameraOk = hasCameraPermission()
        val accessibilityOk = hasAccessibilityPermission()
        tile.state = Tile.STATE_INACTIVE
        tile.label = "MotionFlow"
        setTileSubtitle(
            tile,
            when {
                !cameraOk -> "Camera permission needed"
                !accessibilityOk -> "Enable accessibility"
                else -> "Ready to start"
            }
        )
        tile.updateTile()
    }

    private fun updateTileForRunningState() {
        val tile = qsTile ?: return
        tile.state = if (MotionFlowCameraService.isRunning) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "MotionFlow"
        setTileSubtitle(
            tile,
            if (MotionFlowCameraService.isRunning) "Gesture control on" else "Gesture control off"
        )
        tile.updateTile()
    }

    private fun shouldOpenSetupScreen(): Boolean {
        return !hasCameraPermission() || !hasAccessibilityPermission()
    }

    private fun handleStartFailure(reason: String) {
        Log.w(TAG, "Start request needs app setup: $reason")
        updateTileForMissingSetup()
        openConfigurationScreen()
    }

    private fun describeOptionalPermissions(): String {
        return buildString {
            append("overlay=")
            append(hasOverlayPermission())
            append(", notification=")
package com.motionflow.airgesture.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import com.motionflow.airgesture.MainActivity
import com.motionflow.airgesture.R
import com.motionflow.airgesture.accessibility.GestureAccessibilityService
import com.motionflow.airgesture.camera.YuvBitmapConverter
import com.motionflow.airgesture.gesture.GesturePreferences
import com.motionflow.airgesture.gesture.HandGestureEngine
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** CameraX foreground service. Camera frames are processed locally and never recorded. */
class MotionFlowCameraService : LifecycleService() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var cameraExecutor: ExecutorService? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var handLandmarker: HandLandmarker? = null
    private var gestureEngine: HandGestureEngine? = null
    private var overlayWindowManager: WindowManager? = null
    private var overlayView: TextView? = null
    private var lastInferenceAtMs = 0L
    private var lastNotificationText = "Starting camera"
    private var isShuttingDown = false
    private var frameCounter = 0L
    private var inferenceCounter = 0L
    private var failedFrameCounter = 0L

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        cameraExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "MotionFlow-Camera-Analyzer").apply { priority = Thread.NORM_PRIORITY - 1 }
        }
        gestureEngine = HandGestureEngine()
        refreshEngineConfiguration()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopCameraService()
            return START_NOT_STICKY
        }
        if (!GesturePreferences.hasCameraPermission(this)) {
            updateNotification("Camera permission is required")
            stopSelf()
            return START_NOT_STICKY
        }
        if (isShuttingDown) return START_NOT_STICKY
        startAsForeground()
        ensureOverlay()
        startCameraProvider()
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val notification = buildNotification("Preparing hand tracking")
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        isRunning = true
    }

    private fun startCameraProvider() {
        try {
            val providerFuture = ProcessCameraProvider.getInstance(this)
            providerFuture.addListener({
                if (isShuttingDown) return@addListener
                try {
                    cameraProvider = providerFuture.get()
                    initializeHandLandmarker()
                    bindCameraAnalysis()
                } catch (exception: Exception) {
                    Log.e(TAG, "Camera initialization failed", exception)
                    updateNotification("Camera could not start")
                    updateOverlay("CAMERA ERROR")
                    stopSelf()
                }
            }, ContextCompat.getMainExecutor(this))
        } catch (exception: Exception) {
            Log.e(TAG, "Could not request CameraX provider", exception)
            updateNotification("Camera service unavailable")
            stopSelf()
        }
    }

    private fun initializeHandLandmarker() {
        if (handLandmarker != null) return
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(MODEL_ASSET_NAME)
            .build()
        val options = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.VIDEO)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.58f)
            .setMinHandPresenceConfidence(0.58f)
            .setMinTrackingConfidence(0.58f)
            .build()
        handLandmarker = HandLandmarker.createFromOptions(this, options)
        updateNotification("Hand tracking ready")
        updateOverlay("SHOW OPEN PALM")
    }

    private fun bindCameraAnalysis() {
        val provider = cameraProvider ?: return
        val executor = cameraExecutor ?: return
        val analysis = ImageAnalysis.Builder()
            .setTargetResolution(Size(320, 240))
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
            .build()

        analysis.setAnalyzer(executor) { image -> analyzeFrame(image) }
        try {
            provider.unbindAll()
            provider.bindToLifecycle(
                this,
                CameraSelector.DEFAULT_FRONT_CAMERA,
                analysis
            )
            imageAnalysis = analysis
            updateNotification("Active • front camera")
            updateOverlay("MOTIONFLOW ACTIVE")
            Log.i(TAG, "Front camera analysis bound")
        } catch (exception: Exception) {
            Log.e(TAG, "Could not bind front camera", exception)
            updateNotification("Front camera could not be opened")
            updateOverlay("CAMERA UNAVAILABLE")
            stopSelf()
        }
    }

    private fun analyzeFrame(image: ImageProxy) {
        frameCounter++
        val now = SystemClock.elapsedRealtime()
        val minimumFrameInterval = 125L
        if (now - lastInferenceAtMs < minimumFrameInterval) {
            image.close()
            return
        }
        lastInferenceAtMs = now
        var convertedBitmap: android.graphics.Bitmap? = null
        try {
            refreshEngineConfiguration()
            val conversion = YuvBitmapConverter.convertFrontCameraFrame(image, mirror = true)
            convertedBitmap = conversion.bitmap
            if (convertedBitmap == null) {
                failedFrameCounter++
                gestureEngine?.onNoHand(now)
                return
            }
            val landmarker = handLandmarker ?: return
            val mpImage = BitmapImageBuilder(convertedBitmap).build()
            val result = landmarker.detectForVideo(mpImage, now)
            inferenceCounter++
            handleLandmarkerResult(result, now)
        } catch (exception: Exception) {
            failedFrameCounter++
            Log.w(TAG, "Frame inference failed", exception)
            gestureEngine?.onNoHand(now)
        } finally {
            YuvBitmapConverter.release(convertedBitmap)
            image.close()
        }
    }

    private fun handleLandmarkerResult(result: HandLandmarkerResult, now: Long) {
        val firstHand = result.landmarks().firstOrNull()
        if (firstHand == null) {
            gestureEngine?.onNoHand(now)
            updateOverlayWhenIdle()
            return
        }
        val event = gestureEngine?.processLandmarks(firstHand, now) ?: return
        val action = GesturePreferences.actionForDirection(this, event.direction)
        val actionExecuted = GestureAccessibilityService.dispatchAction(action)
        if (action != GesturePreferences.Action.NONE && !actionExecuted) {
            updateOverlay("ENABLE ACCESSIBILITY")
            updateNotification("Enable MotionFlow accessibility service")
            return
        }
        GestureAccessibilityService.provideHapticFeedback()
        val displayText = "${event.direction.name}  •  ${action.displayName.uppercase()}"
        updateOverlay(displayText)
        updateNotification("Active • last gesture ${event.direction.name.lowercase()}")
        Log.i(TAG, "Gesture=${event.direction} action=${action.storedValue} confidence=${event.confidence}")
    }

    private fun refreshEngineConfiguration() {
        gestureEngine?.updateConfiguration(
            threshold = GesturePreferences.getSensitivity(this),
            cooldown = GesturePreferences.getCooldown(this),
            openPalmRequired = GesturePreferences.isOpenPalmRequired(this)
        )
    }

    private fun updateOverlayWhenIdle() {
        val engine = gestureEngine ?: return
        if (!engine.hasRecentHand()) {
            updateOverlay("MOTIONFLOW ACTIVE")
        }
    }

    private fun ensureOverlay() {
        if (!GesturePreferences.isOverlayEnabled(this)) return
        if (!GesturePreferences.hasOverlayPermission(this)) return
        if (overlayView != null) return
        try {
            val manager = getSystemService(WINDOW_SERVICE) as WindowManager
            val pill = TextView(this).apply {
                text = "MOTIONFLOW ACTIVE"
                textSize = 11f
                setTextColor(0xFFFFFFFF.toInt())
                setPadding(dp(14), dp(8), dp(14), dp(8))
                setBackgroundResource(R.drawable.overlay_pill_background)
                elevation = dp(8).toFloat()
                contentDescription = "MotionFlow gesture status"
            }
            val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(30)
            }
            manager.addView(pill, params)
            overlayWindowManager = manager
            overlayView = pill
        } catch (exception: Exception) {
            Log.w(TAG, "Could not display status overlay", exception)
        }
    }

    private fun updateOverlay(message: String) {
        mainHandler.post {
            overlayView?.text = message
        }
    }

    private fun updateNotification(message: String) {
        if (message == lastNotificationText) return
        lastNotificationText = message
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(message))
    }

    private fun buildNotification(message: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPendingIntent = PendingIntent.getActivity(
            this,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, MotionFlowCameraService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_motionflow_notification)
            .setContentTitle("MotionFlow gesture control")
            .setContentText(message)
            .setContentIntent(openPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, "Stop", stopPendingIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "MotionFlow camera service",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Shows when local hand gesture recognition is active"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(channel)
    }

    private fun stopCameraService() {
        isShuttingDown = true
        isRunning = false
        stopCameraResources()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopCameraResources() {
        try {
            imageAnalysis?.clearAnalyzer()
            cameraProvider?.unbindAll()
        } catch (exception: Exception) {
            Log.w(TAG, "Camera shutdown reported a recoverable issue", exception)
        }
        imageAnalysis = null
        try {
            handLandmarker?.close()
        } catch (exception: Exception) {
            Log.w(TAG, "Hand landmarker close failed", exception)
        }
        handLandmarker = null
        cameraExecutor?.shutdown()
        cameraExecutor = null
        mainHandler.post {
            try {
                val view = overlayView
                if (view != null) overlayWindowManager?.removeView(view)
            } catch (exception: Exception) {
                Log.w(TAG, "Overlay cleanup failed", exception)
            }
            overlayView = null
            overlayWindowManager = null
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    override fun onDestroy() {
        isShuttingDown = true
        isRunning = false
        stopCameraResources()
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onBind(intent: Intent) = super.onBind(intent)

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        const val ACTION_START = "com.motionflow.airgesture.action.START"
        const val ACTION_STOP = "com.motionflow.airgesture.action.STOP"
        private const val TAG = "MotionFlowCamera"
        private const val MODEL_ASSET_NAME = "hand_landmarker.task"
        private const val CHANNEL_ID = "motionflow_camera_channel"
        private const val NOTIFICATION_ID = 7104

        fun start(context: android.content.Context) {
            val intent = Intent(context, MotionFlowCameraService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: android.content.Context) {
            val intent = Intent(context, MotionFlowCameraService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
al TAG = "MotionFlowTile"
    }
}
