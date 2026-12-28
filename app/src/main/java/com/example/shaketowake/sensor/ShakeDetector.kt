package com.example.shaketowake.sensor

import kotlin.math.sqrt

const val EARTH_GRAVITY = 9.80665f

/**
 * Zero-allocation pure-Kotlin accelerometer shake detector that triggers [onShake]
 * when [requiredPeaks] rising-edge peaks exceed [thresholdG] within [shakeWindowMs],
 * spaced at least [minPeakGapMs] apart. Enforces a [cooldownMs] window after triggering.
 */
class ShakeDetector(
    @Volatile var thresholdG: Float = DEFAULT_THRESHOLD_G,
    private val minPeakGapMs: Long = 80L,
    private val shakeWindowMs: Long = 600L,
    private val requiredPeaks: Int = 2,
    private val cooldownMs: Long = 1500L,
    private val onShake: () -> Unit
) {
    private var peakCount = 0
    private var lastPeakTimeMs = NO_TIMESTAMP
    private var lastTriggerTimeMs = NO_TIMESTAMP
    private var inPeak = false

    fun onAccelerometerSample(x: Float, y: Float, z: Float, timestampNs: Long): Float {
        val gForce = sqrt(x * x + y * y + z * z) / EARTH_GRAVITY
        val timestampMs = timestampNs / 1_000_000L

        val threshold = thresholdG
        if (lastTriggerTimeMs != NO_TIMESTAMP) {
            val sinceTrigger = timestampMs - lastTriggerTimeMs
            if (sinceTrigger in 0 until cooldownMs) {
                if (gForce < threshold * HYSTERESIS_FACTOR) {
                    inPeak = false
                }
                return gForce
            }
            if (sinceTrigger < 0 || sinceTrigger >= cooldownMs) {
                lastTriggerTimeMs = NO_TIMESTAMP
            }
        }

        if (lastPeakTimeMs != NO_TIMESTAMP) {
            val sinceLastPeak = timestampMs - lastPeakTimeMs
            if (sinceLastPeak > shakeWindowMs || sinceLastPeak < 0) {
                peakCount = 0
                lastPeakTimeMs = NO_TIMESTAMP
            }
        }

        if (inPeak) {
            if (gForce < threshold * HYSTERESIS_FACTOR) {
                inPeak = false
            }
            return gForce
        }

        if (gForce >= threshold) {
            inPeak = true
            if (lastPeakTimeMs == NO_TIMESTAMP || timestampMs - lastPeakTimeMs >= minPeakGapMs) {
                peakCount += 1
                lastPeakTimeMs = timestampMs
                if (peakCount >= requiredPeaks) {
                    peakCount = 0
                    lastPeakTimeMs = NO_TIMESTAMP
                    lastTriggerTimeMs = timestampMs
                    onShake()
                }
            }
        }

        return gForce
    }

    fun reset() {
        peakCount = 0
        lastPeakTimeMs = NO_TIMESTAMP
        lastTriggerTimeMs = NO_TIMESTAMP
        inPeak = false
    }

    companion object {
        const val MIN_THRESHOLD_G = 1.5f
        const val MAX_THRESHOLD_G = 3.8f
        const val DEFAULT_THRESHOLD_G = 2.3f
        private const val NO_TIMESTAMP = -1L
        private const val HYSTERESIS_FACTOR = 0.85f
    }
}
