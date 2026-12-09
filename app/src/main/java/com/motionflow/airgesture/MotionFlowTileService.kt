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
            append(hasNotificationPermission())
        }
    }

    private fun refreshTileAfterAction() {
        if (shouldOpenSetupScreen()) {
            updateTileForMissingSetup()
        } else {
            updateTileForRunningState()
        }
        Log.d(TAG, "Tile refreshed: ${tileDiagnostic()} ${describeOptionalPermissions()}")
    }

    private fun isTileAvailable(): Boolean {
        return qsTile != null
    }

    private fun reportTileAvailability() {
        if (!isTileAvailable()) {
            Log.w(TAG, "Quick Settings tile instance is unavailable")
        }
    }

    private fun requestTileRefresh() {
        reportTileAvailability()
        refreshTileAfterAction()
    }

    private fun isNotificationPermissionMissing(): Boolean {
        return Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
    }

    /** Tile subtitle and content description were added after Android 8. */
    private fun setTileSubtitle(tile: Tile, value: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = value
        }
    }

    private fun setTileContentDescription(tile: Tile, value: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.contentDescription = value
        }
    }

    private fun tileDiagnostic(): String {
        return buildString {
            append("running=")
            append(MotionFlowCameraService.isRunning)
            append(", camera=")
            append(
                ContextCompat.checkSelfPermission(this@MotionFlowTileService, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
            )
            append(", accessibility=")
            append(GesturePreferences.isAccessibilityServiceEnabled(this@MotionFlowTileService))
            append(", notificationMissing=")
            append(isNotificationPermissionMissing())
        }
    }

    companion object {
        private const val TAG = "MotionFlowTile"
    }
}
