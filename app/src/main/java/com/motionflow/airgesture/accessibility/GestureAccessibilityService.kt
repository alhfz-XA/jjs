package com.motionflow.airgesture.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.motionflow.airgesture.gesture.GesturePreferences
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Performs system-level actions requested by the camera gesture engine. */
class GestureAccessibilityService : AccessibilityService() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isConnected = AtomicBoolean(false)
    private val lastActionAt = AtomicLong(0L)
    private val actionLockoutMs = 250L

    override fun onServiceConnected() {
        super.onServiceConnected()
        currentInstance = this
        isConnected.set(true)
        Log.i(TAG, "Accessibility service connected")
        announceConnectionState(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // No window content is inspected. The service only sends system gestures.
    }

    override fun onInterrupt() {
        Log.w(TAG, "Accessibility service interrupted")
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        isConnected.set(false)
        if (currentInstance === this) currentInstance = null
        Log.i(TAG, "Accessibility service unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isConnected.set(false)
        if (currentInstance === this) currentInstance = null
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun announceConnectionState(connected: Boolean) {
        val stateText = if (connected) "Gesture controls ready" else "Gesture controls unavailable"
        Log.d(TAG, stateText)
    }

    /** Execute an action using the currently connected accessibility service. */
    fun execute(action: GesturePreferences.Action): Boolean {
        if (!isConnected.get()) return false
        if (!isActionAvailable(action)) return false
        if (!reserveActionSlot()) return false
        return try {
            executeWithoutGuard(action)
        } catch (exception: Exception) {
            Log.e(TAG, "System action failed: ${action.storedValue}", exception)
            false
        }
    }

    private fun executeWithoutGuard(action: GesturePreferences.Action): Boolean {
        return when (action) {
            GesturePreferences.Action.NONE -> true
            GesturePreferences.Action.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            GesturePreferences.Action.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            GesturePreferences.Action.RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            GesturePreferences.Action.NOTIFICATIONS -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            GesturePreferences.Action.QUICK_SETTINGS -> performQuickSettings()
            GesturePreferences.Action.SCROLL_UP -> dispatchScrollGesture(scrollTowardTop = false)
            GesturePreferences.Action.SCROLL_DOWN -> dispatchScrollGesture(scrollTowardTop = true)
        }
    }

    private fun isActionAvailable(action: GesturePreferences.Action): Boolean {
        return when (action) {
            GesturePreferences.Action.SCROLL_UP,
            GesturePreferences.Action.SCROLL_DOWN -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
            GesturePreferences.Action.QUICK_SETTINGS -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
            else -> true
        }
    }

    private fun reserveActionSlot(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        while (true) {
            val previous = lastActionAt.get()
            if (now - previous < actionLockoutMs) return false
            if (lastActionAt.compareAndSet(previous, now)) return true
        }
    }

    private fun performQuickSettings(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
        } else {
            false
        }
    }

    /**
     * Scroll gestures are performed in the center area of the active display.
     * A page-scroll-down command moves a finger upward; scroll-up does the reverse.
     */
        private fun dispatchScrollGesture(scrollTowardTop: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val metrics = readDisplayMetrics() ?: return false
        val centerX = metrics.widthPixels * 0.5f
        val upperY = metrics.heightPixels * 0.16f
        val lowerY = metrics.heightPixels * 0.82f
        val startY = if (scrollTowardTop) lowerY else upperY
        val endY = if (scrollTowardTop) upperY else lowerY
        val path = Path().apply {
            moveTo(centerX, startY)
            lineTo(centerX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 220L)
        val description = GestureDescription.Builder().addStroke(stroke).build()
        return try {
            dispatchGesture(
                description,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        Log.v(TAG, "Scroll gesture completed")
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        Log.w(TAG, "Scroll gesture cancelled")
                    }
                },
                mainHandler
            )
        } catch (exception: Exception) {
            Log.e(TAG, "Could not dispatch scroll gesture", exception)
            false
        }
    }
}

    private fun readDisplayMetrics(): DisplayMetrics? {
        return try {
            val manager = getSystemService(WINDOW_SERVICE) as WindowManager
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            manager.defaultDisplay.getRealMetrics(metrics)
            metrics.takeIf { it.widthPixels > 0 && it.heightPixels > 0 }
        } catch (exception: Exception) {
            Log.e(TAG, "Unable to read display metrics", exception)
            null
        }
    }

    fun vibrateForGesture() {
        if (!GesturePreferences.isVibrationEnabled(this)) return
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager
                manager.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(VIBRATOR_SERVICE) as Vibrator
            }
            if (!vibrator.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(28L, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(28L)
            }
        } catch (exception: Exception) {
            Log.w(TAG, "Haptic feedback unavailable", exception)
        }
    }

    fun isOperational(): Boolean = isConnected.get()

    fun getSupportedActionNames(): List<String> {
        return GesturePreferences.allActions()
            .filter { isActionAvailable(it) }
            .map { it.displayName }
    }

    fun getLastActionTimestamp(): Long = lastActionAt.get()

    fun getServiceStatus(): String {
        return buildString {
            append("connected=")
            append(isConnected.get())
            append(", api=")
            append(Build.VERSION.SDK_INT)
            append(", display=")
            val metrics = readDisplayMetrics()
            append(metrics?.widthPixels ?: 0)
            append('x')
            append(metrics?.heightPixels ?: 0)
            append(", lastActionAt=")
            append(lastActionAt.get())
        }
    }

    fun performTestAction(action: GesturePreferences.Action): Boolean {
        if (!isConnected.get()) return false
        Log.i(TAG, "Diagnostic action requested: ${action.storedValue}")
        return execute(action)
    }

    private fun canUseGestureDispatch(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isConnected.get()
    }

    private fun logGestureAvailability() {
        Log.d(TAG, "Gesture dispatch available=${canUseGestureDispatch()}")
    }

    private fun safeActionName(action: GesturePreferences.Action?): String {
        return action?.displayName ?: "No action"
    }

    private fun logActionOutcome(action: GesturePreferences.Action, completed: Boolean) {
        if (completed) {
            Log.d(TAG, "Action ${safeActionName(action)} was accepted")
        } else {
            Log.w(TAG, "Action ${safeActionName(action)} was not accepted")
        }
    }

    private fun createCenteredPath(
        width: Float,
        startY: Float,
        endY: Float
    ): Path {
        return Path().apply {
            moveTo(width / 2f, startY)
            lineTo(width / 2f, endY)
        }
    }

    private fun readSafeDisplayWidth(): Float {
        return readDisplayMetrics()?.widthPixels?.toFloat()?.coerceAtLeast(1f) ?: 1f
    }

    private fun readSafeDisplayHeight(): Float {
        return readDisplayMetrics()?.heightPixels?.toFloat()?.coerceAtLeast(1f) ?: 1f
    }

    companion object {
        private const val TAG = "MotionFlowA11y"
        @Volatile
        private var currentInstance: GestureAccessibilityService? = null

        fun isConnected(): Boolean = currentInstance?.isOperational() == true

        fun statusDescription(): String {
            return currentInstance?.getServiceStatus() ?: "Accessibility service is not connected"
        }

        fun supportedActions(): List<String> {
            return currentInstance?.getSupportedActionNames() ?: emptyList()
        }

        /** Called from the foreground camera service after a directional gesture. */
        fun dispatchAction(action: GesturePreferences.Action): Boolean {
            val service = currentInstance ?: return false
            return service.execute(action)
        }

        fun provideHapticFeedback() {
            currentInstance?.vibrateForGesture()
        }

        fun connectionDescription(): String {
            return if (isConnected()) "Accessibility connected" else "Accessibility not connected"
        }
    }
}
