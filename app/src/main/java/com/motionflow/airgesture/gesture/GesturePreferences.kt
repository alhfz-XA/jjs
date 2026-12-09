package com.motionflow.airgesture.gesture

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import androidx.core.content.ContextCompat
import com.motionflow.airgesture.accessibility.GestureAccessibilityService

/**
 * Single source of truth for user-configurable gesture behavior.
 * Values are deliberately stored as stable strings so preferences survive app updates.
 */
object GesturePreferences {
    private const val PREF_FILE = "motionflow_settings"
    private const val KEY_SENSITIVITY = "gesture_sensitivity"
    private const val KEY_COOLDOWN = "gesture_cooldown"
    private const val KEY_OPEN_PALM_ONLY = "open_palm_only"
    private const val KEY_VIBRATION = "vibration_feedback"
    private const val KEY_OVERLAY = "overlay_enabled"
    private const val KEY_AUTO_START = "auto_start_requested"
    private const val KEY_LEFT_ACTION = "action_left"
    private const val KEY_RIGHT_ACTION = "action_right"
    private const val KEY_UP_ACTION = "action_up"
    private const val KEY_DOWN_ACTION = "action_down"

    const val DEFAULT_SENSITIVITY = 0.16f
    const val MIN_SENSITIVITY = 0.10f
    const val MAX_SENSITIVITY = 0.28f
    const val DEFAULT_COOLDOWN_MS = 900L
    const val MIN_COOLDOWN_MS = 500L
    const val MAX_COOLDOWN_MS = 1_800L

    enum class Direction(val preferenceKey: String, val readableName: String) {
        LEFT(KEY_LEFT_ACTION, "Swipe left"),
        RIGHT(KEY_RIGHT_ACTION, "Swipe right"),
        UP(KEY_UP_ACTION, "Swipe up"),
        DOWN(KEY_DOWN_ACTION, "Swipe down");

        companion object {
            fun fromDelta(deltaX: Float, deltaY: Float): Direction {
                return if (kotlin.math.abs(deltaX) >= kotlin.math.abs(deltaY)) {
                    if (deltaX < 0f) LEFT else RIGHT
                } else {
                    if (deltaY < 0f) UP else DOWN
                }
            }
        }
    }

    enum class Action(val storedValue: String, val displayName: String) {
        NONE("none", "No action"),
        BACK("back", "Back"),
        HOME("home", "Home"),
        RECENTS("recents", "Recent apps"),
        NOTIFICATIONS("notifications", "Notifications"),
        QUICK_SETTINGS("quick_settings", "Quick settings"),
        SCROLL_UP("scroll_up", "Scroll page up"),
        SCROLL_DOWN("scroll_down", "Scroll page down");

        companion object {
            fun fromStoredValue(value: String?): Action {
                return entries.firstOrNull { it.storedValue == value } ?: NONE
            }

            fun displayNames(): Array<String> {
                return entries.map { it.displayName }.toTypedArray()
            }

            fun fromDisplayName(value: String?): Action {
                return entries.firstOrNull { it.displayName == value } ?: NONE
            }

            fun displayIndex(action: Action): Int {
                return entries.indexOf(action).coerceAtLeast(0)
            }
        }
    }

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)

    /** Seed stable defaults once. Existing user selections are never overwritten. */
    fun ensureDefaults(context: Context) {
        val prefs = preferences(context)
        if (prefs.contains(KEY_LEFT_ACTION)) return
        prefs.edit()
            .putString(KEY_LEFT_ACTION, Action.BACK.storedValue)
            .putString(KEY_RIGHT_ACTION, Action.RECENTS.storedValue)
            .putString(KEY_UP_ACTION, Action.SCROLL_DOWN.storedValue)
            .putString(KEY_DOWN_ACTION, Action.SCROLL_UP.storedValue)
            .putFloat(KEY_SENSITIVITY, DEFAULT_SENSITIVITY)
            .putLong(KEY_COOLDOWN, DEFAULT_COOLDOWN_MS)
            .putBoolean(KEY_OPEN_PALM_ONLY, true)
            .putBoolean(KEY_VIBRATION, true)
            .putBoolean(KEY_OVERLAY, true)
            .putBoolean(KEY_AUTO_START, false)
            .apply()
    }

    fun getAction(context: Context, direction: Direction): Action {
        val raw = preferences(context).getString(direction.preferenceKey, null)
        return Action.fromStoredValue(raw)
    }

    fun setAction(context: Context, direction: Direction, action: Action) {
        preferences(context).edit()
            .putString(direction.preferenceKey, action.storedValue)
            .apply()
    }

    fun getSensitivity(context: Context): Float {
        val value = preferences(context).getFloat(KEY_SENSITIVITY, DEFAULT_SENSITIVITY)
        return value.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
    }

    fun setSensitivity(context: Context, value: Float) {
        val safeValue = value.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
        preferences(context).edit().putFloat(KEY_SENSITIVITY, safeValue).apply()
    }

    fun getCooldown(context: Context): Long {
        val value = preferences(context).getLong(KEY_COOLDOWN, DEFAULT_COOLDOWN_MS)
        return value.coerceIn(MIN_COOLDOWN_MS, MAX_COOLDOWN_MS)
    }

    fun setCooldown(context: Context, value: Long) {
        val safeValue = value.coerceIn(MIN_COOLDOWN_MS, MAX_COOLDOWN_MS)
        preferences(context).edit().putLong(KEY_COOLDOWN, safeValue).apply()
    }

    fun isOpenPalmRequired(context: Context): Boolean {
        return preferences(context).getBoolean(KEY_OPEN_PALM_ONLY, true)
    }

    fun setOpenPalmRequired(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(KEY_OPEN_PALM_ONLY, enabled).apply()
    }

    fun isVibrationEnabled(context: Context): Boolean {
        return preferences(context).getBoolean(KEY_VIBRATION, true)
    }

    fun setVibrationEnabled(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(KEY_VIBRATION, enabled).apply()
    }

    fun isOverlayEnabled(context: Context): Boolean {
        return preferences(context).getBoolean(KEY_OVERLAY, true)
    }

    fun setOverlayEnabled(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(KEY_OVERLAY, enabled).apply()
    }

    fun isAutoStartRequested(context: Context): Boolean {
        return preferences(context).getBoolean(KEY_AUTO_START, false)
    }

    fun setAutoStartRequested(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(KEY_AUTO_START, enabled).apply()
    }

    fun hasCameraPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasOverlayPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(context)
        } else {
            true
        }
    }

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val expected = ComponentName(context, GestureAccessibilityService::class.java)
        val expectedId = expected.flattenToString()
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val enabledId = splitter.next()
            if (enabledId.equals(expectedId, ignoreCase = true)) return true
        }
        return false
    }

    fun isReadyForGlobalActions(context: Context): Boolean {
        return isAccessibilityServiceEnabled(context)
    }

    fun getActionSummary(context: Context): String {
        return Direction.entries.joinToString(separator = "  •  ") { direction ->
            "${direction.name}:${getAction(context, direction).displayName}"
        }
    }

    fun resetActions(context: Context) {
        setAction(context, Direction.LEFT, Action.BACK)
        setAction(context, Direction.RIGHT, Action.RECENTS)
        setAction(context, Direction.UP, Action.SCROLL_DOWN)
        setAction(context, Direction.DOWN, Action.SCROLL_UP)
    }

    fun isValidSensitivity(value: Float): Boolean {
        return value.isFinite() && value in MIN_SENSITIVITY..MAX_SENSITIVITY
    }

    fun formatSensitivity(value: Float): String {
        val percent = ((value - MIN_SENSITIVITY) / (MAX_SENSITIVITY - MIN_SENSITIVITY)) * 100f
        return "${percent.toInt().coerceIn(0, 100)}%"
    }

    fun actionForDirection(context: Context, direction: Direction): Action {
        return getAction(context, direction)
    }

    fun allDirections(): List<Direction> = Direction.entries.toList()

    fun allActions(): List<Action> = Action.entries.toList()

    fun actionLabels(): List<String> = Action.entries.map { it.displayName }

    fun saveActionByLabel(context: Context, direction: Direction, label: String?) {
        setAction(context, direction, Action.fromDisplayName(label))
    }

    fun describePermissionState(context: Context): List<String> {
        return listOf(
            "Camera: ${if (hasCameraPermission(context)) "granted" else "needed"}",
            "Accessibility: ${if (isAccessibilityServiceEnabled(context)) "enabled" else "needed"}",
            "Overlay: ${if (hasOverlayPermission(context)) "granted" else "optional"}"
        )
    }

    fun clearAll(context: Context) {
        preferences(context).edit().clear().apply()
        ensureDefaults(context)
    }
}
