package com.example.shaketowake.sensor

import org.junit.Assert.assertEquals
import org.junit.Test

class BackTapDetectorTest {

    private fun msToNs(ms: Long): Long = ms * 1_000_000L

    private fun feedRest(
        detector: BackTapDetector,
        startMs: Long,
        endMs: Long,
        stepMs: Long = 20L,
        x: Float = 0f,
        y: Float = EARTH_GRAVITY,
        z: Float = 0f
    ) {
        var t = startMs
        while (t <= endMs) {
            detector.onAccelerometerSample(x, y, z, msToNs(t))
            t += stepMs
        }
    }

    private fun feedTap(
        detector: BackTapDetector,
        peakMs: Long,
        dx: Float = 0f,
        dy: Float = 0f,
        dz: Float = 7.0f,
        baseY: Float = EARTH_GRAVITY,
        baseZ: Float = 0f
    ) {
        // Sharp tap impulse (~20 ms) followed by return to resting gravity.
        detector.onAccelerometerSample(dx, baseY + dy, baseZ + dz, msToNs(peakMs))
        detector.onAccelerometerSample(0f, baseY, baseZ, msToNs(peakMs + 20L))
        detector.onAccelerometerSample(0f, baseY, baseZ, msToNs(peakMs + 40L))
    }

    @Test
    fun restingGravityVerticalAndFlat_doesNotTrigger() {
        var triggers = 0
        val detector = BackTapDetector(onBackTap = { triggers += 1 })

        // Vertical phone resting (Y = 1G)
        feedRest(detector, 0L, 1_000L, x = 0f, y = EARTH_GRAVITY, z = 0f)
        assertEquals(0, triggers)

        // Flat phone resting (Z = 1G)
        detector.reset()
        feedRest(detector, 0L, 1_000L, x = 0f, y = 0f, z = EARTH_GRAVITY)
        assertEquals(0, triggers)
    }

    @Test
    fun singleBackTap_doesNotTriggerDoubleTap() {
        var triggers = 0
        val detector = BackTapDetector(requiredTaps = 2, onBackTap = { triggers += 1 })

        feedRest(detector, 0L, 100L)
        feedTap(detector, 120L, dz = 7.5f)
        feedRest(detector, 180L, 1_000L)

        assertEquals(0, triggers)
    }

    @Test
    fun fastDoubleBackTap_triggersOnce_andShortReboundDoesNotDoubleCount() {
        var triggers = 0
        val detector = BackTapDetector(
            thresholdG = 0.50f,
            requiredTaps = 2,
            onBackTap = { triggers += 1 }
        )

        feedRest(detector, 0L, 100L)
        // First tap at 120ms + short mechanical rebound at 140ms (20ms gap < 110ms minTapGapMs)
        detector.onAccelerometerSample(0f, EARTH_GRAVITY, 7.0f, msToNs(120L))
        detector.onAccelerometerSample(0f, EARTH_GRAVITY, -6.5f, msToNs(140L))
        detector.onAccelerometerSample(0f, EARTH_GRAVITY, 0f, msToNs(160L))
        assertEquals(0, triggers)

        feedRest(detector, 180L, 320L)
        // Second tap at 340ms (220ms after first tap)
        feedTap(detector, 340L, dz = 7.0f)
        assertEquals(1, triggers)
    }

    @Test
    fun slowDoubleBackTap_doesNotTrigger() {
        var triggers = 0
        val detector = BackTapDetector(
            thresholdG = 0.50f,
            requiredTaps = 2,
            maxTapGapMs = 550L,
            onBackTap = { triggers += 1 }
        )

        feedRest(detector, 0L, 100L)
        feedTap(detector, 120L, dz = 7.0f)
        feedRest(detector, 180L, 760L)
        // 660ms later (> 550ms maxTapGapMs) — expires previous tap
        feedTap(detector, 780L, dz = 7.0f)

        assertEquals(0, triggers)
    }

    @Test
    fun tripleBackTap_requiresThreeTaps() {
        var triggers = 0
        val detector = BackTapDetector(
            thresholdG = 0.50f,
            requiredTaps = 3,
            onBackTap = { triggers += 1 }
        )

        feedRest(detector, 0L, 100L)
        feedTap(detector, 120L, dz = 7.0f)
        feedRest(detector, 180L, 300L)
        feedTap(detector, 320L, dz = 7.0f)
        assertEquals(0, triggers)

        feedRest(detector, 380L, 500L)
        feedTap(detector, 520L, dz = 7.0f)
        assertEquals(1, triggers)
    }

    @Test
    fun lateralXYBump_isRejectedByZDominance() {
        var triggers = 0
        val detector = BackTapDetector(
            thresholdG = 0.50f,
            requiredTaps = 2,
            onBackTap = { triggers += 1 }
        )

        feedRest(detector, 0L, 100L)
        // Strong lateral X/Y impulses with equal or smaller Z component
        feedTap(detector, 120L, dx = 8.0f, dy = 0f, dz = 0f)
        feedRest(detector, 180L, 320L)
        feedTap(detector, 340L, dx = 8.0f, dy = 0f, dz = 0f)
        assertEquals(0, triggers)

        // Diagonal bump where Z does not exceed lateral * 1.25
        feedRest(detector, 400L, 1_000L)
        feedTap(detector, 1_020L, dx = 6.0f, dy = 0f, dz = 6.5f)
        feedRest(detector, 1_080L, 1_220L)
        feedTap(detector, 1_240L, dx = 6.0f, dy = 0f, dz = 6.5f)
        assertEquals(0, triggers)
    }

    @Test
    fun highGyroRotation_suppressesBackTapDetection() {
        var triggers = 0
        val detector = BackTapDetector(
            thresholdG = 0.50f,
            requiredTaps = 2,
            maxGyroRadPerSec = 3.5f,
            rotationSuppressMs = 250L,
            onBackTap = { triggers += 1 }
        )

        feedRest(detector, 0L, 100L)
        feedTap(detector, 120L, dz = 7.0f)
        // Phone flips quickly (> 3.5 rad/s) between taps
        detector.onGyroscopeSample(4.5f, 0f, 0f, msToNs(220L))
        feedTap(detector, 300L, dz = 7.0f)

        assertEquals(0, triggers)
    }

    @Test
    fun cooldown_blocksRapidDuplicateTriggers_thenAllowsNextDoubleTap() {
        var triggers = 0
        val detector = BackTapDetector(
            thresholdG = 0.50f,
            requiredTaps = 2,
            cooldownMs = 1200L,
            onBackTap = { triggers += 1 }
        )

        feedRest(detector, 0L, 100L)
        feedTap(detector, 120L, dz = 7.0f)
        feedRest(detector, 180L, 320L)
        feedTap(detector, 340L, dz = 7.0f)
        assertEquals(1, triggers)

        // Rapid double-tap during cooldown (t=600ms, 820ms) is ignored
        feedRest(detector, 400L, 580L)
        feedTap(detector, 600L, dz = 7.0f)
        feedRest(detector, 660L, 800L)
        feedTap(detector, 820L, dz = 7.0f)
        assertEquals(1, triggers)

        // After cooldown expires (340 + 1200 = 1540ms)
        feedRest(detector, 880L, 1_580L)
        feedTap(detector, 1_600L, dz = 7.0f)
        feedRest(detector, 1_660L, 1_800L)
        feedTap(detector, 1_820L, dz = 7.0f)
        assertEquals(2, triggers)
    }
}
