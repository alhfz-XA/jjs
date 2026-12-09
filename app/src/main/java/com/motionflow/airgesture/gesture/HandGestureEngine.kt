package com.motionflow.airgesture.gesture

import android.os.SystemClock
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Converts a stream of MediaPipe hand landmarks into one-shot directional gestures.
 * The engine is intentionally stateless with respect to Android UI and can be tested
 * with synthetic landmark streams without opening the camera.
 */
class HandGestureEngine(
    private var movementThreshold: Float = GesturePreferences.DEFAULT_SENSITIVITY,
    private var cooldownMs: Long = GesturePreferences.DEFAULT_COOLDOWN_MS,
    private var requireOpenPalm: Boolean = true
) {
    data class Point(val x: Float, val y: Float) {
        fun distanceTo(other: Point): Float {
            return hypot(x - other.x, y - other.y)
        }

        operator fun plus(other: Point): Point = Point(x + other.x, y + other.y)
        operator fun minus(other: Point): Point = Point(x - other.x, y - other.y)
        operator fun div(value: Float): Point = Point(x / value, y / value)
    }

    data class GestureEvent(
        val direction: GesturePreferences.Direction,
        val deltaX: Float,
        val deltaY: Float,
        val confidence: Float,
        val detectedAtMs: Long
    )

    private var baseline: Point? = null
    private var previousPoint: Point? = null
    private var lockedAfterTrigger = false
    private var stableSinceMs = 0L
    private var lastTriggeredAtMs = 0L
    private var lastSeenAtMs = 0L
    private var lastDirection: GesturePreferences.Direction? = null
    private var frameCount = 0
    private var rejectedFrameCount = 0

    private val unlockStillnessMs = 380L
    private val handLostResetMs = 500L
    private val minimumSamples = 2
    private val maximumStrokeDurationMs = 1_500L
    private val releaseDistance = 0.018f
    private val minimumAxisRatio = 1.12f

    init {
        updateConfiguration(movementThreshold, cooldownMs, requireOpenPalm)
    }

    /** Update settings while the service is running; all numeric values are clamped. */
    @Synchronized
    fun updateConfiguration(
        threshold: Float,
        cooldown: Long,
        openPalmRequired: Boolean
    ) {
        movementThreshold = threshold.coerceIn(
            GesturePreferences.MIN_SENSITIVITY,
            GesturePreferences.MAX_SENSITIVITY
        )
        cooldownMs = cooldown.coerceIn(
            GesturePreferences.MIN_COOLDOWN_MS,
            GesturePreferences.MAX_COOLDOWN_MS
        )
        requireOpenPalm = openPalmRequired
    }

    /** Main input function. Pass the first detected hand's 21 normalized landmarks. */
    @Synchronized
    fun processLandmarks(
        landmarks: List<NormalizedLandmark>,
        nowMs: Long = SystemClock.elapsedRealtime()
    ): GestureEvent? {
        if (landmarks.size < 21) {
            onNoHand(nowMs)
            return null
        }
        lastSeenAtMs = nowMs
        if (requireOpenPalm && !isOpenPalm(landmarks)) {
            rejectedFrameCount++
            onRejectedHand(nowMs)
            return null
        }

        val center = palmCenter(landmarks) ?: return null
        return processPoint(center, nowMs)
    }

    /** A convenience entry point for unit tests or alternate landmark detectors. */
    @Synchronized
    fun processPoint(point: Point, nowMs: Long = SystemClock.elapsedRealtime()): GestureEvent? {
        if (!point.x.isFinite() || !point.y.isFinite()) {
            resetStroke()
            return null
        }
        if (point.x !in 0f..1f || point.y !in 0f..1f) {
            resetStroke()
            return null
        }

        frameCount++
        lastSeenAtMs = nowMs
        if (baseline == null) {
            baseline = point
            previousPoint = point
            stableSinceMs = nowMs
            return null
        }

        val previous = previousPoint ?: point
        val localMovement = point.distanceTo(previous)
        previousPoint = point

        if (lockedAfterTrigger) {
            updateLockedState(point, localMovement, nowMs)
            return null
        }

        val origin = baseline ?: point
        val deltaX = point.x - origin.x
        val deltaY = point.y - origin.y
        val absoluteX = abs(deltaX)
        val absoluteY = abs(deltaY)
        val totalMovement = hypot(deltaX, deltaY)
        val strokeDuration = (nowMs - stableSinceMs).coerceAtLeast(0L)

        if (strokeDuration > maximumStrokeDurationMs && totalMovement < movementThreshold) {
            baseline = point
            stableSinceMs = nowMs
            return null
        }

        if (totalMovement < movementThreshold) return null
        if (frameCount < minimumSamples) return null

        val dominant = maxOf(absoluteX, absoluteY)
        val secondary = minOf(absoluteX, absoluteY)
        if (secondary > 0f && dominant / secondary < minimumAxisRatio) {
            return null
        }

        if (nowMs - lastTriggeredAtMs < cooldownMs) {
            baseline = point
            stableSinceMs = nowMs
            return null
        }

        val direction = GesturePreferences.Direction.fromDelta(deltaX, deltaY)
        val confidence = calculateConfidence(dominant, secondary, totalMovement)
        lastTriggeredAtMs = nowMs
        lastDirection = direction
        lockedAfterTrigger = true
        stableSinceMs = nowMs
        return GestureEvent(
            direction = direction,
            deltaX = deltaX,
            deltaY = deltaY,
            confidence = confidence,
            detectedAtMs = nowMs
        )
    }

    private fun updateLockedState(point: Point, localMovement: Float, nowMs: Long) {
        if (localMovement <= releaseDistance) {
            if (stableSinceMs == 0L) stableSinceMs = nowMs
            if (nowMs - stableSinceMs >= unlockStillnessMs) {
                baseline = point
                previousPoint = point
                lockedAfterTrigger = false
                stableSinceMs = nowMs
            }
        } else {
            stableSinceMs = nowMs
        }
    }

    private fun calculateConfidence(
        dominant: Float,
        secondary: Float,
        total: Float
    ): Float {
        val travelScore = (total / (movementThreshold * 2.2f)).coerceIn(0f, 1f)
        val axisScore = if (dominant <= 0f) 0f else {
            (1f - (secondary / dominant)).coerceIn(0f, 1f)
        }
        return (travelScore * 0.55f + axisScore * 0.45f).coerceIn(0f, 1f)
    }

    private fun palmCenter(landmarks: List<NormalizedLandmark>): Point? {
        val indices = intArrayOf(0, 5, 9, 13, 17)
        var x = 0f
        var y = 0f
        for (index in indices) {
            val landmark = landmarks.getOrNull(index) ?: return null
            x += landmark.x()
            y += landmark.y()
        }
        return Point(x / indices.size, y / indices.size)
    }

    /**
     * The detector only returns hand landmarks, but requiring an open hand further
     * suppresses accidental triggers from partially occluded hands or curled fingers.
     */
    private fun isOpenPalm(landmarks: List<NormalizedLandmark>): Boolean {
        val wrist = pointAt(landmarks, 0) ?: return false
        val fingerPairs = arrayOf(
            intArrayOf(8, 6),
            intArrayOf(12, 10),
            intArrayOf(16, 14),
            intArrayOf(20, 18)
        )
        var extendedFingers = 0
        for (pair in fingerPairs) {
            val tip = pointAt(landmarks, pair[0]) ?: continue
            val pip = pointAt(landmarks, pair[1]) ?: continue
            val tipDistance = tip.distanceTo(wrist)
            val pipDistance = pip.distanceTo(wrist)
            if (tipDistance > pipDistance * 1.08f) extendedFingers++
        }
        return extendedFingers >= 3
    }

    private fun pointAt(
        landmarks: List<NormalizedLandmark>,
        index: Int
    ): Point? {
        val item = landmarks.getOrNull(index) ?: return null
        val x = item.x()
        val y = item.y()
        if (!x.isFinite() || !y.isFinite()) return null
        return Point(x, y)
    }

    private fun onRejectedHand(nowMs: Long) {
        // A closed or uncertain hand must never inherit the previous open-palm stroke.
        // Re-baselining avoids treating the position jump on the next open frame as a swipe.
        resetStroke()
        stableSinceMs = nowMs
    }

    /** Called by the camera analyzer when no hand is present in the current frame. */
    @Synchronized
    fun onNoHand(nowMs: Long = SystemClock.elapsedRealtime()) {
        if (lastSeenAtMs == 0L || nowMs - lastSeenAtMs >= handLostResetMs) {
            resetStroke()
        }
    }

    @Synchronized
    fun reset() {
        resetStroke()
        lastTriggeredAtMs = 0L
        lastDirection = null
        frameCount = 0
        rejectedFrameCount = 0
    }

    private fun resetStroke() {
        baseline = null
        previousPoint = null
        lockedAfterTrigger = false
        stableSinceMs = 0L
    }

    @Synchronized
    fun isWaitingForRelease(): Boolean = lockedAfterTrigger

    @Synchronized
    fun getLastDirection(): GesturePreferences.Direction? = lastDirection

    @Synchronized
    fun getFrameCount(): Int = frameCount

    @Synchronized
    fun getRejectedFrameCount(): Int = rejectedFrameCount

    @Synchronized
    fun getLastSeenAtMs(): Long = lastSeenAtMs

    @Synchronized
    fun getThreshold(): Float = movementThreshold

    @Synchronized
    fun getCooldownMs(): Long = cooldownMs

    @Synchronized
    fun getOpenPalmRequirement(): Boolean = requireOpenPalm

    @Synchronized
    fun hasRecentHand(nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        return lastSeenAtMs > 0L && nowMs - lastSeenAtMs < handLostResetMs
    }

    @Synchronized
    fun describeState(): String {
        return buildString {
            append("frames=")
            append(frameCount)
            append(", rejected=")
            append(rejectedFrameCount)
            append(", locked=")
            append(lockedAfterTrigger)
            append(", last=")
            append(lastDirection?.name ?: "none")
        }
    }
}
