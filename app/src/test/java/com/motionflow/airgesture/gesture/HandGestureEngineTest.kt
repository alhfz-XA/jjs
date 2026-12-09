package com.motionflow.airgesture.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Deterministic tests for the four-way motion classifier and its release gate. */
class HandGestureEngineTest {
    private fun engine(
        threshold: Float = 0.15f,
        cooldown: Long = 900L
    ): HandGestureEngine {
        return HandGestureEngine(
            movementThreshold = threshold,
            cooldownMs = cooldown,
            requireOpenPalm = false
        )
    }

    @Test
    fun movementBelowThresholdDoesNotTrigger() {
        val subject = engine(threshold = 0.18f)
        assertNull(subject.processPoint(HandGestureEngine.Point(0.50f, 0.50f), 1_000L))
        assertNull(subject.processPoint(HandGestureEngine.Point(0.40f, 0.52f), 1_100L))
        assertNull(subject.processPoint(HandGestureEngine.Point(0.36f, 0.51f), 1_200L))
    }

    @Test
    fun leftMovementIsDetected() {
        val subject = engine()
        subject.processPoint(HandGestureEngine.Point(0.70f, 0.50f), 1_000L)
        val event = subject.processPoint(HandGestureEngine.Point(0.48f, 0.50f), 1_120L)
        assertNotNull(event)
        assertEquals(GesturePreferences.Direction.LEFT, event?.direction)
    }

    @Test
    fun rightMovementIsDetected() {
        val subject = engine()
        subject.processPoint(HandGestureEngine.Point(0.20f, 0.50f), 1_000L)
        val event = subject.processPoint(HandGestureEngine.Point(0.43f, 0.51f), 1_120L)
        assertNotNull(event)
        assertEquals(GesturePreferences.Direction.RIGHT, event?.direction)
    }

    @Test
    fun upwardMovementIsDetected() {
        val subject = engine()
        subject.processPoint(HandGestureEngine.Point(0.50f, 0.76f), 1_000L)
        val event = subject.processPoint(HandGestureEngine.Point(0.51f, 0.53f), 1_120L)
        assertNotNull(event)
        assertEquals(GesturePreferences.Direction.UP, event?.direction)
    }

    @Test
    fun downwardMovementIsDetected() {
        val subject = engine()
        subject.processPoint(HandGestureEngine.Point(0.50f, 0.20f), 1_000L)
        val event = subject.processPoint(HandGestureEngine.Point(0.49f, 0.45f), 1_120L)
        assertNotNull(event)
        assertEquals(GesturePreferences.Direction.DOWN, event?.direction)
    }

    @Test
    fun nearDiagonalMovementIsRejected() {
        val subject = engine(threshold = 0.12f)
        subject.processPoint(HandGestureEngine.Point(0.30f, 0.30f), 1_000L)
        val event = subject.processPoint(HandGestureEngine.Point(0.48f, 0.47f), 1_120L)
        assertNull(event)
    }

    @Test
    fun movementOutsideNormalizedFrameIsIgnored() {
        val subject = engine()
        subject.processPoint(HandGestureEngine.Point(0.50f, 0.50f), 1_000L)
        assertNull(subject.processPoint(HandGestureEngine.Point(1.20f, 0.50f), 1_100L))
        assertFalse(subject.isWaitingForRelease())
    }

    @Test
    fun nanCoordinateResetsTheCurrentStroke() {
        val subject = engine()
        subject.processPoint(HandGestureEngine.Point(0.50f, 0.50f), 1_000L)
        assertNull(subject.processPoint(HandGestureEngine.Point(Float.NaN, 0.50f), 1_100L))
        assertNull(subject.processPoint(HandGestureEngine.Point(0.30f, 0.50f), 1_200L))
    }

    @Test
    fun cooldownPreventsImmediateSecondEvent() {
        val subject = engine(threshold = 0.12f, cooldown = 1_000L)
        subject.processPoint(HandGestureEngine.Point(0.70f, 0.50f), 1_000L)
        val first = subject.processPoint(HandGestureEngine.Point(0.50f, 0.50f), 1_120L)
        assertNotNull(first)
        subject.processPoint(HandGestureEngine.Point(0.50f, 0.50f), 1_600L)
        val second = subject.processPoint(HandGestureEngine.Point(0.70f, 0.50f), 1_700L)
        assertNull(second)
    }

    @Test
    fun triggerLocksUntilHandStabilizes() {
        val subject = engine(threshold = 0.12f, cooldown = 500L)
        subject.processPoint(HandGestureEngine.Point(0.70f, 0.50f), 1_000L)
        val first = subject.processPoint(HandGestureEngine.Point(0.50f, 0.50f), 1_100L)
        assertNotNull(first)
        assertTrue(subject.isWaitingForRelease())
        subject.processPoint(HandGestureEngine.Point(0.50f, 0.50f), 1_600L)
        assertFalse(subject.isWaitingForRelease())
    }

    @Test
    fun stableReleaseAllowsAnotherDirectionalGesture() {
        val subject = engine(threshold = 0.12f, cooldown = 500L)
        subject.processPoint(HandGestureEngine.Point(0.70f, 0.50f), 1_000L)
        val first = subject.processPoint(HandGestureEngine.Point(0.50f, 0.50f), 1_100L)
        assertNotNull(first)
        subject.processPoint(HandGestureEngine.Point(0.50f, 0.50f), 1_600L)
        val second = subject.processPoint(HandGestureEngine.Point(0.70f, 0.50f), 1_750L)
        assertNotNull(second)
        assertEquals(GesturePreferences.Direction.RIGHT, second?.direction)
    }

    @Test
    fun lossOfHandResetsAfterGracePeriod() {
        val subject = engine()
        subject.processPoint(HandGestureEngine.Point(0.50f, 0.50f), 1_000L)
        subject.onNoHand(1_100L)
        assertTrue(subject.hasRecentHand(1_200L))
        subject.onNoHand(1_600L)
        assertFalse(subject.hasRecentHand(1_600L))
    }

    @Test
    fun sensitivityIsClampedToSupportedRange() {
        val subject = engine(threshold = 0.01f)
        assertEquals(GesturePreferences.MIN_SENSITIVITY, subject.getThreshold())
        subject.updateConfiguration(0.90f, 10L, false)
        assertEquals(GesturePreferences.MAX_SENSITIVITY, subject.getThreshold())
        assertEquals(GesturePreferences.MIN_COOLDOWN_MS, subject.getCooldownMs())
    }

    @Test
    fun configurationCanRequireOpenPalm() {
        val subject = engine()
        subject.updateConfiguration(0.15f, 900L, true)
        assertTrue(subject.getOpenPalmRequirement())
        subject.updateConfiguration(0.15f, 900L, false)
        assertFalse(subject.getOpenPalmRequirement())
    }

    @Test
    fun confidenceIsAlwaysNormalized() {
        val subject = engine()
        subject.processPoint(HandGestureEngine.Point(0.80f, 0.50f), 1_000L)
        val event = subject.processPoint(HandGestureEngine.Point(0.20f, 0.50f), 1_120L)
        assertNotNull(event)
        assertTrue(event!!.confidence in 0f..1f)
    }

    @Test
    fun resetClearsLockAndStatistics() {
        val subject = engine()
        subject.processPoint(HandGestureEngine.Point(0.80f, 0.50f), 1_000L)
        subject.processPoint(HandGestureEngine.Point(0.20f, 0.50f), 1_120L)
        assertTrue(subject.getFrameCount() > 0)
        subject.reset()
        assertEquals(0, subject.getFrameCount())
        assertFalse(subject.isWaitingForRelease())
        assertNull(subject.getLastDirection())
    }

    @Test
    fun handPresenceExpiresAtConfiguredWindow() {
        val subject = engine()
        subject.processPoint(HandGestureEngine.Point(0.50f, 0.50f), 2_000L)
        assertTrue(subject.hasRecentHand(2_300L))
        assertFalse(subject.hasRecentHand(2_700L))
    }

    @Test
    fun directionClassifierChoosesDominantAxis() {
        assertEquals(
            GesturePreferences.Direction.LEFT,
            GesturePreferences.Direction.fromDelta(-0.20f, 0.03f)
        )
        assertEquals(
            GesturePreferences.Direction.DOWN,
            GesturePreferences.Direction.fromDelta(0.02f, 0.20f)
        )
    }

    @Test
    fun metricsRemainReadableWithoutAHand() {
        val subject = engine()
        assertEquals(0, subject.getFrameCount())
        assertEquals(0, subject.getRejectedFrameCount())
        assertFalse(subject.isWaitingForRelease())
        assertTrue(subject.describeState().contains("locked=false"))
    }

    @Test
    fun tinyMovementDoesNotChangeDirectionHistory() {
        val subject = engine(threshold = 0.22f)
        subject.processPoint(HandGestureEngine.Point(0.50f, 0.50f), 1_000L)
        subject.processPoint(HandGestureEngine.Point(0.48f, 0.49f), 1_100L)
        assertNull(subject.getLastDirection())
    }

    @Test
    fun pointAtFrameEdgeCanBeTracked() {
        val subject = engine(threshold = 0.12f)
        subject.processPoint(HandGestureEngine.Point(0.05f, 0.50f), 1_000L)
        val event = subject.processPoint(HandGestureEngine.Point(0.22f, 0.50f), 1_100L)
        assertNotNull(event)
        assertEquals(GesturePreferences.Direction.RIGHT, event?.direction)
    }

    @Test
    fun repeatedSmallJitterDoesNotTrigger() {
        val subject = engine(threshold = 0.20f)
        subject.processPoint(HandGestureEngine.Point(0.50f, 0.50f), 1_000L)
        val positions = listOf(0.51f, 0.49f, 0.52f, 0.50f, 0.48f)
        var time = 1_050L
        positions.forEach { x ->
            assertNull(subject.processPoint(HandGestureEngine.Point(x, 0.50f), time))
            time += 50L
        }
    }
}
