package com.sholatblok.sholatblok

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.ServiceCompat

class AdhanAlarmService : Service() {

    companion object {
        const val ACTION_START_ADHAN = "com.sholatblok.ACTION_START_ADHAN"
        const val ACTION_STOP_ADHAN = "com.sholatblok.ACTION_STOP_ADHAN"
        const val ACTION_ADHAN_FINISHED = "com.sholatblok.ACTION_ADHAN_FINISHED"

        @Volatile
        var currentNotificationId: Int = 777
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
            val appContext = context.applicationContext
            AdhanMediaEngine.stop(appContext)
            try {
                val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.cancel(currentNotificationId)
                nm?.cancel(777)
            } catch (_: Exception) {}

            val intent = Intent(appContext, AdhanAlarmService::class.java).apply {
                action = ACTION_STOP_ADHAN
            }
            try {
                appContext.stopService(intent)
            } catch (_: Exception) {}
        }
    }

    private var screenWakeLock: PowerManager.WakeLock? = null
    private val handler = Handler(Looper.getMainLooper())
    private var delayedWakeRunnable: Runnable? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_ADHAN) {
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        val alarmId = (intent?.getIntExtra("alarm_id", 777) ?: 777).let { if (it > 0) it else 777 }
        currentNotificationId = alarmId
        val prayerKey = intent?.getStringExtra("adhan_prayer_key") ?: "dhuhr"
        val prayerName = intent?.getStringExtra("prayer_name") ?: "Waktu Sholat"
        val prayerTimeStr = intent?.getStringExtra("prayer_time_str") ?: ""

        try {
            val config = AdhanAlarmScheduler.getAudioConfig(this, prayerKey)
            val popupIntent = AdhanAlarmScheduler.buildPopupIntent(
                context = this,
                alarmId = alarmId,
                prayerKey = prayerKey,
                prayerName = prayerName,
                prayerTimeStr = prayerTimeStr,
                durationSeconds = config.durationSeconds,
                audioMode = config.mode,
            )
            val notification = AdhanAlarmScheduler.buildAlarmNotification(
                context = this,
                alarmId = alarmId,
                prayerName = prayerName,
                popupIntent = popupIntent,
            )

            // 1. Promosikan ke ForegroundService (mediaPlayback diizinkan oleh setAlarmClock)
            // dengan FullScreenIntent saat layar masih mati agar SystemUI memunculkan pop-up.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    alarmId,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(alarmId, notification)
            }
            AdhanAlarmScheduler.appendDebugLog(this, "fgs_ok")

            // 2. Putar audio adzan segera
            val audioStatus = AdhanMediaEngine.start(
                context = applicationContext,
                alarmId = alarmId,
                prayerKey = prayerKey,
                onStopped = { stopSelfCleanly() },
            )
            AdhanAlarmScheduler.appendDebugLog(this, "svc_audio:$audioStatus")

            // 3. Luncurkan Activity pop-up (aktif langsung saat layar menyala / diizinkan OEM)
            try {
                startActivity(popupIntent)
                AdhanAlarmScheduler.appendDebugLog(this, "svc_act_ok")
            } catch (e: Exception) {
                AdhanAlarmScheduler.appendDebugLog(this, "svc_act_err:${e.javaClass.simpleName}")
            }

            // 4. Cadangan nyalakan layar setelah 350ms apabila layar masih gelap
            delayedWakeRunnable?.let { handler.removeCallbacks(it) }
            val wakeTask = Runnable { acquireScreenWakeLock() }
            delayedWakeRunnable = wakeTask
            handler.postDelayed(wakeTask, 350L)
        } catch (e: Exception) {
            AdhanAlarmScheduler.appendDebugLog(this, "svc_fatal:${e.javaClass.simpleName}:${e.message}")
            e.printStackTrace()
        }

        return START_NOT_STICKY
    }

    private fun acquireScreenWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            if (pm.isInteractive) return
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
        } catch (_: Exception) {}
    }

    private fun releaseScreenWakeLock() {
        delayedWakeRunnable?.let { handler.removeCallbacks(it) }
        delayedWakeRunnable = null
        try {
            if (screenWakeLock?.isHeld == true) screenWakeLock?.release()
        } catch (_: Exception) {}
        screenWakeLock = null
    }

    private fun stopSelfCleanly() {
        releaseScreenWakeLock()
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {}
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(currentNotificationId)
        } catch (_: Exception) {}
        stopSelf()
    }

    override fun onDestroy() {
        releaseScreenWakeLock()
        super.onDestroy()
    }
}
