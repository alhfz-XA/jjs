package com.motionflow.airgesture

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.motionflow.airgesture.gesture.GesturePreferences
import com.motionflow.airgesture.service.MotionFlowCameraService

/** Main configuration screen. The camera itself is owned by a foreground service. */
class MainActivity : Activity() {
    private lateinit var rootLayout: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var serviceButton: Button
    private lateinit var permissionSummary: TextView
    private lateinit var sensitivitySummary: TextView
    private var pendingStartAfterSettings = false
    private val statusHandler = Handler(Looper.getMainLooper())
    private val statusRefreshTask = object : Runnable {
        override fun run() {
            refreshStatus()
            statusHandler.postDelayed(this, STATUS_REFRESH_INTERVAL_MS)
        }
    }

    private val cameraRequestCode = 4101
    private val notificationRequestCode = 4102
    private val defaultTextColor = Color.rgb(230, 235, 242)
    private val mutedTextColor = Color.rgb(154, 166, 181)
    private val accentColor = Color.rgb(108, 176, 255)
    private val panelColor = Color.rgb(29, 37, 49)
    private val pageColor = Color.rgb(14, 19, 27)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GesturePreferences.ensureDefaults(this)
        buildInterface()
        refreshStatus()
        requestNotificationPermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        statusHandler.removeCallbacks(statusRefreshTask)
        statusHandler.post(statusRefreshTask)
        refreshStatus()
        if (pendingStartAfterSettings) {
            pendingStartAfterSettings = false
            maybeStartService()
        }
    }

    override fun onPause() {
        statusHandler.removeCallbacks(statusRefreshTask)
        super.onPause()
    }

    override fun onDestroy() {
        statusHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun buildInterface() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(pageColor)
            isFillViewport = true
        }
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(32))
        }
        scroll.addView(rootLayout)
        setContentView(scroll)

        addText("MOTIONFLOW", 12f, accentColor, true, 2)
        addText("Air gesture control", 28f, defaultTextColor, true, 5)
        addText(
            "Control common phone actions by moving an open hand in front of the front camera. " +
                "All hand detection runs on this device.",
            14f,
            mutedTextColor,
            false,
            20
        )

        val statusCard = createCard()
        statusText = TextView(this).apply {
            textSize = 15f
            setTextColor(defaultTextColor)
            text = "Checking status…"
        }
        permissionSummary = TextView(this).apply {
            textSize = 12f
            setTextColor(mutedTextColor)
            setPadding(0, dp(8), 0, 0)
        }
        statusCard.addView(statusText)
        statusCard.addView(permissionSummary)
        rootLayout.addView(statusCard, matchWidth())

        serviceButton = createButton("Start gesture control") {
            onServiceButtonPressed()
        }
        rootLayout.addView(serviceButton, matchWidth())

        addSectionTitle("Permissions")
        addSettingButton("Enable accessibility service", "Allows MotionFlow to perform the actions you assign.") {
            openAccessibilitySettings()
        }
        addSettingButton("Allow floating status indicator", "Shows a small status pill while gesture control is active.") {
            openOverlaySettings()
        }

        addSectionTitle("Direction mapping")
        addText(
            "Choose what each hand movement should do. The default mapping is Back, Recent apps, and page scrolling.",
            13f,
            mutedTextColor,
            false,
            10
        )
        createActionRow(GesturePreferences.Direction.LEFT)
        createActionRow(GesturePreferences.Direction.RIGHT)
        createActionRow(GesturePreferences.Direction.UP)
        createActionRow(GesturePreferences.Direction.DOWN)

        addSectionTitle("Detection")
        addSensitivityControl()
        addToggle(
            "Require an open palm",
            "Reduces accidental activation from partially curled or unclear hands.",
            GesturePreferences.isOpenPalmRequired(this)
        ) { enabled -> GesturePreferences.setOpenPalmRequired(this, enabled) }
        addToggle(
            "Haptic confirmation",
            "Uses a short vibration when a gesture action is accepted.",
            GesturePreferences.isVibrationEnabled(this)
        ) { enabled -> GesturePreferences.setVibrationEnabled(this, enabled) }
        addToggle(
            "Floating status indicator",
            "Display the current detection state over other apps.",
            GesturePreferences.isOverlayEnabled(this)
        ) { enabled ->
            GesturePreferences.setOverlayEnabled(this, enabled)
            Toast.makeText(this, "Restart gesture control to apply this setting", Toast.LENGTH_SHORT).show()
        }

        addSectionTitle("Utilities")
        addSettingButton("Restore default actions", "Left: Back • Right: Recent apps • Up/down: page scrolling.") {
            confirmResetActions()
        }
        addText(
            "MotionFlow does not save photos or video. The camera is active only while the foreground service is running. " +
                "A persistent notification is displayed while recognition is active.",
            12f,
            mutedTextColor,
            false,
            16
        )
    }

    private fun createActionRow(direction: GesturePreferences.Direction) {
        val card = createCard()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val label = TextView(this).apply {
            text = direction.readableName
            textSize = 14f
            setTextColor(defaultTextColor)
        }
        row.addView(label, LinearLayout.LayoutParams(0, dp(48), 1f))
        val spinner = Spinner(this).apply {
            val adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                GesturePreferences.actionLabels()
            )
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            this.adapter = adapter
            val current = GesturePreferences.getAction(this@MainActivity, direction)
            setSelection(GesturePreferences.Action.displayIndex(current))
            onItemSelectedListener = SimpleItemSelectedListener { position ->
                val selected = GesturePreferences.allActions().getOrNull(position)
                    ?: GesturePreferences.Action.NONE
                GesturePreferences.setAction(this@MainActivity, direction, selected)
            }
        }
        row.addView(spinner, LinearLayout.LayoutParams(dp(178), dp(48)))
        card.addView(row)
        rootLayout.addView(card, matchWidth())
    }

    private fun addSensitivityControl() {
        val card = createCard()
        sensitivitySummary = TextView(this).apply {
            setTextColor(defaultTextColor)
            textSize = 14f
        }
        val seekBar = SeekBar(this).apply {
            max = 100
            progress = sensitivityToProgress(GesturePreferences.getSensitivity(this@MainActivity))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = progressToSensitivity(progress)
                    GesturePreferences.setSensitivity(this@MainActivity, value)
                    sensitivitySummary.text = "Movement threshold: ${GesturePreferences.formatSensitivity(value)}"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        sensitivitySummary.text = "Movement threshold: ${GesturePreferences.formatSensitivity(GesturePreferences.getSensitivity(this))}"
        card.addView(sensitivitySummary)
        card.addView(seekBar)
        rootLayout.addView(card, matchWidth())
    }

    private fun addToggle(
        title: String,
        description: String,
        initiallyChecked: Boolean,
        onChanged: (Boolean) -> Unit
    ) {
        val card = createCard()
        val vertical = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val toggle = Switch(this).apply {
            text = title
            textSize = 14f
            setTextColor(defaultTextColor)
            isChecked = initiallyChecked
            setOnCheckedChangeListener { _, checked -> onChanged(checked) }
        }
        val detail = TextView(this).apply {
            text = description
            textSize = 12f
            setTextColor(mutedTextColor)
            setPadding(0, dp(4), 0, 0)
        }
        vertical.addView(toggle)
        vertical.addView(detail)
        card.addView(vertical)
        rootLayout.addView(card, matchWidth())
    }

    private fun addSettingButton(title: String, description: String, action: () -> Unit) {
        val card = createCard()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        val heading = TextView(this).apply {
            text = title
            textSize = 14f
            setTextColor(defaultTextColor)
        }
        val detail = TextView(this).apply {
            text = description
            textSize = 12f
            setTextColor(mutedTextColor)
            setPadding(0, dp(5), 0, 0)
        }
        content.addView(heading)
        content.addView(detail)
        card.addView(content)
        rootLayout.addView(card, matchWidth())
    }

    private fun addSectionTitle(title: String) {
        addText(title, 17f, defaultTextColor, true, 8)
    }

    private fun addText(
        value: String,
        size: Float,
        color: Int,
        bold: Boolean,
        bottomMargin: Int
    ) {
        val view = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(bottomMargin))
        }
        rootLayout.addView(view, matchWidth())
    }

    private fun createCard(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setBackgroundColor(panelColor)
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            params.bottomMargin = dp(8)
        }
    }

    private fun createButton(label: String, action: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 14f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(42, 112, 190))
            setOnClickListener { action() }
            minimumHeight = dp(52)
        }
    }

    private fun matchWidth(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private fun sensitivityToProgress(value: Float): Int {
        val normalized = (value - GesturePreferences.MIN_SENSITIVITY) /
            (GesturePreferences.MAX_SENSITIVITY - GesturePreferences.MIN_SENSITIVITY)
        return (normalized * 100f).toInt().coerceIn(0, 100)
    }

    private fun progressToSensitivity(progress: Int): Float {
        val ratio = progress.coerceIn(0, 100) / 100f
        return GesturePreferences.MIN_SENSITIVITY +
            ratio * (GesturePreferences.MAX_SENSITIVITY - GesturePreferences.MIN_SENSITIVITY)
    }

    private fun onServiceButtonPressed() {
        if (isCameraServiceRunning()) {
            MotionFlowCameraService.stop(this)
            refreshStatus()
        } else {
            maybeStartService()
        }
    }

    private fun maybeStartService() {
        if (!GesturePreferences.hasCameraPermission(this)) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), cameraRequestCode)
            return
        }
        if (!GesturePreferences.isAccessibilityServiceEnabled(this)) {
            AlertDialog.Builder(this)
                .setTitle("Enable accessibility")
                .setMessage("MotionFlow needs its accessibility service to perform actions such as Back, Home and scrolling. It does not read screen content.")
                .setPositiveButton("Open settings") { _, _ -> openAccessibilitySettings() }
                .setNegativeButton("Not now", null)
                .show()
            return
        }
        if (GesturePreferences.isOverlayEnabled(this) && !GesturePreferences.hasOverlayPermission(this)) {
            AlertDialog.Builder(this)
                .setTitle("Floating indicator permission")
                .setMessage("The status pill is optional. Allow display over other apps, or continue without it.")
                .setPositiveButton("Allow") { _, _ ->
                    pendingStartAfterSettings = true
                    openOverlaySettings()
                }
                .setNegativeButton("Continue without it") { _, _ ->
                    GesturePreferences.setOverlayEnabled(this, false)
                    startCameraService()
                }
                .show()
            return
        }
        startCameraService()
    }

    private fun startCameraService() {
        try {
            MotionFlowCameraService.start(this)
            Toast.makeText(this, "MotionFlow is starting", Toast.LENGTH_SHORT).show()
        } catch (exception: Exception) {
            Toast.makeText(this, "Could not start camera service: ${exception.message}", Toast.LENGTH_LONG).show()
        }
        refreshStatus()
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (exception: Exception) {
            Toast.makeText(this, "Accessibility settings are unavailable", Toast.LENGTH_LONG).show()
        }
    }

    private fun openOverlaySettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (exception: Exception) {
            Toast.makeText(this, "Overlay settings are unavailable", Toast.LENGTH_LONG).show()
        }
    }

    private fun confirmResetActions() {
        AlertDialog.Builder(this)
            .setTitle("Restore default mapping?")
            .setMessage("This changes all four directional actions to their original values.")
            .setPositiveButton("Restore") { _, _ ->
                GesturePreferences.resetActions(this)
                Toast.makeText(this, "Default mapping restored", Toast.LENGTH_SHORT).show()
                recreate()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refreshStatus() {
        if (!::statusText.isInitialized) return
        val running = isCameraServiceRunning()
        statusText.text = if (running) "Gesture control: active" else "Gesture control: stopped"
        statusText.setTextColor(if (running) Color.rgb(105, 220, 153) else defaultTextColor)
        serviceButton.text = if (running) "Stop gesture control" else "Start gesture control"
        permissionSummary.text = GesturePreferences.describePermissionState(this).joinToString("   •   ")
    }

    private fun isCameraServiceRunning(): Boolean {
        return MotionFlowCameraService.isRunning
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), notificationRequestCode)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            cameraRequestCode -> {
                if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                    maybeStartService()
                } else {
                    Toast.makeText(this, "Camera permission is required for hand tracking", Toast.LENGTH_LONG).show()
                }
            }
            notificationRequestCode -> refreshStatus()
        }
    }

    companion object {
        private const val STATUS_REFRESH_INTERVAL_MS = 650L
    }

    private class SimpleItemSelectedListener(
        private val onSelected: (Int) -> Unit
    ) : android.widget.AdapterView.OnItemSelectedListener {
        override fun onItemSelected(
            parent: android.widget.AdapterView<*>?,
            view: View?,
            position: Int,
            id: Long
        ) {
            onSelected(position)
        }

        override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
    }
}
