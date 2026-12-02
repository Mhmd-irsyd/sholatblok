package com.sholatblok.sholatblok

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

class AdhanAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            intent.action == "android.intent.action.QUICKBOOT_POWERON" ||
            intent.action == "com.htc.intent.action.QUICKBOOT_POWERON"
        ) {
            AdhanAlarmScheduler.rescheduleSavedAlarmsAfterBoot(context)
            return
        }

        val prayerKey = intent.getStringExtra("adhan_prayer_key") ?: "dhuhr"
        val prayerName = intent.getStringExtra("prayer_name") ?: "Waktu Sholat"
        val prayerTimeStr = intent.getStringExtra("prayer_time_str") ?: ""
        val alarmId = intent.getIntExtra("alarm_id", 777).let { if (it > 0) it else 777 }

        AdhanAlarmScheduler.clearDebugLog(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val fsPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            nm.canUseFullScreenIntent()
        } else {
            true
        }
        val ovPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(context)
        } else {
            true
        }
        AdhanAlarmScheduler.appendDebugLog(context, "rx_ok(fs=$fsPerm,ov=$ovPerm)")

        // PENTING: Gunakan HANYA PARTIAL_WAKE_LOCK (CPU saja, JANGAN nyalakan layar dulu di sini!)
        // Jika layar sudah keburu menyala sebelum setFullScreenIntent dikirim, Android akan
        // menganggap layar sedang aktif dan MENAHAN fullScreenIntent agar tidak pop-up!
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val cpuLock = pm?.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "sholatblok:receiver_cpu",
            )
            cpuLock?.acquire(15_000L)
        } catch (e: Exception) {
            AdhanAlarmScheduler.appendDebugLog(context, "wl_err:${e.javaClass.simpleName}")
        }

        // Jalankan ForegroundService secara tunggal agar startForeground + fullScreenIntent
        // dieksekusi sekali secara atomik saat layar masih dalam kondisi mati/terkunci.
        try {
            AdhanAlarmService.startAlarm(
                context = context,
                alarmId = alarmId,
                prayerKey = prayerKey,
                prayerName = prayerName,
                prayerTimeStr = prayerTimeStr,
            )
            AdhanAlarmScheduler.appendDebugLog(context, "rx_svc_sent")
        } catch (e: Exception) {
            AdhanAlarmScheduler.appendDebugLog(context, "rx_svc_err:${e.javaClass.simpleName}")
            // Fallback darurat hanya jika startForegroundService ditolak OS
            val config = AdhanAlarmScheduler.getAudioConfig(context, prayerKey)
            val popupIntent = AdhanAlarmScheduler.buildPopupIntent(
                context = context,
                alarmId = alarmId,
                prayerKey = prayerKey,
                prayerName = prayerName,
                prayerTimeStr = prayerTimeStr,
                durationSeconds = config.durationSeconds,
                audioMode = config.mode,
            )
            val audioStatus = AdhanMediaEngine.start(
                context = context.applicationContext,
                alarmId = alarmId,
                prayerKey = prayerKey,
            )
            AdhanAlarmScheduler.appendDebugLog(context, "rx_fb_audio:$audioStatus")
            try {
                val notification = AdhanAlarmScheduler.buildAlarmNotification(
                    context = context,
                    alarmId = alarmId,
                    prayerName = prayerName,
                    popupIntent = popupIntent,
                )
                nm.notify(alarmId, notification)
            } catch (_: Exception) {}
            try {
                context.startActivity(popupIntent, AdhanAlarmScheduler.backgroundLaunchOptionsBundle())
            } catch (_: Exception) {}
        }
    }
}
