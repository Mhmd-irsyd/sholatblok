package com.sholatblok.sholatblok

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat

class AdhanAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Cek jika sinyal berasal dari Boot / Restart HP
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            intent.action == "android.intent.action.QUICKBOOT_POWERON") {
            // Bangunkan MainActivity untuk menjadwalkan ulang seluruh alarm sholat 7 hari
            val rescheduleIntent = Intent(context, MainActivity::class.java).apply {
                action = "com.sholatblok.RESCHEDULE_AFTER_BOOT"
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                putExtra("is_boot_reschedule", true)
            }
            try {
                context.startActivity(rescheduleIntent)
            } catch (_: Exception) {}
            return
        }

        val prayerKey = intent.getStringExtra("adhan_prayer_key") ?: "dhuhr"
        val prayerName = intent.getStringExtra("prayer_name") ?: "Waktu Sholat"
        val alarmId = intent.getIntExtra("alarm_id", 777)

        // 1. Nyalakan CPU & Layar secara fisik dengan WakeLock selama 15 detik
        try {
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            @Suppress("DEPRECATION")
            val wakeLock = powerManager?.newWakeLock(
                PowerManager.FULL_WAKE_LOCK or
                PowerManager.ACQUIRE_CAUSES_WAKEUP or
                PowerManager.ON_AFTER_RELEASE,
                "sholatblok:alarm_popup_wake"
            )
            wakeLock?.acquire(15000)
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // 2. Siapkan Launch Intent untuk membuka MainActivity
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            action = "com.sholatblok.ALARM_TRIGGER"
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            putExtra("payload", "adhan:$prayerKey")
            putExtra("adhan_prayer_key", prayerKey)
            putExtra("alarm_id", alarmId)
            putExtra("is_auto_popup", true)
        }

        val options = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ActivityOptions.makeBasic().apply {
                pendingIntentBackgroundActivityStartMode = ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            }.toBundle()
        } else {
            null
        }

        val fullScreenPendingIntent = PendingIntent.getActivity(
            context,
            alarmId,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            options
        )

        // 3. Buat NotificationChannel Prioritas Tertinggi untuk Full-Screen Intent Layar Kunci
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "sholatblok_adhan_alarm_v3"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Alarm Suara Adzan",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Layar alarm adzan waktu sholat"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setBypassDnd(true)
                enableLights(true)
                enableVibration(true)
                setSound(null, null)
            }
            notificationManager.createNotificationChannel(channel)
        }

        // 4. Picu Full-Screen Intent agar sistem Android & Xiaomi otomatis membangunkan layar kunci & memunculkan MainActivity
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Waktunya Sholat $prayerName")
            .setContentText("Adzan sedang berkumandang")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .setAutoCancel(true)
            .build()

        try {
            notificationManager.notify(alarmId, notification)
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // 5. Coba juga peluncuran langsung untuk perangkat yang sedang dalam keadaan menyala / tidak terkunci
        try {
            context.startActivity(launchIntent, options)
        } catch (_: Exception) {}
    }
}
