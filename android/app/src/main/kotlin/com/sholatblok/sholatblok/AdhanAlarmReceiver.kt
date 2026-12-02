package com.sholatblok.sholatblok

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager

class AdhanAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // 1. Jika sinyal berasal dari Boot / Restart / Update Aplikasi:
        // Jadwalkan ulang seluruh sisa alarm 7 hari langsung di background tanpa perlu membuka UI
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

        // Nyalakan layar & CPU seketika agar eksekusi ForegroundService tidak tertunda
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            @Suppress("DEPRECATION")
            val wakeLock = pm?.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    PowerManager.ON_AFTER_RELEASE,
                "sholatblok:receiver_wake",
            )
            wakeLock?.acquire(15_000L)
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // Jalankan AdhanAlarmService (memutar audio adzan + membangunkan lockscreen FullScreenIntent)
        try {
            AdhanAlarmService.startAlarm(
                context = context,
                alarmId = alarmId,
                prayerKey = prayerKey,
                prayerName = prayerName,
                prayerTimeStr = prayerTimeStr,
            )
        } catch (e: Exception) {
            e.printStackTrace()
            // Fallback terakhir apabila sistem memblokir startForegroundService
            try {
                val popupIntent = Intent(context, AdhanPopupActivity::class.java).apply {
                    action = "com.sholatblok.ADHAN_POPUP"
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra("alarm_id", alarmId)
                    putExtra("adhan_prayer_key", prayerKey)
                    putExtra("prayer_name", prayerName)
                    putExtra("prayer_time_str", prayerTimeStr)
                }
                context.startActivity(popupIntent, AdhanAlarmScheduler.backgroundLaunchOptionsBundle())
            } catch (_: Exception) {}
        }
    }
}
