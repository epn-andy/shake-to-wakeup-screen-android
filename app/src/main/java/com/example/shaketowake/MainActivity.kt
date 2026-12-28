package com.example.shaketowake

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import com.example.shaketowake.prefs.AppPreferences
import com.example.shaketowake.prefs.ShakeSettings
import com.example.shaketowake.sensor.ShakeDetector
import com.example.shaketowake.service.ShakeWakeService
import com.example.shaketowake.volume.VolumeCombo
import com.example.shaketowake.volume.VolumeComboDetector
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : Activity(), SensorEventListener {

    private lateinit var prefs: AppPreferences
    private lateinit var sensorManager: SensorManager
    private lateinit var powerManager: PowerManager

    private var accelerometer: Sensor? = null
    private var hasProximitySensor = false

    private lateinit var cardNoAccel: View
    private lateinit var cardHero: LinearLayout
    private lateinit var viewStatusDot: View
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusDesc: TextView
    private lateinit var btnToggleService: Button
    private lateinit var switchShakeWake: Switch
    private lateinit var tvSensitivityLabel: TextView
    private lateinit var tvThresholdValue: TextView
    private lateinit var seekThreshold: SeekBar
    private lateinit var tvLiveG: TextView
    private lateinit var progressLiveG: ProgressBar
    private lateinit var tvShakeDetected: TextView
    private lateinit var switchVolumeWake: Switch
    private lateinit var spinnerVolumeCombo: Spinner
    private lateinit var tvVolumeIntervalValue: TextView
    private lateinit var seekVolumeInterval: SeekBar
    private lateinit var switchVibrate: Switch
    private lateinit var tvPocketTitle: TextView
    private lateinit var tvPocketSubtitle: TextView
    private lateinit var switchPocket: Switch
    private lateinit var switchBoot: Switch
    private lateinit var cardBattery: View
    private lateinit var btnBattery: Button

    private val comboEntries = VolumeCombo.entries
    private var isBindingSpinner = false

    private val uiHandler = Handler(Looper.getMainLooper())
    private val hideBadgeRunnable = Runnable {
        tvShakeDetected.visibility = View.GONE
    }

    private val previewDetector = ShakeDetector {
        uiHandler.post {
            tvShakeDetected.visibility = View.VISIBLE
            uiHandler.removeCallbacks(hideBadgeRunnable)
            uiHandler.postDelayed(hideBadgeRunnable, BADGE_DURATION_MS)
        }
    }

    private val runningListener: (Boolean) -> Unit = { running ->
        uiHandler.post { renderServiceState(running) }
    }

    private val settingsListener: (ShakeSettings) -> Unit = { settings ->
        uiHandler.post { renderSettings(settings) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = AppPreferences.getInstance(applicationContext)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        hasProximitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY) != null

        bindViews()
        setupVolumeComboSpinner()
        configureListeners()

        val hasAccelerometer = accelerometer != null
        cardNoAccel.visibility = if (hasAccelerometer) View.GONE else View.VISIBLE
        if (!hasAccelerometer) {
            switchShakeWake.isEnabled = false
            switchShakeWake.isChecked = false
        }

        if (!hasProximitySensor) {
            switchPocket.isEnabled = false
            switchPocket.isChecked = false
            tvPocketTitle.setTextColor(getColor(R.color.text_secondary))
            tvPocketSubtitle.setText(R.string.setting_pocket_unavailable)
        }

        renderSettings(prefs.getSettings())
        renderServiceState(ShakeWakeService.isRunning)
        renderBatteryCard()
    }

    override fun onResume() {
        super.onResume()
        ShakeWakeService.addRunningListener(runningListener)
        prefs.addListener(settingsListener)

        renderSettings(prefs.getSettings())
        renderServiceState(ShakeWakeService.isRunning)
        renderBatteryCard()

        previewDetector.reset()
        accelerometer?.let { sensor ->
            sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
        }
    }

    override fun onPause() {
        sensorManager.unregisterListener(this)
        ShakeWakeService.removeRunningListener(runningListener)
        prefs.removeListener(settingsListener)
        uiHandler.removeCallbacks(hideBadgeRunnable)
        super.onPause()
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER || event.values.size < 3) return

        val gForce = previewDetector.onAccelerometerSample(
            x = event.values[0],
            y = event.values[1],
            z = event.values[2],
            timestampNs = event.timestamp
        )

        tvLiveG.text = String.format(Locale.US, "%.2f G", gForce)
        val scaled = (gForce * 100f).roundToInt().coerceIn(0, progressLiveG.max)
        progressLiveG.progress = scaled
        val barColor = if (gForce >= previewDetector.thresholdG) {
            getColor(R.color.primary)
        } else {
            getColor(R.color.text_secondary)
        }
        progressLiveG.progressTintList = ColorStateList.valueOf(barColor)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_POST_NOTIFICATIONS) {
            // Start the service regardless of whether notification permission was granted.
            ShakeWakeService.start(this)
        }
    }

    private fun bindViews() {
        cardNoAccel = findViewById(R.id.card_no_accel)
        cardHero = findViewById(R.id.card_hero)
        viewStatusDot = findViewById(R.id.view_status_dot)
        tvStatusTitle = findViewById(R.id.tv_status_title)
        tvStatusDesc = findViewById(R.id.tv_status_desc)
        btnToggleService = findViewById(R.id.btn_toggle_service)
        switchShakeWake = findViewById(R.id.switch_shake_wake)
        tvSensitivityLabel = findViewById(R.id.tv_sensitivity_label)
        tvThresholdValue = findViewById(R.id.tv_threshold_value)
        seekThreshold = findViewById(R.id.seek_threshold)
        tvLiveG = findViewById(R.id.tv_live_g)
        progressLiveG = findViewById(R.id.progress_live_g)
        tvShakeDetected = findViewById(R.id.tv_shake_detected)
        switchVolumeWake = findViewById(R.id.switch_volume_wake)
        spinnerVolumeCombo = findViewById(R.id.spinner_volume_combo)
        tvVolumeIntervalValue = findViewById(R.id.tv_volume_interval_value)
        seekVolumeInterval = findViewById(R.id.seek_volume_interval)
        switchVibrate = findViewById(R.id.switch_vibrate)
        tvPocketTitle = findViewById(R.id.tv_pocket_title)
        tvPocketSubtitle = findViewById(R.id.tv_pocket_subtitle)
        switchPocket = findViewById(R.id.switch_pocket)
        switchBoot = findViewById(R.id.switch_boot)
        cardBattery = findViewById(R.id.card_battery)
        btnBattery = findViewById(R.id.btn_battery)
        tvLiveG.text = String.format(Locale.US, "%.2f G", 0f)
    }

    private fun setupVolumeComboSpinner() {
        val labels = comboEntries.map { combo -> getString(comboLabelRes(combo)) }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinnerVolumeCombo.adapter = adapter
    }

    private fun configureListeners() {
        btnToggleService.setOnClickListener {
            if (ShakeWakeService.isRunning) {
                ShakeWakeService.stop(this)
            } else {
                startServiceWithOptionalNotificationPermission()
            }
        }

        switchShakeWake.setOnCheckedChangeListener { _, isChecked ->
            if (accelerometer != null && prefs.getSettings().shakeWakeEnabled != isChecked) {
                prefs.setShakeWakeEnabled(isChecked)
            }
        }

        seekThreshold.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val thresholdG = progressToThresholdG(progress)
                previewDetector.thresholdG = thresholdG
                renderThreshold(thresholdG)
                prefs.setThresholdG(thresholdG)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        switchVolumeWake.setOnCheckedChangeListener { _, isChecked ->
            if (prefs.getSettings().volumeWakeEnabled != isChecked) {
                prefs.setVolumeWakeEnabled(isChecked)
            }
        }

        spinnerVolumeCombo.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                if (isBindingSpinner) return
                val selected = comboEntries.getOrNull(position) ?: return
                if (prefs.getSettings().volumeCombo != selected) {
                    prefs.setVolumeCombo(selected)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        seekVolumeInterval.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val intervalMs = progressToIntervalMs(progress)
                renderVolumeInterval(intervalMs)
                prefs.setVolumeIntervalMs(intervalMs)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        switchVibrate.setOnCheckedChangeListener { _, isChecked ->
            if (prefs.getSettings().vibrateOnWake != isChecked) {
                prefs.setVibrateOnWake(isChecked)
            }
        }

        switchPocket.setOnCheckedChangeListener { _, isChecked ->
            if (hasProximitySensor && prefs.getSettings().pocketProtection != isChecked) {
                prefs.setPocketProtection(isChecked)
            }
        }

        switchBoot.setOnCheckedChangeListener { _, isChecked ->
            if (prefs.getSettings().startOnBoot != isChecked) {
                prefs.setStartOnBoot(isChecked)
            }
        }

        btnBattery.setOnClickListener {
            openBatteryOptimizationSettings()
        }
    }

    private fun renderServiceState(isRunning: Boolean) {
        val hasAccelerometer = accelerometer != null
        val volumeEnabled = prefs.getSettings().volumeWakeEnabled
        btnToggleService.isEnabled = hasAccelerometer || volumeEnabled || isRunning

        if (isRunning) {
            cardHero.setBackgroundResource(R.drawable.bg_hero_active)
            viewStatusDot.setBackgroundResource(R.drawable.bg_dot_active)
            tvStatusTitle.setText(R.string.status_active)
            tvStatusTitle.setTextColor(getColor(R.color.text_hero_active))
            tvStatusDesc.setText(R.string.status_active_description)
            tvStatusDesc.setTextColor(getColor(R.color.text_hero_active))
            btnToggleService.setText(R.string.button_stop_service)
            btnToggleService.backgroundTintList = ColorStateList.valueOf(getColor(R.color.danger))
        } else {
            cardHero.setBackgroundResource(R.drawable.bg_hero_inactive)
            viewStatusDot.setBackgroundResource(R.drawable.bg_dot_inactive)
            tvStatusTitle.setText(R.string.status_inactive)
            tvStatusTitle.setTextColor(getColor(R.color.text_hero_inactive))
            tvStatusDesc.setText(R.string.status_inactive_description)
            tvStatusDesc.setTextColor(getColor(R.color.text_hero_inactive))
            btnToggleService.setText(R.string.button_start_service)
            btnToggleService.backgroundTintList = ColorStateList.valueOf(getColor(R.color.primary))
        }
    }

    private fun renderSettings(settings: ShakeSettings) {
        val hasAccelerometer = accelerometer != null
        val shakeChecked = hasAccelerometer && settings.shakeWakeEnabled
        if (switchShakeWake.isChecked != shakeChecked) {
            switchShakeWake.isChecked = shakeChecked
        }
        seekThreshold.isEnabled = shakeChecked

        previewDetector.thresholdG = settings.thresholdG
        val targetProgress = thresholdGToProgress(settings.thresholdG)
        if (seekThreshold.progress != targetProgress) {
            seekThreshold.progress = targetProgress
        }
        renderThreshold(settings.thresholdG)

        if (switchVolumeWake.isChecked != settings.volumeWakeEnabled) {
            switchVolumeWake.isChecked = settings.volumeWakeEnabled
        }
        spinnerVolumeCombo.isEnabled = settings.volumeWakeEnabled
        seekVolumeInterval.isEnabled = settings.volumeWakeEnabled

        val comboIndex = comboEntries.indexOf(settings.volumeCombo).coerceAtLeast(0)
        if (spinnerVolumeCombo.selectedItemPosition != comboIndex) {
            isBindingSpinner = true
            spinnerVolumeCombo.setSelection(comboIndex)
            isBindingSpinner = false
        }

        val intervalProgress = intervalMsToProgress(settings.volumeIntervalMs)
        if (seekVolumeInterval.progress != intervalProgress) {
            seekVolumeInterval.progress = intervalProgress
        }
        renderVolumeInterval(settings.volumeIntervalMs)

        if (switchVibrate.isChecked != settings.vibrateOnWake) {
            switchVibrate.isChecked = settings.vibrateOnWake
        }
        val pocketChecked = hasProximitySensor && settings.pocketProtection
        if (switchPocket.isChecked != pocketChecked) {
            switchPocket.isChecked = pocketChecked
        }
        if (switchBoot.isChecked != settings.startOnBoot) {
            switchBoot.isChecked = settings.startOnBoot
        }

        btnToggleService.isEnabled = hasAccelerometer || settings.volumeWakeEnabled || ShakeWakeService.isRunning
    }

    private fun renderThreshold(thresholdG: Float) {
        val labelRes = when {
            thresholdG < 2.0f -> R.string.sensitivity_high
            thresholdG <= 2.7f -> R.string.sensitivity_balanced
            else -> R.string.sensitivity_firm
        }
        tvSensitivityLabel.setText(labelRes)
        tvThresholdValue.text = String.format(Locale.US, "%.1f G", thresholdG)
    }

    private fun renderVolumeInterval(intervalMs: Long) {
        tvVolumeIntervalValue.text = String.format(Locale.US, "%d ms", intervalMs)
    }

    private fun comboLabelRes(combo: VolumeCombo): Int = when (combo) {
        VolumeCombo.DOUBLE_DOWN -> R.string.volume_combo_double_down
        VolumeCombo.DOUBLE_UP -> R.string.volume_combo_double_up
        VolumeCombo.TRIPLE_DOWN -> R.string.volume_combo_triple_down
        VolumeCombo.DOWN_THEN_UP -> R.string.volume_combo_down_up
        VolumeCombo.UP_THEN_DOWN -> R.string.volume_combo_up_down
    }

    private fun renderBatteryCard() {
        val ignoring = powerManager.isIgnoringBatteryOptimizations(packageName)
        cardBattery.visibility = if (ignoring) View.GONE else View.VISIBLE
    }

    private fun startServiceWithOptionalNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                requestPermissions(
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    REQ_POST_NOTIFICATIONS
                )
                return
            }
        }
        ShakeWakeService.start(this)
    }

    @SuppressLint("BatteryLife")
    private fun openBatteryOptimizationSettings() {
        val directIntent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName")
        )
        runCatching {
            startActivity(directIntent)
        }.onFailure {
            runCatching {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
    }

    private fun progressToThresholdG(progress: Int): Float =
        (ShakeDetector.MIN_THRESHOLD_G + progress * 0.1f)
            .coerceIn(ShakeDetector.MIN_THRESHOLD_G, ShakeDetector.MAX_THRESHOLD_G)

    private fun thresholdGToProgress(thresholdG: Float): Int =
        ((thresholdG - ShakeDetector.MIN_THRESHOLD_G) * 10f).roundToInt().coerceIn(0, seekThreshold.max)

    private fun progressToIntervalMs(progress: Int): Long =
        (VolumeComboDetector.MIN_INTERVAL_MS + progress * VolumeComboDetector.INTERVAL_STEP_MS)
            .coerceIn(VolumeComboDetector.MIN_INTERVAL_MS, VolumeComboDetector.MAX_INTERVAL_MS)

    private fun intervalMsToProgress(intervalMs: Long): Int =
        ((intervalMs - VolumeComboDetector.MIN_INTERVAL_MS) / VolumeComboDetector.INTERVAL_STEP_MS)
            .toInt()
            .coerceIn(0, seekVolumeInterval.max)

    companion object {
        private const val REQ_POST_NOTIFICATIONS = 100
        private const val BADGE_DURATION_MS = 1_800L
    }
}
