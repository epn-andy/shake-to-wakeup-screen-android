package com.example.shaketowake.prefs

import android.content.Context
import android.content.SharedPreferences
import com.example.shaketowake.sensor.ShakeDetector
import java.util.concurrent.CopyOnWriteArraySet

data class ShakeSettings(
    val serviceEnabled: Boolean = false,
    val thresholdG: Float = ShakeDetector.DEFAULT_THRESHOLD_G,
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
        thresholdG = prefs.getFloat(KEY_THRESHOLD_G, ShakeDetector.DEFAULT_THRESHOLD_G)
            .coerceIn(ShakeDetector.MIN_THRESHOLD_G, ShakeDetector.MAX_THRESHOLD_G),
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

    fun setThresholdG(thresholdG: Float) {
        val clamped = thresholdG.coerceIn(ShakeDetector.MIN_THRESHOLD_G, ShakeDetector.MAX_THRESHOLD_G)
        prefs.edit().putFloat(KEY_THRESHOLD_G, clamped).apply()
        notifyListeners(currentSettings.copy(thresholdG = clamped))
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
        private const val KEY_THRESHOLD_G = "threshold_g"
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
