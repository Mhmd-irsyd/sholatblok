package com.sholatblok.sholatblok

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.io.File

class AdhanAlarmService : Service() {

    companion object {
        const val ACTION_START_ADHAN = "com.sholatblok.ACTION_START_ADHAN"
        const val ACTION_STOP_ADHAN = "com.sholatblok.ACTION_STOP_ADHAN"
        const val ACTION_ADHAN_FINISHED = "com.sholatblok.ACTION_ADHAN_FINISHED"
        private const val CHANNEL_ID = "sholatblok_adhan_popup_v4"

        @Volatile
        var isPlayingNow: Boolean = false
            private set

        fun startAlarm(
            context: Context,
            alarmId: Int,
            prayerKey: String,
            prayerName: String,
            prayerTimeStr: String = "",
        ) {
            val intent = Intent(context, AdhanAlarmService::class.java).apply {
                action = ACTION_START_ADHAN
                putExtra("alarm_id", alarmId)
                putExtra("adhan_prayer_key", prayerKey)
                putExtra("prayer_name", prayerName)
                putExtra("prayer_time_str", prayerTimeStr)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopAlarm(context: Context) {
            if (!isPlayingNow) {
                context.sendBroadcast(
                    Intent(ACTION_ADHAN_FINISHED).setPackage(context.packageName),
                )
            }
            val intent = Intent(context, AdhanAlarmService::class.java).apply {
                action = ACTION_STOP_ADHAN
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
                try {
                    context.stopService(Intent(context, AdhanAlarmService::class.java))
                } catch (_: Exception) {}
            }
        }
    }

    private var mediaPlayer: MediaPlayer? = null
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var screenWakeLock: PowerManager.WakeLock? = null
    private var vibrator: Vibrator? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private val handler = Handler(Looper.getMainLooper())
    private var autoStopRunnable: Runnable? = null

    private var lastTriggerId: Int = -1
    private var lastTriggerTimeMs: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_ADHAN) {
            stopAdhanAndSelf()
            return START_NOT_STICKY
        }

        val alarmId = (intent?.getIntExtra("alarm_id", 777) ?: 777).let { if (it > 0) it else 777 }
        val prayerKey = intent?.getStringExtra("adhan_prayer_key") ?: "dhuhr"
        val prayerName = intent?.getStringExtra("prayer_name") ?: "Waktu Sholat"
        val prayerTimeStr = intent?.getStringExtra("prayer_time_str") ?: ""

        val now = System.currentTimeMillis()
        if (isPlayingNow && lastTriggerId == alarmId && (now - lastTriggerTimeMs) < 3000L) {
            // Pastikan foreground tetap terpasang apabila dipanggil ulang dalam < 3 detik
            return START_NOT_STICKY
        }
        lastTriggerId = alarmId
        lastTriggerTimeMs = now

        val config = AdhanAlarmScheduler.getAudioConfig(this, prayerKey)
        val options = AdhanAlarmScheduler.backgroundLaunchOptionsBundle()

        val popupIntent = Intent(this, AdhanPopupActivity::class.java).apply {
            action = "com.sholatblok.ADHAN_POPUP"
            this.flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("alarm_id", alarmId)
            putExtra("adhan_prayer_key", prayerKey)
            putExtra("prayer_name", prayerName)
            putExtra("prayer_time_str", prayerTimeStr)
            putExtra("duration_seconds", config.durationSeconds)
            putExtra("audio_mode", config.mode)
        }

        val fullScreenPendingIntent = PendingIntent.getActivity(
            this,
            alarmId,
            popupIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            options,
        )

        ensureSilentAlarmChannel()

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Waktunya Sholat $prayerName")
            .setContentText("Adzan sedang berkumandang")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setSilent(true)
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .setContentIntent(fullScreenPendingIntent)
            .build()

        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        ServiceCompat.startForeground(this, alarmId, notification, serviceType)

        // Nyalakan CPU & Layar fisik segera
        acquireWakeLocks()

        // Luncurkan pop-up secara langsung juga (untuk kondisi layar menyala maupun bypass OEM)
        try {
            startActivity(popupIntent, options)
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // Hentikan pemutar sebelumnya bila ada, lalu mulai audio/getar baru
        releasePlaybackOnly()
        isPlayingNow = true
        startConfiguredFeedback(config)

        return START_NOT_STICKY
    }

    private fun ensureSilentAlarmChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Layar Alarm Sholat",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "Menampilkan layar penuh adzan saat waktu sholat tiba"
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setBypassDnd(true)
                    enableLights(true)
                    enableVibration(false)
                    setSound(null, null)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun acquireWakeLocks() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return

            if (cpuWakeLock == null) {
                cpuWakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "sholatblok:adhan_service_cpu",
                ).apply { setReferenceCounted(false) }
            }
            cpuWakeLock?.acquire(10 * 60 * 1000L)

            if (screenWakeLock == null) {
                @Suppress("DEPRECATION")
                screenWakeLock = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                        PowerManager.ACQUIRE_CAUSES_WAKEUP or
                        PowerManager.ON_AFTER_RELEASE,
                    "sholatblok:adhan_service_screen",
                ).apply { setReferenceCounted(false) }
            }
            screenWakeLock?.acquire(20_000L)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun startConfiguredFeedback(config: AdhanAudioConfig) {
        when (config.mode) {
            "silent" -> {
                val ms = if (config.durationSeconds > 0) config.durationSeconds * 1000L else 30_000L
                scheduleAutoStop(ms)
            }
            "vibrate" -> {
                startVibration()
                val ms = if (config.durationSeconds > 0) config.durationSeconds * 1000L else 30_000L
                scheduleAutoStop(ms)
            }
            else -> {
                startMediaPlayback(config)
            }
        }
    }

    private fun startMediaPlayback(config: AdhanAudioConfig) {
        requestMediaAudioFocus()

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        val player = MediaPlayer()
        mediaPlayer = player
        try {
            player.setAudioAttributes(attrs)
            player.setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)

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
                val afd = resources.openRawResourceFd(R.raw.azan_default)
                player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
            }

            player.setVolume(1.0f, 1.0f)
            player.setOnCompletionListener {
                stopAdhanAndSelf()
            }
            player.setOnErrorListener { _, _, _ ->
                stopAdhanAndSelf()
                true
            }
            player.prepare()
            player.start()

            if (config.durationSeconds > 0) {
                scheduleAutoStop(config.durationSeconds * 1000L)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            stopAdhanAndSelf()
        }
    }

    private fun requestMediaAudioFocus() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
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

    private fun abandonMediaAudioFocus() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
        } catch (_: Exception) {}
    }

    private fun startVibration() {
        try {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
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

    private fun scheduleAutoStop(delayMs: Long) {
        autoStopRunnable?.let { handler.removeCallbacks(it) }
        val runnable = Runnable { stopAdhanAndSelf() }
        autoStopRunnable = runnable
        handler.postDelayed(runnable, delayMs)
    }

    private fun releasePlaybackOnly() {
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

        abandonMediaAudioFocus()
    }

    private fun releaseWakeLocks() {
        try {
            if (screenWakeLock?.isHeld == true) screenWakeLock?.release()
        } catch (_: Exception) {}
        screenWakeLock = null

        try {
            if (cpuWakeLock?.isHeld == true) cpuWakeLock?.release()
        } catch (_: Exception) {}
        cpuWakeLock = null
    }

    private fun stopAdhanAndSelf() {
        isPlayingNow = false
        releasePlaybackOnly()
        releaseWakeLocks()

        sendBroadcast(Intent(ACTION_ADHAN_FINISHED).setPackage(packageName))
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        isPlayingNow = false
        releasePlaybackOnly()
        releaseWakeLocks()
        super.onDestroy()
    }
}
