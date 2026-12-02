package com.sholatblok.sholatblok

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.io.File

object AdhanMediaEngine {
    @Volatile
    var isPlayingNow: Boolean = false
        private set

    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val handler = Handler(Looper.getMainLooper())
    private var autoStopRunnable: Runnable? = null

    private var lastTriggerId: Int = -1
    private var lastTriggerAtMs: Long = 0L

    @Synchronized
    fun start(
        context: Context,
        alarmId: Int,
        prayerKey: String,
        onStopped: (() -> Unit)? = null,
    ): String {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        if (isPlayingNow && lastTriggerId == alarmId && (now - lastTriggerAtMs) < 3500L) {
            return "already_playing"
        }

        stopPlaybackOnly(appContext)
        lastTriggerId = alarmId
        lastTriggerAtMs = now
        isPlayingNow = true

        val config = AdhanAlarmScheduler.getAudioConfig(appContext, prayerKey)
        acquirePartialWakeLock(appContext)

        return when (config.mode) {
            "silent" -> {
                val ms = if (config.durationSeconds > 0) config.durationSeconds * 1000L else 30_000L
                scheduleAutoStop(appContext, ms, onStopped)
                "silent"
            }
            "vibrate" -> {
                startVibration(appContext)
                val ms = if (config.durationSeconds > 0) config.durationSeconds * 1000L else 30_000L
                scheduleAutoStop(appContext, ms, onStopped)
                "vibrate"
            }
            else -> {
                startMediaPlayback(appContext, config, onStopped)
            }
        }
    }

    @Synchronized
    fun stop(context: Context) {
        val appContext = context.applicationContext
        isPlayingNow = false
        stopPlaybackOnly(appContext)
        releaseWakeLock()
        appContext.sendBroadcast(
            Intent(AdhanAlarmService.ACTION_ADHAN_FINISHED).setPackage(appContext.packageName),
        )
    }

    private fun startMediaPlayback(
        appContext: Context,
        config: AdhanAudioConfig,
        onStopped: (() -> Unit)?,
    ): String {
        requestMediaAudioFocus(appContext)

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        val player = MediaPlayer()
        mediaPlayer = player
        return try {
            player.setAudioAttributes(attrs)
            player.setWakeMode(appContext, PowerManager.PARTIAL_WAKE_LOCK)

            var dataSourceLoaded = false
            if (config.mode == "custom" && !config.customPath.isNullOrBlank()) {
                val file = File(config.customPath)
                if (file.exists() && file.canRead()) {
                    try {
                        player.setDataSource(file.absolutePath)
                        dataSourceLoaded = true
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }

            if (!dataSourceLoaded) {
                val afd = appContext.resources.openRawResourceFd(R.raw.azan_default)
                player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
            }

            player.setVolume(1.0f, 1.0f)
            player.setOnCompletionListener {
                stop(appContext)
                onStopped?.invoke()
            }
            player.setOnErrorListener { _, what, extra ->
                AdhanAlarmScheduler.appendDebugLog(appContext, "mp_error:$what:$extra")
                stop(appContext)
                onStopped?.invoke()
                true
            }
            player.prepare()
            player.start()

            if (config.durationSeconds > 0) {
                scheduleAutoStop(appContext, config.durationSeconds * 1000L, onStopped)
            }
            "playing_${config.mode}"
        } catch (e: Exception) {
            e.printStackTrace()
            stop(appContext)
            onStopped?.invoke()
            "mp_exception:${e.javaClass.simpleName}"
        }
    }

    private fun acquirePartialWakeLock(appContext: Context) {
        try {
            val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            if (wakeLock == null) {
                wakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "sholatblok:adhan_media_cpu",
                ).apply { setReferenceCounted(false) }
            }
            wakeLock?.acquire(10 * 60 * 1000L)
        } catch (_: Exception) {}
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
        wakeLock = null
    }

    private fun requestMediaAudioFocus(appContext: Context) {
        try {
            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build(),
                    )
                    .build()
                audioFocusRequest = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    null,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
                )
            }
        } catch (_: Exception) {}
    }

    private fun abandonMediaAudioFocus(appContext: Context) {
        try {
            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
        } catch (_: Exception) {}
    }

    private fun startVibration(appContext: Context) {
        try {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appContext.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            vibrator = vib
            val pattern = longArrayOf(0L, 800L, 600L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(pattern, 0)
            }
        } catch (_: Exception) {}
    }

    private fun scheduleAutoStop(
        appContext: Context,
        delayMs: Long,
        onStopped: (() -> Unit)?,
    ) {
        autoStopRunnable?.let { handler.removeCallbacks(it) }
        val runnable = Runnable {
            stop(appContext)
            onStopped?.invoke()
        }
        autoStopRunnable = runnable
        handler.postDelayed(runnable, delayMs)
    }

    private fun stopPlaybackOnly(appContext: Context) {
        autoStopRunnable?.let { handler.removeCallbacks(it) }
        autoStopRunnable = null

        try {
            mediaPlayer?.let {
                if (it.isPlaying) it.stop()
                it.reset()
                it.release()
            }
        } catch (_: Exception) {}
        mediaPlayer = null

        try {
            vibrator?.cancel()
        } catch (_: Exception) {}
        vibrator = null

        abandonMediaAudioFocus(appContext)
    }
}
