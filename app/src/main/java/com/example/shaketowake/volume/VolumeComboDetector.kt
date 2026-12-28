package com.example.shaketowake.volume

enum class VolumeButton(val code: Int) {
    DOWN(BTN_DOWN),
    UP(BTN_UP)
}

private const val BTN_DOWN = 0
private const val BTN_UP = 1

enum class VolumeCombo(val id: String, val pattern: IntArray) {
    DOUBLE_DOWN("double_down", intArrayOf(BTN_DOWN, BTN_DOWN)),
    DOUBLE_UP("double_up", intArrayOf(BTN_UP, BTN_UP)),
    TRIPLE_DOWN("triple_down", intArrayOf(BTN_DOWN, BTN_DOWN, BTN_DOWN)),
    DOWN_THEN_UP("down_up", intArrayOf(BTN_DOWN, BTN_UP)),
    UP_THEN_DOWN("up_down", intArrayOf(BTN_UP, BTN_DOWN));

    companion object {
        fun fromId(id: String?): VolumeCombo =
            entries.firstOrNull { it.id == id } ?: DOUBLE_DOWN
    }
}

/**
 * Pure-Kotlin, zero-allocation state machine that detects configurable volume
 * button press combinations within [maxIntervalMs]. Uses primitive fields so
 * callbacks from MediaSession / BroadcastReceiver incur no heap allocations.
 */
class VolumeComboDetector(
    @Volatile var combo: VolumeCombo = VolumeCombo.DOUBLE_DOWN,
    @Volatile var maxIntervalMs: Long = DEFAULT_INTERVAL_MS,
    private val minIntervalMs: Long = 35L,
    private val cooldownMs: Long = 1000L,
    private val onComboDetected: () -> Unit
) {
    private var matchedSteps = 0
    private var lastPressTimeMs = NO_TIMESTAMP
    private var lastTriggerTimeMs = NO_TIMESTAMP
    private var activeComboId = combo.id

    fun onVolumePress(button: VolumeButton, timestampMs: Long): Boolean {
        val currentCombo = combo
        if (currentCombo.id != activeComboId) {
            activeComboId = currentCombo.id
            matchedSteps = 0
            lastPressTimeMs = NO_TIMESTAMP
        }

        if (lastTriggerTimeMs != NO_TIMESTAMP) {
            val sinceTrigger = timestampMs - lastTriggerTimeMs
            if (sinceTrigger in 0 until cooldownMs) {
                return false
            }
            if (sinceTrigger < 0 || sinceTrigger >= cooldownMs) {
                lastTriggerTimeMs = NO_TIMESTAMP
            }
        }

        if (lastPressTimeMs != NO_TIMESTAMP) {
            val sinceLastPress = timestampMs - lastPressTimeMs
            if (sinceLastPress in 0 until minIntervalMs) {
                // Ignore hardware bounce or duplicate stream broadcasts.
                return false
            }
            if (sinceLastPress > maxIntervalMs || sinceLastPress < 0) {
                matchedSteps = 0
                lastPressTimeMs = NO_TIMESTAMP
            }
        }

        val btnCode = button.code
        val pattern = currentCombo.pattern
        if (btnCode == pattern[matchedSteps]) {
            matchedSteps += 1
            lastPressTimeMs = timestampMs
            if (matchedSteps >= pattern.size) {
                matchedSteps = 0
                lastPressTimeMs = NO_TIMESTAMP
                lastTriggerTimeMs = timestampMs
                onComboDetected()
                return true
            }
        } else if (btnCode == pattern[0]) {
            // Prefix fallback (e.g. DOWN, DOWN, UP matches DOWN_THEN_UP).
            matchedSteps = 1
            lastPressTimeMs = timestampMs
        } else {
            matchedSteps = 0
            lastPressTimeMs = NO_TIMESTAMP
        }

        return false
    }

    fun reset() {
        matchedSteps = 0
        lastPressTimeMs = NO_TIMESTAMP
        lastTriggerTimeMs = NO_TIMESTAMP
    }

    companion object {
        const val MIN_INTERVAL_MS = 250L
        const val MAX_INTERVAL_MS = 900L
        const val DEFAULT_INTERVAL_MS = 500L
        const val INTERVAL_STEP_MS = 50L
        private const val NO_TIMESTAMP = -1L
    }
}
