package com.sholatblok.sholatblok

import android.app.ActivityOptions
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject

data class AdhanAudioConfig(
    val mode: String,
    val customPath: String?,
    val durationSeconds: Int,
)

object AdhanAlarmScheduler {
    private const val NATIVE_PREFS = "sholatblok_native_prefs"
    private const val FLUTTER_PREFS = "FlutterSharedPreferences"
    private const val KEY_ALARMS_JSON = "scheduled_alarms_json"
    private const val KEY_DURATION = "adhan_duration_seconds"
    private const val KEY_DEBUG_LOG = "last_alarm_debug_log"
    const val POPUP_CHANNEL_ID = "sholatblok_adhan_popup_v5"

    fun scheduleAlarm(
        context: Context,
        id: Int,
        triggerAtMillis: Long,
        prayerKey: String,
        prayerName: String,
        prayerTimeStr: String = "",
        persist: Boolean = true,
    ) {
        if (triggerAtMillis <= System.currentTimeMillis()) return

        try {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

            // Intent yang dijalankan oleh AlarmManager.setAlarmClock -> WAJIB BroadcastReceiver
            // agar mendapat pengecualian Doze & izin startForegroundService di Android 14/15/16
            val receiverIntent = Intent(context, AdhanAlarmReceiver::class.java).apply {
                action = "com.sholatblok.ACTION_FIRE_ADHAN"
                putExtra("adhan_prayer_key", prayerKey)
                putExtra("prayer_name", prayerName)
                putExtra("prayer_time_str", prayerTimeStr)
                putExtra("alarm_id", id)
            }

            val receiverPendingIntent = PendingIntent.getBroadcast(
                context,
                id,
                receiverIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            // ShowIntent untuk ikon jam sistem Android (ketika user mengetuk ikon alarm)
            val showIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val showPendingIntent = PendingIntent.getActivity(
                context,
                id + 1000,
                showIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val alarmClockInfo = AlarmManager.AlarmClockInfo(triggerAtMillis, showPendingIntent)
            alarmManager.setAlarmClock(alarmClockInfo, receiverPendingIntent)

            if (persist) {
                saveScheduledAlarmEntry(context, id, triggerAtMillis, prayerKey, prayerName, prayerTimeStr)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun cancelAlarm(context: Context, id: Int) {
        try {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val receiverIntent = Intent(context, AdhanAlarmReceiver::class.java).apply {
                action = "com.sholatblok.ACTION_FIRE_ADHAN"
            }
            val receiverPendingIntent = PendingIntent.getBroadcast(
                context,
                id,
                receiverIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            alarmManager.cancel(receiverPendingIntent)

            // Bersihkan juga kompatibilitas ID lama (+500 & MainActivity PendingIntent lama)
            val oldReceiverPendingIntent = PendingIntent.getBroadcast(
                context,
                id + 500,
                Intent(context, AdhanAlarmReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            alarmManager.cancel(oldReceiverPendingIntent)

            val oldActivityPendingIntent = PendingIntent.getActivity(
                context,
                id,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            alarmManager.cancel(oldActivityPendingIntent)

            removeScheduledAlarmEntry(context, id)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun clearAllScheduledAlarms(context: Context) {
        val prefs = context.getSharedPreferences(NATIVE_PREFS, Context.MODE_PRIVATE)
        prefs.edit().remove(KEY_ALARMS_JSON).apply()
    }

    fun rescheduleSavedAlarmsAfterBoot(context: Context) {
        val prefs = context.getSharedPreferences(NATIVE_PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ALARMS_JSON, null) ?: return
        val now = System.currentTimeMillis()
        try {
            val arr = JSONArray(raw)
            val kept = JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val triggerAt = obj.optLong("triggerAtMillis", 0L)
                if (triggerAt > now) {
                    val id = obj.getInt("id")
                    val prayerKey = obj.optString("prayerKey", "dhuhr")
                    val prayerName = obj.optString("prayerName", "Waktu Sholat")
                    val prayerTimeStr = obj.optString("prayerTimeStr", "")
                    scheduleAlarm(
                        context = context,
                        id = id,
                        triggerAtMillis = triggerAt,
                        prayerKey = prayerKey,
                        prayerName = prayerName,
                        prayerTimeStr = prayerTimeStr,
                        persist = false,
                    )
                    kept.put(obj)
                }
            }
            prefs.edit().putString(KEY_ALARMS_JSON, kept.toString()).apply()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun syncAudioSettings(
        context: Context,
        modes: Map<String, String>,
        customPaths: Map<String, String>,
        durationSeconds: Int,
    ) {
        val editor = context.getSharedPreferences(NATIVE_PREFS, Context.MODE_PRIVATE).edit()
        editor.putInt(KEY_DURATION, durationSeconds)
        for ((key, mode) in modes) {
            editor.putString("mode_$key", mode)
        }
        for ((key, path) in customPaths) {
            editor.putString("custom_path_$key", path)
        }
        editor.apply()
    }

    fun getAudioConfig(context: Context, prayerKey: String): AdhanAudioConfig {
        val nativePrefs = context.getSharedPreferences(NATIVE_PREFS, Context.MODE_PRIVATE)
        val flutterPrefs = context.getSharedPreferences(FLUTTER_PREFS, Context.MODE_PRIVATE)

        val mode = nativePrefs.getString("mode_$prayerKey", null)
            ?: flutterPrefs.getString("flutter.audio_pref_${prayerKey}_mode", null)
            ?: "default"

        val customPath = nativePrefs.getString("custom_path_$prayerKey", null)
            ?: flutterPrefs.getString("flutter.audio_pref_${prayerKey}_custom_path", null)

        val duration = if (nativePrefs.contains(KEY_DURATION)) {
            nativePrefs.getInt(KEY_DURATION, 0)
        } else {
            when (val raw = flutterPrefs.all["flutter.adhan_duration_seconds"]) {
                is Number -> raw.toInt()
                is String -> raw.toIntOrNull() ?: 0
                else -> 0
            }
        }

        return AdhanAudioConfig(mode = mode, customPath = customPath, durationSeconds = duration)
    }

    fun backgroundLaunchOptionsBundle(): android.os.Bundle? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ActivityOptions.makeBasic().apply {
                pendingIntentBackgroundActivityStartMode =
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            }.toBundle()
        } else {
            null
        }
    }

    fun buildPopupIntent(
        context: Context,
        alarmId: Int,
        prayerKey: String,
        prayerName: String,
        prayerTimeStr: String,
        durationSeconds: Int,
        audioMode: String,
    ): Intent {
        return Intent(context, AdhanPopupActivity::class.java).apply {
            action = "com.sholatblok.ADHAN_POPUP"
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("alarm_id", alarmId)
            putExtra("adhan_prayer_key", prayerKey)
            putExtra("prayer_name", prayerName)
            putExtra("prayer_time_str", prayerTimeStr)
            putExtra("duration_seconds", durationSeconds)
            putExtra("audio_mode", audioMode)
        }
    }

    fun ensurePopupChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(POPUP_CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    POPUP_CHANNEL_ID,
                    "Layar Penuh Alarm Adzan",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "Membangunkan layar kunci saat waktu sholat tiba"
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

    fun buildAlarmNotification(
        context: Context,
        alarmId: Int,
        prayerName: String,
        popupIntent: Intent,
    ): Notification {
        ensurePopupChannel(context)
        val fullScreenPendingIntent = PendingIntent.getActivity(
            context,
            alarmId,
            popupIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            backgroundLaunchOptionsBundle(),
        )
        return NotificationCompat.Builder(context, POPUP_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Waktunya Sholat $prayerName")
            .setContentText("Adzan sedang berkumandang")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .setContentIntent(fullScreenPendingIntent)
            .build()
    }

    fun appendDebugLog(context: Context, message: String) {
        val prefs = context.getSharedPreferences(NATIVE_PREFS, Context.MODE_PRIVATE)
        val prev = prefs.getString(KEY_DEBUG_LOG, "") ?: ""
        val combined = if (prev.isBlank()) message else "$prev | $message"
        val trimmed = if (combined.length > 400) combined.takeLast(400) else combined
        prefs.edit().putString(KEY_DEBUG_LOG, trimmed).apply()
    }

    fun clearDebugLog(context: Context) {
        context.getSharedPreferences(NATIVE_PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_DEBUG_LOG)
            .apply()
    }

    fun getLastDebugLog(context: Context): String {
        return context.getSharedPreferences(NATIVE_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_DEBUG_LOG, "") ?: ""
    }

    private fun saveScheduledAlarmEntry(
        context: Context,
        id: Int,
        triggerAtMillis: Long,
        prayerKey: String,
        prayerName: String,
        prayerTimeStr: String,
    ) {
        if (id == 777 || id >= 900) return // Jangan simpan test/snooze ke daftar boot
        val prefs = context.getSharedPreferences(NATIVE_PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ALARMS_JSON, null)
        val arr = if (raw != null) {
            try {
                JSONArray(raw)
            } catch (_: Exception) {
                JSONArray()
            }
        } else {
            JSONArray()
        }

        val updated = JSONArray()
        val now = System.currentTimeMillis()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val existingId = obj.optInt("id", -1)
            val existingTrigger = obj.optLong("triggerAtMillis", 0L)
            if (existingId != id && existingTrigger > now) {
                updated.put(obj)
            }
        }

        val newEntry = JSONObject().apply {
            put("id", id)
            put("triggerAtMillis", triggerAtMillis)
            put("prayerKey", prayerKey)
            put("prayerName", prayerName)
            put("prayerTimeStr", prayerTimeStr)
        }
        updated.put(newEntry)
        prefs.edit().putString(KEY_ALARMS_JSON, updated.toString()).apply()
    }

    private fun removeScheduledAlarmEntry(context: Context, id: Int) {
        val prefs = context.getSharedPreferences(NATIVE_PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ALARMS_JSON, null) ?: return
        try {
            val arr = JSONArray(raw)
            val updated = JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optInt("id", -1) != id) {
                    updated.put(obj)
                }
            }
            prefs.edit().putString(KEY_ALARMS_JSON, updated.toString()).apply()
        } catch (_: Exception) {}
    }
}
