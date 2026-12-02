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

        // 1. Nyalakan layar & CPU seketika
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            @Suppress("DEPRECATION")
            val wakeLock = pm?.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    PowerManager.ON_AFTER_RELEASE,
                "sholatblok:receiver_wake",
            )
            wakeLock?.acquire(20_000L)
        } catch (e: Exception) {
            AdhanAlarmScheduler.appendDebugLog(context, "wl_err:${e.javaClass.simpleName}")
        }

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

        // 2. Putar audio seketika melalui AdhanMediaEngine tanpa menunggu Service IPC
        val audioStatus = AdhanMediaEngine.start(
            context = context.applicationContext,
            alarmId = alarmId,
            prayerKey = prayerKey,
            onStopped = { AdhanAlarmService.stopAlarm(context.applicationContext) },
        )
        AdhanAlarmScheduler.appendDebugLog(context, "rx_audio:$audioStatus")

        // 3. Post notifikasi Full-Screen Intent sinkron agar SystemUI segera membangunkan layar kunci
        try {
            val notification = AdhanAlarmScheduler.buildAlarmNotification(
                context = context,
                alarmId = alarmId,
                prayerName = prayerName,
                popupIntent = popupIntent,
            )
            nm.notify(alarmId, notification)
            AdhanAlarmScheduler.appendDebugLog(context, "rx_notif_ok")
        } catch (e: Exception) {
            AdhanAlarmScheduler.appendDebugLog(context, "rx_notif_err:${e.javaClass.simpleName}")
        }

        // 4. Jalankan Foreground Service (systemExempted) agar CPU & audio terlindungi selama adzan berlangsung
        try {
            AdhanAlarmService.startAlarm(
                context = context,
                alarmId = alarmId,
                prayerKey = prayerKey,
                prayerName = prayerName,
                prayerTimeStr = prayerTimeStr,
            )
        } catch (e: Exception) {
            AdhanAlarmScheduler.appendDebugLog(context, "rx_fgs_err:${e.javaClass.simpleName}")
        }

        // 5. Coba luncurkan Activity pop-up secara langsung juga
        try {
            context.startActivity(popupIntent, AdhanAlarmScheduler.backgroundLaunchOptionsBundle())
            AdhanAlarmScheduler.appendDebugLog(context, "rx_act_ok")
        } catch (e: Exception) {
            AdhanAlarmScheduler.appendDebugLog(context, "rx_act_err:${e.javaClass.simpleName}")
        }
    }
}
