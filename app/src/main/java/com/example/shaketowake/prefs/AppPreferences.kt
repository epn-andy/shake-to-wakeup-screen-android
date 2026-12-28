package com.example.shaketowake.prefs

import android.content.Context
import android.content.SharedPreferences
import com.example.shaketowake.sensor.BackTapCount
import com.example.shaketowake.sensor.BackTapDetector
import com.example.shaketowake.sensor.ShakeDetector
import com.example.shaketowake.volume.VolumeCombo
import com.example.shaketowake.volume.VolumeComboDetector
import java.util.concurrent.CopyOnWriteArraySet

data class ShakeSettings(
    val serviceEnabled: Boolean = false,
    val shakeWakeEnabled: Boolean = true,
    val thresholdG: Float = ShakeDetector.DEFAULT_THRESHOLD_G,
    val backTapEnabled: Boolean = true,
    val backTapCount: BackTapCount = BackTapCount.DOUBLE,
    val backTapThresholdG: Float = BackTapDetector.DEFAULT_THRESHOLD_G,
    val volumeWakeEnabled: Boolean = true,
    val volumeCombo: VolumeCombo = VolumeCombo.DOUBLE_DOWN,
    val volumeIntervalMs: Long = VolumeComboDetector.DEFAULT_INTERVAL_MS,
    val vibrateOnWake: Boolean = true,
    val pocketProtection: Boolean = false,
    val startOnBoot: Boolean = false
)

class AppPreferences private constructor(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var currentSettings: ShakeSettings = readSettings()
    private val listeners = CopyOnWriteArraySet<(ShakeSettings) -> Unit>()

    fun getSettings(): ShakeSettings = currentSettings

    fun addListener(listener: (ShakeSettings) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (ShakeSettings) -> Unit) {
        listeners.remove(listener)
    }

    private fun readSettings(): ShakeSettings = ShakeSettings(
        serviceEnabled = prefs.getBoolean(KEY_SERVICE_ENABLED, false),
        shakeWakeEnabled = prefs.getBoolean(KEY_SHAKE_WAKE_ENABLED, true),
        thresholdG = prefs.getFloat(KEY_THRESHOLD_G, ShakeDetector.DEFAULT_THRESHOLD_G)
            .coerceIn(ShakeDetector.MIN_THRESHOLD_G, ShakeDetector.MAX_THRESHOLD_G),
        backTapEnabled = prefs.getBoolean(KEY_BACK_TAP_ENABLED, true),
        backTapCount = BackTapCount.fromCount(
            prefs.getInt(KEY_BACK_TAP_COUNT, BackTapCount.DOUBLE.count)
        ),
        backTapThresholdG = prefs.getFloat(
            KEY_BACK_TAP_THRESHOLD_G,
            BackTapDetector.DEFAULT_THRESHOLD_G
        ).coerceIn(BackTapDetector.MIN_THRESHOLD_G, BackTapDetector.MAX_THRESHOLD_G),
        volumeWakeEnabled = prefs.getBoolean(KEY_VOLUME_WAKE_ENABLED, true),
        volumeCombo = VolumeCombo.fromId(
            prefs.getString(KEY_VOLUME_COMBO, VolumeCombo.DOUBLE_DOWN.id)
        ),
        volumeIntervalMs = prefs.getLong(
            KEY_VOLUME_INTERVAL_MS,
            VolumeComboDetector.DEFAULT_INTERVAL_MS
        ).coerceIn(VolumeComboDetector.MIN_INTERVAL_MS, VolumeComboDetector.MAX_INTERVAL_MS),
        vibrateOnWake = prefs.getBoolean(KEY_VIBRATE_ON_WAKE, true),
        pocketProtection = prefs.getBoolean(KEY_POCKET_PROTECTION, false),
        startOnBoot = prefs.getBoolean(KEY_START_ON_BOOT, false)
    )

    private fun notifyListeners(updated: ShakeSettings) {
        currentSettings = updated
        for (listener in listeners) {
            listener(updated)
        }
    }

    fun setServiceEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SERVICE_ENABLED, enabled).apply()
        notifyListeners(currentSettings.copy(serviceEnabled = enabled))
    }

    fun setShakeWakeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHAKE_WAKE_ENABLED, enabled).apply()
        notifyListeners(currentSettings.copy(shakeWakeEnabled = enabled))
    }

    fun setThresholdG(thresholdG: Float) {
        val clamped = thresholdG.coerceIn(ShakeDetector.MIN_THRESHOLD_G, ShakeDetector.MAX_THRESHOLD_G)
        prefs.edit().putFloat(KEY_THRESHOLD_G, clamped).apply()
        notifyListeners(currentSettings.copy(thresholdG = clamped))
    }

    fun setBackTapEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BACK_TAP_ENABLED, enabled).apply()
        notifyListeners(currentSettings.copy(backTapEnabled = enabled))
    }

    fun setBackTapCount(count: BackTapCount) {
        prefs.edit().putInt(KEY_BACK_TAP_COUNT, count.count).apply()
        notifyListeners(currentSettings.copy(backTapCount = count))
    }

    fun setBackTapThresholdG(thresholdG: Float) {
        val clamped = thresholdG.coerceIn(
            BackTapDetector.MIN_THRESHOLD_G,
            BackTapDetector.MAX_THRESHOLD_G
        )
        prefs.edit().putFloat(KEY_BACK_TAP_THRESHOLD_G, clamped).apply()
        notifyListeners(currentSettings.copy(backTapThresholdG = clamped))
    }

    fun setVolumeWakeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_VOLUME_WAKE_ENABLED, enabled).apply()
        notifyListeners(currentSettings.copy(volumeWakeEnabled = enabled))
    }

    fun setVolumeCombo(combo: VolumeCombo) {
        prefs.edit().putString(KEY_VOLUME_COMBO, combo.id).apply()
        notifyListeners(currentSettings.copy(volumeCombo = combo))
    }

    fun setVolumeIntervalMs(intervalMs: Long) {
        val clamped = intervalMs.coerceIn(
            VolumeComboDetector.MIN_INTERVAL_MS,
            VolumeComboDetector.MAX_INTERVAL_MS
        )
        prefs.edit().putLong(KEY_VOLUME_INTERVAL_MS, clamped).apply()
        notifyListeners(currentSettings.copy(volumeIntervalMs = clamped))
    }

    fun setVibrateOnWake(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_VIBRATE_ON_WAKE, enabled).apply()
        notifyListeners(currentSettings.copy(vibrateOnWake = enabled))
    }

    fun setPocketProtection(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_POCKET_PROTECTION, enabled).apply()
        notifyListeners(currentSettings.copy(pocketProtection = enabled))
    }

    fun setStartOnBoot(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_START_ON_BOOT, enabled).apply()
        notifyListeners(currentSettings.copy(startOnBoot = enabled))
    }

    companion object {
        private const val PREFS_NAME = "shake_to_wake_prefs"
        private const val KEY_SERVICE_ENABLED = "service_enabled"
        private const val KEY_SHAKE_WAKE_ENABLED = "shake_wake_enabled"
        private const val KEY_THRESHOLD_G = "threshold_g"
        private const val KEY_BACK_TAP_ENABLED = "back_tap_enabled"
        private const val KEY_BACK_TAP_COUNT = "back_tap_count"
        private const val KEY_BACK_TAP_THRESHOLD_G = "back_tap_threshold_g"
        private const val KEY_VOLUME_WAKE_ENABLED = "volume_wake_enabled"
        private const val KEY_VOLUME_COMBO = "volume_combo"
        private const val KEY_VOLUME_INTERVAL_MS = "volume_interval_ms"
        private const val KEY_VIBRATE_ON_WAKE = "vibrate_on_wake"
        private const val KEY_POCKET_PROTECTION = "pocket_protection"
        private const val KEY_START_ON_BOOT = "start_on_boot"

        @Volatile
        private var instance: AppPreferences? = null

        fun getInstance(context: Context): AppPreferences {
            return instance ?: synchronized(this) {
                instance ?: AppPreferences(context).also { instance = it }
            }
        }
    }
}
