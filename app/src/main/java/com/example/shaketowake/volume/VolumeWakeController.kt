package com.example.shaketowake.volume

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log

/**
 * Listens for hardware volume button presses ONLY while the screen is off.
 *
 * Primary path (when no external media/call is active): plays a silent zero-PCM
 * static AudioTrack loop (no audio focus requested) with an active remote
 * [MediaSession] + [VolumeProvider] so screen-off volume clicks are delivered
 * without altering the user's real system volume.
 *
 * Fallback path: passively observes `android.media.VOLUME_CHANGED_ACTION` while
 * screen is off (deduplicated against recent VolumeProvider callbacks) in case
 * external audio is active or a ROM adjusts stream volume directly.
 */
class VolumeWakeController(
    private val context: Context,
    private val comboDetector: VolumeComboDetector
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager

    private var mediaSession: MediaSession? = null
    private var silentTrack: AudioTrack? = null
    private var isVolumeReceiverRegistered = false

    @Volatile
    var isStarted: Boolean = false
        private set

    @Volatile
    private var lastRemoteEventTimeMs = -1L

    private val volumeChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (!isStarted || powerManager.isInteractive) return
            if (intent?.action != ACTION_VOLUME_CHANGED) return

            val now = SystemClock.elapsedRealtime()
            val lastRemote = lastRemoteEventTimeMs
            if (lastRemote > 0L && now - lastRemote < REMOTE_DEDUPE_MS) {
                return
            }

            val streamType = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1)
            if (streamType !in WATCHED_STREAMS) return

            val newVal = intent.getIntExtra(EXTRA_VOLUME_STREAM_VALUE, -1)
            val prevVal = intent.getIntExtra(EXTRA_VOLUME_STREAM_PREV_VALUE, -1)
            if (newVal < 0 || prevVal < 0 || newVal == prevVal) return

            val button = if (newVal < prevVal) VolumeButton.DOWN else VolumeButton.UP
            Log.i(LOG_TAG, "Screen-off volume press (stream=$streamType): $button")
            comboDetector.onVolumePress(button, now)
        }
    }

    fun start() {
        if (isStarted || powerManager.isInteractive) return

        isStarted = true
        lastRemoteEventTimeMs = -1L
        comboDetector.reset()

        val externalAudioOrCall =
            audioManager.isMusicActive || audioManager.mode != AudioManager.MODE_NORMAL
        if (!externalAudioOrCall) {
            startSilentAudioTrack()
            startRemoteMediaSession()
        } else {
            Log.i(LOG_TAG, "External audio/call active; using passive volume-change fallback only")
        }

        registerVolumeReceiver()
    }

    fun stop() {
        if (!isStarted && mediaSession == null && silentTrack == null && !isVolumeReceiverRegistered) {
            return
        }

        isStarted = false
        lastRemoteEventTimeMs = -1L
        unregisterVolumeReceiver()
        stopRemoteMediaSession()
        stopSilentAudioTrack()
        comboDetector.reset()
    }

    private fun startSilentAudioTrack() {
        runCatching {
            val bufferBytes = SILENT_FRAMES * 2 // 16-bit mono PCM
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val format = AudioFormat.Builder()
                .setSampleRate(SILENT_SAMPLE_RATE_HZ)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build()

            val track = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            val silence = ByteArray(bufferBytes)
            track.write(silence, 0, silence.size)
            track.setVolume(0f)
            track.setLoopPoints(0, SILENT_FRAMES, -1)
            track.play()
            silentTrack = track
        }.onFailure { err ->
            Log.w(LOG_TAG, "Could not start silent AudioTrack for volume routing", err)
            stopSilentAudioTrack()
        }
    }

    private fun stopSilentAudioTrack() {
        val track = silentTrack ?: return
        silentTrack = null
        runCatching {
            track.pause()
            track.stop()
        }
        runCatching { track.release() }
    }

    private fun startRemoteMediaSession() {
        runCatching {
            val session = MediaSession(context, SESSION_TAG)
            // MediaSession only dispatches MSG_ADJUST_VOLUME to VolumeProvider when a Callback
            // (and its CallbackMessageHandler) is registered.
            session.setCallback(object : MediaSession.Callback() {}, Handler(Looper.getMainLooper()))
            val provider = object : VolumeProvider(
                VOLUME_CONTROL_RELATIVE,
                REMOTE_MAX_VOLUME,
                REMOTE_MID_VOLUME
            ) {
                override fun onAdjustVolume(direction: Int) {
                    if (!isStarted || powerManager.isInteractive || direction == 0) return

                    currentVolume = REMOTE_MID_VOLUME
                    val now = SystemClock.elapsedRealtime()
                    lastRemoteEventTimeMs = now

                    val button = if (direction < 0) VolumeButton.DOWN else VolumeButton.UP
                    Log.i(LOG_TAG, "Screen-off volume press: $button")
                    comboDetector.onVolumePress(button, now)
                }
            }

            session.setPlaybackToRemote(provider)
            val state = PlaybackState.Builder()
                .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build()
            session.setPlaybackState(state)
            session.isActive = true
            mediaSession = session
        }.onFailure { err ->
            Log.w(LOG_TAG, "Could not start remote MediaSession for volume routing", err)
            stopRemoteMediaSession()
        }
    }

    private fun stopRemoteMediaSession() {
        val session = mediaSession ?: return
        mediaSession = null
        runCatching { session.isActive = false }
        runCatching { session.release() }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun registerVolumeReceiver() {
        if (isVolumeReceiverRegistered) return
        val filter = IntentFilter(ACTION_VOLUME_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(volumeChangedReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(volumeChangedReceiver, filter)
        }
        isVolumeReceiverRegistered = true
    }

    private fun unregisterVolumeReceiver() {
        if (!isVolumeReceiverRegistered) return
        runCatching { context.unregisterReceiver(volumeChangedReceiver) }
        isVolumeReceiverRegistered = false
    }

    companion object {
        private const val LOG_TAG = "ShakeToWake"
        private const val SESSION_TAG = "ShakeToWakeVolume"

        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private const val EXTRA_VOLUME_STREAM_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
        private const val EXTRA_VOLUME_STREAM_PREV_VALUE =
            "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE"

        private val WATCHED_STREAMS = intArrayOf(
            AudioManager.STREAM_MUSIC,
            AudioManager.STREAM_RING,
            AudioManager.STREAM_NOTIFICATION,
            AudioManager.STREAM_ALARM
        )

        private const val SILENT_SAMPLE_RATE_HZ = 8_000
        private const val SILENT_FRAMES = 80
        private const val REMOTE_MAX_VOLUME = 100
        private const val REMOTE_MID_VOLUME = 50
        private const val REMOTE_DEDUPE_MS = 150L
    }
}
