package com.example.shaketowake.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.example.shaketowake.MainActivity
import com.example.shaketowake.R
import com.example.shaketowake.prefs.AppPreferences
import com.example.shaketowake.prefs.ShakeSettings
import com.example.shaketowake.sensor.BackTapDetector
import com.example.shaketowake.sensor.ShakeDetector
import com.example.shaketowake.volume.VolumeCombo
import com.example.shaketowake.volume.VolumeComboDetector
import com.example.shaketowake.volume.VolumeWakeController
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

class ShakeWakeService : Service(), SensorEventListener {

    private lateinit var prefs: AppPreferences
    private lateinit var sensorManager: SensorManager
    private lateinit var powerManager: PowerManager
    private lateinit var notificationManager: NotificationManager
    private lateinit var volumeWakeController: VolumeWakeController

    private var accelerometer: Sensor? = null
    private var gyroscope: Sensor? = null
    private var proximitySensor: Sensor? = null
    private var partialWakeLock: PowerManager.WakeLock? = null

    private var isScreenOffMode = false
    private var isAccelerometerRegistered = false
    private var registeredAccelDelay: Int = -1
    private var isGyroscopeRegistered = false
    private var isVolumeControllerActive = false
    private var isProximityRegistered = false
    private var isProximityNear = false
    private var isScreenReceiverRegistered = false
    private var currentSettings = ShakeSettings()

    private val shakeDetector = ShakeDetector {
        handleShakeDetected()
    }

    private val backTapDetector = BackTapDetector {
        handleBackTapDetected()
    }

    private val volumeComboDetector = VolumeComboDetector {
        handleVolumeComboDetected()
    }

    private val settingsListener: (ShakeSettings) -> Unit = { updated ->
        val prev = currentSettings
        currentSettings = updated
        shakeDetector.thresholdG = updated.thresholdG
        backTapDetector.thresholdG = updated.backTapThresholdG
        backTapDetector.requiredTaps = updated.backTapCount.count
        volumeComboDetector.combo = updated.volumeCombo
        volumeComboDetector.maxIntervalMs = updated.volumeIntervalMs

        val triggersChanged =
            updated.shakeWakeEnabled != prev.shakeWakeEnabled ||
                updated.backTapEnabled != prev.backTapEnabled ||
                updated.volumeWakeEnabled != prev.volumeWakeEnabled ||
                updated.pocketProtection != prev.pocketProtection
        if (triggersChanged && isScreenOffMode) {
            syncActiveScreenOffMonitors()
        }

        val notificationChanged =
            updated.shakeWakeEnabled != prev.shakeWakeEnabled ||
                updated.thresholdG != prev.thresholdG ||
                updated.backTapEnabled != prev.backTapEnabled ||
                updated.backTapCount != prev.backTapCount ||
                updated.volumeWakeEnabled != prev.volumeWakeEnabled ||
                updated.volumeCombo != prev.volumeCombo
        if (notificationChanged && isRunning) {
            notificationManager.notify(NOTIFICATION_ID, buildNotification(updated))
        }
    }

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> startScreenOffMonitoring()
                Intent.ACTION_SCREEN_ON -> stopScreenOffMonitoring()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = AppPreferences.getInstance(this)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        proximitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY)
        partialWakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            SENSOR_WAKE_LOCK_TAG
        ).apply {
            setReferenceCounted(false)
        }

        currentSettings = prefs.getSettings()
        shakeDetector.thresholdG = currentSettings.thresholdG
        backTapDetector.thresholdG = currentSettings.backTapThresholdG
        backTapDetector.requiredTaps = currentSettings.backTapCount.count
        volumeComboDetector.combo = currentSettings.volumeCombo
        volumeComboDetector.maxIntervalMs = currentSettings.volumeIntervalMs
        volumeWakeController = VolumeWakeController(this, volumeComboDetector)

        createNotificationChannel()
        registerScreenStateReceiver()
        prefs.addListener(settingsListener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Log.i(LOG_TAG, "Stopping ShakeWakeService")
            prefs.setServiceEnabled(false)
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        prefs.setServiceEnabled(true)
        val notification = buildNotification(currentSettings)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        setRunning(true)

        if (!powerManager.isInteractive) {
            startScreenOffMonitoring()
        } else {
            stopScreenOffMonitoring()
        }

        return START_STICKY
    }

    override fun onDestroy() {
        prefs.removeListener(settingsListener)
        stopScreenOffMonitoring()
        unregisterScreenStateReceiver()
        setRunning(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                if (event.values.size >= 3) {
                    val x = event.values[0]
                    val y = event.values[1]
                    val z = event.values[2]
                    val ts = event.timestamp
                    if (currentSettings.shakeWakeEnabled) {
                        shakeDetector.onAccelerometerSample(x, y, z, ts)
                    }
                    if (currentSettings.backTapEnabled) {
                        backTapDetector.onAccelerometerSample(x, y, z, ts)
                    }
                }
            }
            Sensor.TYPE_GYROSCOPE -> {
                if (currentSettings.backTapEnabled && event.values.size >= 3) {
                    backTapDetector.onGyroscopeSample(
                        gx = event.values[0],
                        gy = event.values[1],
                        gz = event.values[2],
                        timestampNs = event.timestamp
                    )
                }
            }
            Sensor.TYPE_PROXIMITY -> {
                val maxRange = event.sensor.maximumRange
                isProximityNear = event.values.isNotEmpty() && event.values[0] < maxRange
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun handleShakeDetected() {
        if (isBlockedByPocketProtection()) {
            Log.i(LOG_TAG, "Shake ignored because proximity sensor reports near (pocket protection)")
            return
        }
        Log.i(LOG_TAG, "Shake detected! Attempting to wake screen")
        volumeWakeController.stop()
        isVolumeControllerActive = false
        ScreenWaker.wakeScreen(this, vibrate = currentSettings.vibrateOnWake)
    }

    private fun handleBackTapDetected() {
        if (isBlockedByPocketProtection()) {
            Log.i(LOG_TAG, "Back tap ignored because proximity sensor reports near (pocket protection)")
            return
        }
        Log.i(LOG_TAG, "Back tap (${currentSettings.backTapCount.count}x) detected! Waking screen")
        volumeWakeController.stop()
        isVolumeControllerActive = false
        ScreenWaker.wakeScreen(this, vibrate = currentSettings.vibrateOnWake)
    }

    private fun handleVolumeComboDetected() {
        if (isBlockedByPocketProtection()) {
            Log.i(LOG_TAG, "Volume combo ignored because proximity sensor reports near (pocket protection)")
            return
        }
        Log.i(LOG_TAG, "Volume combo (${currentSettings.volumeCombo.id}) detected! Waking screen")
        // Immediately release volume routing so hardware volume keys act normally right away.
        volumeWakeController.stop()
        isVolumeControllerActive = false
        ScreenWaker.wakeScreen(this, vibrate = currentSettings.vibrateOnWake)
    }

    private fun isBlockedByPocketProtection(): Boolean =
        currentSettings.pocketProtection && proximitySensor != null && isProximityNear

    private fun startScreenOffMonitoring() {
        if (isScreenOffMode) {
            syncActiveScreenOffMonitors()
            return
        }

        isScreenOffMode = true
        isProximityNear = false
        shakeDetector.reset()
        backTapDetector.reset()
        volumeComboDetector.reset()
        syncActiveScreenOffMonitors()

        Log.i(
            LOG_TAG,
            "Screen-off monitoring started (shake=${currentSettings.shakeWakeEnabled}, " +
                "threshold=${currentSettings.thresholdG}G, backTap=${currentSettings.backTapEnabled}, " +
                "backTap=${currentSettings.backTapCount.count}x@${currentSettings.backTapThresholdG}G, " +
                "volume=${currentSettings.volumeWakeEnabled}, combo=${currentSettings.volumeCombo.id})"
        )
    }

    private fun syncActiveScreenOffMonitors() {
        val accel = accelerometer
        val gyro = gyroscope
        val wantShake = isScreenOffMode && currentSettings.shakeWakeEnabled && accel != null
        val wantBackTap = isScreenOffMode && currentSettings.backTapEnabled && accel != null
        val wantAccel = wantShake || wantBackTap
        val wantGyro = wantBackTap && gyro != null
        val wantVolume = isScreenOffMode && currentSettings.volumeWakeEnabled

        // Manage partial wake lock before registering sensors/media session.
        if (wantAccel || wantVolume) {
            val wakeLock = partialWakeLock
            if (wakeLock != null && !wakeLock.isHeld) {
                wakeLock.acquire()
            }
        }

        // SENSOR_DELAY_GAME (~50 Hz) captures crisp 20-40 ms back taps while staying well under
        // Android 12's 200 Hz cap; drop to SENSOR_DELAY_UI (~16.6 Hz) when Shake-only.
        val desiredAccelDelay =
            if (wantBackTap) SensorManager.SENSOR_DELAY_GAME else SensorManager.SENSOR_DELAY_UI

        if (wantAccel && (!isAccelerometerRegistered || registeredAccelDelay != desiredAccelDelay)) {
            if (isAccelerometerRegistered) {
                sensorManager.unregisterListener(this, accel)
            }
            shakeDetector.reset()
            backTapDetector.reset()
            sensorManager.registerListener(this, accel, desiredAccelDelay)
            isAccelerometerRegistered = true
            registeredAccelDelay = desiredAccelDelay
        } else if (!wantAccel && isAccelerometerRegistered) {
            sensorManager.unregisterListener(this, accel)
            isAccelerometerRegistered = false
            registeredAccelDelay = -1
            shakeDetector.reset()
            backTapDetector.reset()
        }

        if (wantGyro && !isGyroscopeRegistered) {
            sensorManager.registerListener(this, gyro, SensorManager.SENSOR_DELAY_GAME)
            isGyroscopeRegistered = true
        } else if (!wantGyro && isGyroscopeRegistered) {
            sensorManager.unregisterListener(this, gyro)
            isGyroscopeRegistered = false
        }

        if (wantVolume && !isVolumeControllerActive) {
            volumeComboDetector.reset()
            volumeWakeController.start()
            isVolumeControllerActive = volumeWakeController.isStarted
        } else if (!wantVolume && isVolumeControllerActive) {
            volumeWakeController.stop()
            isVolumeControllerActive = false
        }

        updateProximityListenerRegistration()

        if (!isAccelerometerRegistered && !isVolumeControllerActive) {
            releasePartialWakeLock()
        }
    }

    private fun stopScreenOffMonitoring() {
        val hadActive =
            isScreenOffMode ||
                isAccelerometerRegistered ||
                isGyroscopeRegistered ||
                isVolumeControllerActive ||
                isProximityRegistered

        isScreenOffMode = false
        if (isAccelerometerRegistered || isGyroscopeRegistered || isProximityRegistered) {
            sensorManager.unregisterListener(this)
        }
        isAccelerometerRegistered = false
        registeredAccelDelay = -1
        isGyroscopeRegistered = false
        isProximityRegistered = false
        isProximityNear = false

        volumeWakeController.stop()
        isVolumeControllerActive = false

        shakeDetector.reset()
        backTapDetector.reset()
        volumeComboDetector.reset()
        releasePartialWakeLock()

        if (hadActive) {
            Log.i(LOG_TAG, "Screen-off monitoring stopped")
        }
    }

    private fun updateProximityListenerRegistration() {
        val sensor = proximitySensor ?: return
        val shouldRegister =
            isScreenOffMode &&
                currentSettings.pocketProtection &&
                (isAccelerometerRegistered || isVolumeControllerActive)

        if (shouldRegister && !isProximityRegistered) {
            sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            isProximityRegistered = true
        } else if (!shouldRegister && isProximityRegistered) {
            sensorManager.unregisterListener(this, sensor)
            isProximityRegistered = false
            isProximityNear = false
        }
    }

    private fun releasePartialWakeLock() {
        val wakeLock = partialWakeLock ?: return
        if (wakeLock.isHeld) {
            wakeLock.release()
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun registerScreenStateReceiver() {
        if (isScreenReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenStateReceiver, filter)
        }
        isScreenReceiverRegistered = true
    }

    private fun unregisterScreenStateReceiver() {
        if (!isScreenReceiverRegistered) return
        runCatching { unregisterReceiver(screenStateReceiver) }
        isScreenReceiverRegistered = false
    }

    private fun stopForegroundAndSelf() {
        stopScreenOffMonitoring()
        setRunning(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(settings: ShakeSettings): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ShakeWakeService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_notification),
            getString(R.string.action_stop),
            stopIntent
        ).build()

        val activeTriggers = mutableListOf<String>()
        if (settings.shakeWakeEnabled && accelerometer != null) {
            val formattedThreshold = String.format(Locale.US, "%.1f", settings.thresholdG)
            activeTriggers.add(getString(R.string.notification_part_shake, formattedThreshold))
        }
        if (settings.backTapEnabled && accelerometer != null) {
            activeTriggers.add(getString(R.string.notification_part_back_tap, settings.backTapCount.count))
        }
        if (settings.volumeWakeEnabled) {
            val comboName = getString(comboShortLabelRes(settings.volumeCombo))
            activeTriggers.add(getString(R.string.notification_part_volume, comboName))
        }

        val contentText = if (activeTriggers.isEmpty()) {
            getString(R.string.notification_text_paused)
        } else {
            activeTriggers.joinToString(separator = " • ")
        }

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setContentIntent(openAppIntent)
            .addAction(stopAction)
            .build()
    }

    private fun comboShortLabelRes(combo: VolumeCombo): Int = when (combo) {
        VolumeCombo.DOUBLE_DOWN -> R.string.volume_combo_double_down
        VolumeCombo.DOUBLE_UP -> R.string.volume_combo_double_up
        VolumeCombo.TRIPLE_DOWN -> R.string.volume_combo_triple_down
        VolumeCombo.DOWN_THEN_UP -> R.string.volume_combo_down_up
        VolumeCombo.UP_THEN_DOWN -> R.string.volume_combo_up_down
    }

    companion object {
        private const val LOG_TAG = "ShakeToWake"
        const val ACTION_START = "com.example.shaketowake.action.START"
        const val ACTION_STOP = "com.example.shaketowake.action.STOP"

        private const val CHANNEL_ID = "shake_to_wake_service"
        private const val NOTIFICATION_ID = 1001
        private const val SENSOR_WAKE_LOCK_TAG = "ShakeToWake:SensorMonitorLock"

        @Volatile
        var isRunning: Boolean = false
            private set

        private val runningListeners = CopyOnWriteArraySet<(Boolean) -> Unit>()

        fun addRunningListener(listener: (Boolean) -> Unit) {
            runningListeners.add(listener)
        }

        fun removeRunningListener(listener: (Boolean) -> Unit) {
            runningListeners.remove(listener)
        }

        private fun setRunning(running: Boolean) {
            isRunning = running
            for (listener in runningListeners) {
                listener(running)
            }
        }

        fun start(context: Context) {
            val intent = Intent(context, ShakeWakeService::class.java).apply {
                action = ACTION_START
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, ShakeWakeService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
