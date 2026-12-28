package com.example.shaketowake.sensor

import kotlin.math.abs
import kotlin.math.sqrt

enum class BackTapCount(val count: Int) {
    DOUBLE(2),
    TRIPLE(3);

    companion object {
        fun fromCount(count: Int): BackTapCount =
            entries.firstOrNull { it.count == count } ?: DOUBLE
    }
}

/**
 * Pure-Kotlin, zero-allocation back-tap detector (inspired by Pixel Quick Tap).
 *
 * Uses a sampling-rate-independent 1st-order high-pass filter to isolate sudden
 * impulses from gravity, requires Z-axis dominance (perpendicular to the back of
 * the phone), and optionally suppresses detection during fast rotation when
 * gyroscope samples are supplied.
 */
class BackTapDetector(
    @Volatile var thresholdG: Float = DEFAULT_THRESHOLD_G,
    @Volatile var requiredTaps: Int = BackTapCount.DOUBLE.count,
    private val minTapGapMs: Long = 110L,
    private val maxTapGapMs: Long = 550L,
    private val cooldownMs: Long = 1200L,
    private val zDominanceRatio: Float = 1.25f,
    private val maxGyroRadPerSec: Float = 3.5f,
    private val rotationSuppressMs: Long = 250L,
    private val onBackTap: () -> Unit
) {
    private var initialized = false
    private var prevX = 0f
    private var prevY = 0f
    private var prevZ = 0f
    private var prevTimestampNs = NO_TIMESTAMP

    private var hpX = 0f
    private var hpY = 0f
    private var hpZ = 0f

    private var tapCount = 0
    private var lastTapTimeMs = NO_TIMESTAMP
    private var lastTriggerTimeMs = NO_TIMESTAMP
    private var lastHighRotationMs = NO_TIMESTAMP
    private var inTap = false
    private var activeRequiredTaps = requiredTaps

    fun onGyroscopeSample(gx: Float, gy: Float, gz: Float, timestampNs: Long) {
        val angularSpeed = sqrt(gx * gx + gy * gy + gz * gz)
        if (angularSpeed > maxGyroRadPerSec) {
            lastHighRotationMs = timestampNs / 1_000_000L
            tapCount = 0
            lastTapTimeMs = NO_TIMESTAMP
        }
    }

    fun onAccelerometerSample(x: Float, y: Float, z: Float, timestampNs: Long): Float {
        if (!initialized) {
            initialized = true
            prevX = x
            prevY = y
            prevZ = z
            prevTimestampNs = timestampNs
            hpX = 0f
            hpY = 0f
            hpZ = 0f
            return 0f
        }

        val dtNs = timestampNs - prevTimestampNs
        if (dtNs <= 0L) {
            return abs(hpZ) / EARTH_GRAVITY
        }

        val dtSec = (dtNs / 1_000_000_000f).coerceIn(0.001f, 0.25f)
        val alpha = HIGH_PASS_TAU_SEC / (HIGH_PASS_TAU_SEC + dtSec)

        hpX = alpha * (hpX + x - prevX)
        hpY = alpha * (hpY + y - prevY)
        hpZ = alpha * (hpZ + z - prevZ)

        prevX = x
        prevY = y
        prevZ = z
        prevTimestampNs = timestampNs

        val zImpulseG = abs(hpZ) / EARTH_GRAVITY
        val lateralImpulseG = sqrt(hpX * hpX + hpY * hpY) / EARTH_GRAVITY
        val timestampMs = timestampNs / 1_000_000L
        val threshold = thresholdG
        val targetTaps = requiredTaps.coerceAtLeast(1)

        if (targetTaps != activeRequiredTaps) {
            activeRequiredTaps = targetTaps
            tapCount = 0
            lastTapTimeMs = NO_TIMESTAMP
        }

        if (lastTriggerTimeMs != NO_TIMESTAMP) {
            val sinceTrigger = timestampMs - lastTriggerTimeMs
            if (sinceTrigger in 0 until cooldownMs) {
                if (zImpulseG < threshold * HYSTERESIS_FACTOR) {
                    inTap = false
                }
                return zImpulseG
            }
            if (sinceTrigger < 0 || sinceTrigger >= cooldownMs) {
                lastTriggerTimeMs = NO_TIMESTAMP
            }
        }

        if (lastTapTimeMs != NO_TIMESTAMP) {
            val sinceLastTap = timestampMs - lastTapTimeMs
            if (sinceLastTap > maxTapGapMs || sinceLastTap < 0) {
                tapCount = 0
                lastTapTimeMs = NO_TIMESTAMP
            }
        }

        if (lastHighRotationMs != NO_TIMESTAMP) {
            val sinceRotation = timestampMs - lastHighRotationMs
            if (sinceRotation in 0 until rotationSuppressMs) {
                tapCount = 0
                lastTapTimeMs = NO_TIMESTAMP
                if (zImpulseG < threshold * HYSTERESIS_FACTOR) {
                    inTap = false
                }
                return zImpulseG
            }
            if (sinceRotation < 0 || sinceRotation >= rotationSuppressMs) {
                lastHighRotationMs = NO_TIMESTAMP
            }
        }

        if (inTap) {
            if (zImpulseG < threshold * HYSTERESIS_FACTOR) {
                inTap = false
            }
            return zImpulseG
        }

        if (zImpulseG >= threshold) {
            inTap = true
            val isZDominant = zImpulseG >= lateralImpulseG * zDominanceRatio
            val spacedEnough =
                lastTapTimeMs == NO_TIMESTAMP || timestampMs - lastTapTimeMs >= minTapGapMs
            if (isZDominant && spacedEnough) {
                tapCount += 1
                lastTapTimeMs = timestampMs
                if (tapCount >= targetTaps) {
                    tapCount = 0
                    lastTapTimeMs = NO_TIMESTAMP
                    lastTriggerTimeMs = timestampMs
                    onBackTap()
                }
            }
        }

        return zImpulseG
    }

    fun reset() {
        initialized = false
        prevX = 0f
        prevY = 0f
        prevZ = 0f
        prevTimestampNs = NO_TIMESTAMP
        hpX = 0f
        hpY = 0f
        hpZ = 0f
        tapCount = 0
        lastTapTimeMs = NO_TIMESTAMP
        lastTriggerTimeMs = NO_TIMESTAMP
        lastHighRotationMs = NO_TIMESTAMP
        inTap = false
        activeRequiredTaps = requiredTaps.coerceAtLeast(1)
    }

    companion object {
        const val MIN_THRESHOLD_G = 0.25f
        const val MAX_THRESHOLD_G = 1.10f
        const val DEFAULT_THRESHOLD_G = 0.50f
        const val STEP_G = 0.05f
        private const val NO_TIMESTAMP = -1L
        private const val HIGH_PASS_TAU_SEC = 0.06f
        private const val HYSTERESIS_FACTOR = 0.55f
    }
}
