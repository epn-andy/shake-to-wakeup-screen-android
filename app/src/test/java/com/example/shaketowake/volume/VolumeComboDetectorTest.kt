package com.example.shaketowake.volume

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeComboDetectorTest {

    @Test
    fun singlePress_doesNotTrigger() {
        var count = 0
        val detector = VolumeComboDetector(
            combo = VolumeCombo.DOUBLE_DOWN,
            onComboDetected = { count += 1 }
        )

        assertFalse(detector.onVolumePress(VolumeButton.DOWN, 100L))
        assertEquals(0, count)
    }

    @Test
    fun fastDoubleDown_triggersOnce() {
        var count = 0
        val detector = VolumeComboDetector(
            combo = VolumeCombo.DOUBLE_DOWN,
            maxIntervalMs = 500L,
            onComboDetected = { count += 1 }
        )

        assertFalse(detector.onVolumePress(VolumeButton.DOWN, 100L))
        assertTrue(detector.onVolumePress(VolumeButton.DOWN, 320L))
        assertEquals(1, count)
    }

    @Test
    fun slowDoubleDown_doesNotTrigger() {
        var count = 0
        val detector = VolumeComboDetector(
            combo = VolumeCombo.DOUBLE_DOWN,
            maxIntervalMs = 500L,
            onComboDetected = { count += 1 }
        )

        assertFalse(detector.onVolumePress(VolumeButton.DOWN, 100L))
        assertFalse(detector.onVolumePress(VolumeButton.DOWN, 700L))
        assertEquals(0, count)

        // Third press quickly after the second now forms a valid pair.
        assertTrue(detector.onVolumePress(VolumeButton.DOWN, 900L))
        assertEquals(1, count)
    }

    @Test
    fun allComboVariants_matchOnlyExpectedSequences() {
        val cases = listOf(
            VolumeCombo.DOUBLE_DOWN to listOf(VolumeButton.DOWN, VolumeButton.DOWN),
            VolumeCombo.DOUBLE_UP to listOf(VolumeButton.UP, VolumeButton.UP),
            VolumeCombo.TRIPLE_DOWN to listOf(VolumeButton.DOWN, VolumeButton.DOWN, VolumeButton.DOWN),
            VolumeCombo.DOWN_THEN_UP to listOf(VolumeButton.DOWN, VolumeButton.UP),
            VolumeCombo.UP_THEN_DOWN to listOf(VolumeButton.UP, VolumeButton.DOWN)
        )

        for ((combo, expected) in cases) {
            var count = 0
            val detector = VolumeComboDetector(
                combo = combo,
                maxIntervalMs = 500L,
                onComboDetected = { count += 1 }
            )

            // Feed exact matching sequence
            expected.forEachIndexed { idx, btn ->
                val triggered = detector.onVolumePress(btn, 100L + idx * 150L)
                assertEquals(combo.name, idx == expected.lastIndex, triggered)
            }
            assertEquals("Expected trigger for ${combo.name}", 1, count)

            // Feed opposite sequence after cooldown — must not trigger
            detector.reset()
            expected.forEachIndexed { idx, btn ->
                val opposite = if (btn == VolumeButton.DOWN) VolumeButton.UP else VolumeButton.DOWN
                assertFalse("Unexpected trigger for ${combo.name}", detector.onVolumePress(opposite, 2000L + idx * 150L))
            }
            assertEquals(1, count)
        }
    }

    @Test
    fun prefixFallback_downDownUpMatchesDownThenUp() {
        var count = 0
        val detector = VolumeComboDetector(
            combo = VolumeCombo.DOWN_THEN_UP,
            maxIntervalMs = 500L,
            onComboDetected = { count += 1 }
        )

        assertFalse(detector.onVolumePress(VolumeButton.DOWN, 100L))
        // Second DOWN restarts the prefix instead of wiping progress
        assertFalse(detector.onVolumePress(VolumeButton.DOWN, 250L))
        assertTrue(detector.onVolumePress(VolumeButton.UP, 400L))
        assertEquals(1, count)
    }

    @Test
    fun bounceIgnored_andCooldownPreventsRapidRetrigger() {
        var count = 0
        val detector = VolumeComboDetector(
            combo = VolumeCombo.DOUBLE_DOWN,
            maxIntervalMs = 500L,
            minIntervalMs = 35L,
            cooldownMs = 1000L,
            onComboDetected = { count += 1 }
        )

        assertFalse(detector.onVolumePress(VolumeButton.DOWN, 100L))
        // Bounce 20ms later is ignored
        assertFalse(detector.onVolumePress(VolumeButton.DOWN, 120L))
        assertEquals(0, count)

        // Real second click at 250ms triggers
        assertTrue(detector.onVolumePress(VolumeButton.DOWN, 250L))
        assertEquals(1, count)

        // Rapid pair inside cooldown is ignored
        assertFalse(detector.onVolumePress(VolumeButton.DOWN, 500L))
        assertFalse(detector.onVolumePress(VolumeButton.DOWN, 650L))
        assertEquals(1, count)

        // Pair after cooldown expires (250 + 1000 = 1250ms) triggers again
        assertFalse(detector.onVolumePress(VolumeButton.DOWN, 1300L))
        assertTrue(detector.onVolumePress(VolumeButton.DOWN, 1450L))
        assertEquals(2, count)
    }
}
