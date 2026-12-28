package com.example.shaketowake.service

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log

object ScreenWaker {
    private const val LOG_TAG = "ShakeToWake"
    private const val WAKE_LOCK_TAG = "ShakeToWake:ScreenWakeLock"
    private const val WAKE_TIMEOUT_MS = 5_000L
    private const val VIBRATION_DURATION_MS = 45L

    fun wakeScreen(context: Context, vibrate: Boolean) {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        if (powerManager.isInteractive) return

        Log.i(LOG_TAG, "Waking screen via wake lock (vibrate=$vibrate)")

        // ACQUIRE_CAUSES_WAKEUP turns on the display from a foreground service without
        // needing SYSTEM_ALERT_WINDOW or background activity launch exemptions.
        @Suppress("DEPRECATION")
        val wakeLock = powerManager.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                PowerManager.ACQUIRE_CAUSES_WAKEUP or
                PowerManager.ON_AFTER_RELEASE,
            WAKE_LOCK_TAG
        )
        wakeLock.acquire(WAKE_TIMEOUT_MS)

        if (vibrate) {
            vibrateBriefly(context)
        }
    }

    private fun vibrateBriefly(context: Context) {
        val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            manager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

        if (vibrator?.hasVibrator() == true) {
            vibrator.vibrate(
                VibrationEffect.createOneShot(VIBRATION_DURATION_MS, VibrationEffect.DEFAULT_AMPLITUDE)
            )
        }
    }
}
