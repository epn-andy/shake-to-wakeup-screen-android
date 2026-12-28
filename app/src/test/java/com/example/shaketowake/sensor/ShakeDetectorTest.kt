package com.example.shaketowake.sensor

import org.junit.Assert.assertEquals
import org.junit.Test

class ShakeDetectorTest {

    private fun msToNs(ms: Long): Long = ms * 1_000_000L

    @Test
    fun restingGravity_doesNotTriggerShake() {
        var triggerCount = 0
        val detector = ShakeDetector(onShake = { triggerCount += 1 })

        for (timeMs in 0L..2_000L step 100L) {
            detector.onAccelerometerSample(0f, 0f, EARTH_GRAVITY, msToNs(timeMs))
        }

        assertEquals(0, triggerCount)
    }

    @Test
    fun singlePeak_doesNotTriggerShake() {
        var triggerCount = 0
        val detector = ShakeDetector(thresholdG = 2.3f, onShake = { triggerCount += 1 })

        detector.onAccelerometerSample(3.0f * EARTH_GRAVITY, 0f, 0f, msToNs(100L))
        detector.onAccelerometerSample(0f, 0f, EARTH_GRAVITY, msToNs(250L))

        assertEquals(0, triggerCount)
    }

    @Test
    fun sustainedConstantHighAcceleration_doesNotTriggerShake() {
        var triggerCount = 0
        val detector = ShakeDetector(thresholdG = 2.3f, onShake = { triggerCount += 1 })

        // Constant 3.0G without returning below hysteresis threshold should only count as one peak.
        for (timeMs in 100L..500L step 60L) {
            detector.onAccelerometerSample(3.0f * EARTH_GRAVITY, 0f, 0f, msToNs(timeMs))
        }

        assertEquals(0, triggerCount)
    }

    @Test
    fun twoValidPeaksWithinWindow_triggersShakeOnce() {
        var triggerCount = 0
        val detector = ShakeDetector(thresholdG = 2.3f, onShake = { triggerCount += 1 })

        // First peak at t=100ms
        detector.onAccelerometerSample(2.6f * EARTH_GRAVITY, 0f, 0f, msToNs(100L))
        // Drop below hysteresis threshold at t=150ms
        detector.onAccelerometerSample(0f, 0f, EARTH_GRAVITY, msToNs(150L))
        // Too-close second peak at t=160ms (< 80ms after first) should not trigger
        detector.onAccelerometerSample(2.8f * EARTH_GRAVITY, 0f, 0f, msToNs(160L))
        assertEquals(0, triggerCount)

        // Drop below hysteresis threshold again at t=190ms
        detector.onAccelerometerSample(0f, 0f, EARTH_GRAVITY, msToNs(190L))
        // Valid second peak at t=220ms (>= 80ms after first, <= 600ms window)
        detector.onAccelerometerSample(-2.7f * EARTH_GRAVITY, 0f, 0f, msToNs(220L))
        assertEquals(1, triggerCount)
    }

    @Test
    fun cooldown_blocksRapidDuplicateTriggers_thenAllowsNextShake() {
        var triggerCount = 0
        val detector = ShakeDetector(
            thresholdG = 2.3f,
            cooldownMs = 1500L,
            onShake = { triggerCount += 1 }
        )

        // First valid shake at t=100ms, 260ms
        detector.onAccelerometerSample(3.0f * EARTH_GRAVITY, 0f, 0f, msToNs(100L))
        detector.onAccelerometerSample(0f, 0f, EARTH_GRAVITY, msToNs(180L))
        detector.onAccelerometerSample(-3.0f * EARTH_GRAVITY, 0f, 0f, msToNs(260L))
        detector.onAccelerometerSample(0f, 0f, EARTH_GRAVITY, msToNs(320L))
        assertEquals(1, triggerCount)

        // Another shake during cooldown should be ignored
        detector.onAccelerometerSample(3.5f * EARTH_GRAVITY, 0f, 0f, msToNs(500L))
        detector.onAccelerometerSample(0f, 0f, EARTH_GRAVITY, msToNs(580L))
        detector.onAccelerometerSample(3.5f * EARTH_GRAVITY, 0f, 0f, msToNs(660L))
        detector.onAccelerometerSample(0f, 0f, EARTH_GRAVITY, msToNs(740L))
        assertEquals(1, triggerCount)

        // After cooldown expires (t=260 + 1500 = 1760ms)
        detector.onAccelerometerSample(3.0f * EARTH_GRAVITY, 0f, 0f, msToNs(1800L))
        detector.onAccelerometerSample(0f, 0f, EARTH_GRAVITY, msToNs(1880L))
        detector.onAccelerometerSample(-3.0f * EARTH_GRAVITY, 0f, 0f, msToNs(1960L))
        assertEquals(2, triggerCount)
    }

    @Test
    fun staleFirstPeak_expiresAndDoesNotCombineWithLaterBump() {
        var triggerCount = 0
        val detector = ShakeDetector(
            thresholdG = 2.3f,
            shakeWindowMs = 600L,
            onShake = { triggerCount += 1 }
        )

        detector.onAccelerometerSample(2.8f * EARTH_GRAVITY, 0f, 0f, msToNs(100L))
        detector.onAccelerometerSample(0f, 0f, EARTH_GRAVITY, msToNs(200L))
        // Second peak at t=800ms (> 600ms later) starts a new window
        detector.onAccelerometerSample(2.8f * EARTH_GRAVITY, 0f, 0f, msToNs(800L))
        assertEquals(0, triggerCount)

        detector.onAccelerometerSample(0f, 0f, EARTH_GRAVITY, msToNs(880L))
        detector.onAccelerometerSample(-2.8f * EARTH_GRAVITY, 0f, 0f, msToNs(960L))
        assertEquals(1, triggerCount)
    }

    @Test
    fun changingThresholdG_adjustsSensitivityDynamically() {
        var triggerCount = 0
        val detector = ShakeDetector(thresholdG = 3.0f, onShake = { triggerCount += 1 })

        detector.onAccelerometerSample(2.5f * EARTH_GRAVITY, 0f, 0f, msToNs(100L))
        detector.onAccelerometerSample(0f, 0f, EARTH_GRAVITY, msToNs(180L))
        detector.onAccelerometerSample(-2.5f * EARTH_GRAVITY, 0f, 0f, msToNs(260L))
        assertEquals(0, triggerCount)

        detector.thresholdG = 2.0f
        detector.reset()

        detector.onAccelerometerSample(2.5f * EARTH_GRAVITY, 0f, 0f, msToNs(400L))
        detector.onAccelerometerSample(0f, 0f, EARTH_GRAVITY, msToNs(480L))
        detector.onAccelerometerSample(-2.5f * EARTH_GRAVITY, 0f, 0f, msToNs(560L))
        assertEquals(1, triggerCount)
    }
}
