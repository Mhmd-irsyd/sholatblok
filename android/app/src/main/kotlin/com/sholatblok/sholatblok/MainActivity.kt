package com.sholatblok.sholatblok

import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {
    private val CHANNEL = "com.sholatblok/alarm_helper"
    private var methodChannel: MethodChannel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = AudioManager.STREAM_MUSIC
    }

    override fun onResume() {
        super.onResume()
        volumeControlStream = AudioManager.STREAM_MUSIC
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        methodChannel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL)
        methodChannel?.setMethodCallHandler { call, result ->
            when (call.method) {
                "getInitialAdhanPayload" -> {
                    result.success(null)
                }
                "scheduleNativeAlarm" -> {
                    val id = call.argument<Int>("id") ?: 0
                    val triggerAtMillis = call.argument<Long>("triggerAtMillis") ?: 0L
                    val prayerKey = call.argument<String>("prayerKey") ?: "dhuhr"
                    val prayerName = call.argument<String>("prayerName") ?: "Waktu Sholat"
                    val prayerTimeStr = call.argument<String>("prayerTimeStr") ?: ""

                    AdhanAlarmScheduler.scheduleAlarm(
                        context = applicationContext,
                        id = id,
                        triggerAtMillis = triggerAtMillis,
                        prayerKey = prayerKey,
                        prayerName = prayerName,
                        prayerTimeStr = prayerTimeStr,
                    )
                    result.success(true)
                }
                "cancelNativeAlarm" -> {
                    val id = call.argument<Int>("id") ?: 0
                    AdhanAlarmScheduler.cancelAlarm(applicationContext, id)
                    result.success(true)
                }
                "syncAudioSettings" -> {
                    @Suppress("UNCHECKED_CAST")
                    val modes = call.argument<Map<String, String>>("modes") ?: emptyMap()
                    @Suppress("UNCHECKED_CAST")
                    val customPaths = call.argument<Map<String, String>>("customPaths") ?: emptyMap()
                    val durationSeconds = call.argument<Int>("durationSeconds") ?: 0

                    AdhanAlarmScheduler.syncAudioSettings(
                        context = applicationContext,
                        modes = modes,
                        customPaths = customPaths,
                        durationSeconds = durationSeconds,
                    )
                    result.success(true)
                }
                "triggerNativeAdhanNow" -> {
                    val prayerKey = call.argument<String>("prayerKey") ?: "dhuhr"
                    val prayerName = call.argument<String>("prayerName") ?: "Dzuhur"
                    val prayerTimeStr = call.argument<String>("prayerTimeStr") ?: "Sekarang"
                    val alarmId = call.argument<Int>("alarmId") ?: 777

                    AdhanAlarmService.startAlarm(
                        context = applicationContext,
                        alarmId = alarmId,
                        prayerKey = prayerKey,
                        prayerName = prayerName,
                        prayerTimeStr = prayerTimeStr,
                    )
                    result.success(true)
                }
                "stopNativeAdhan" -> {
                    AdhanAlarmService.stopAlarm(applicationContext)
                    result.success(true)
                }
                "checkAlarmPermissions" -> {
                    result.success(checkAlarmPermissions())
                }
                "openXiaomiPermissions" -> {
                    openXiaomiPermissions()
                    result.success(true)
                }
                "openAutostartSettings" -> {
                    openAutostartSettings()
                    result.success(true)
                }
                "openBatteryOptimizationSettings" -> {
                    openBatteryOptimizationSettings()
                    result.success(true)
                }
                "openFullScreenIntentSettings" -> {
                    openFullScreenIntentSettings()
                    result.success(true)
                }
                "openAppNotificationSettings" -> {
                    openAppNotificationSettings()
                    result.success(true)
                }
                "openExactAlarmSettings" -> {
                    openExactAlarmSettings()
                    result.success(true)
                }
                "openOverlaySettings" -> {
                    openOverlaySettings()
                    result.success(true)
                }
                "openAppDetailsSettings" -> {
                    openAppDetailsSettings()
                    result.success(true)
                }
                else -> result.notImplemented()
            }
        }
    }

    private fun checkAlarmPermissions(): Map<String, Any?> {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager

        val notificationsEnabled = NotificationManagerCompat.from(this).areNotificationsEnabled()
        val exactAlarmAllowed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.canScheduleExactAlarms()
        } else {
            true
        }
        val fullScreenIntentAllowed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            nm.canUseFullScreenIntent()
        } else {
            true
        }
        val overlayAllowed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(this)
        } else {
            true
        }
        val miuiLockScreenAllowed = checkMiuiOp(10020) // OP_SHOW_WHEN_LOCKED
        val miuiBgStartAllowed = checkMiuiOp(10021) // OP_BACKGROUND_START_ACTIVITY

        return mapOf(
            "notificationsEnabled" to notificationsEnabled,
            "exactAlarmAllowed" to exactAlarmAllowed,
            "fullScreenIntentAllowed" to fullScreenIntentAllowed,
            "overlayAllowed" to overlayAllowed,
            "miuiLockScreenAllowed" to miuiLockScreenAllowed,
            "miuiBgStartAllowed" to miuiBgStartAllowed,
            "isXiaomi" to Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true),
            "lastDebugLog" to AdhanAlarmScheduler.getLastDebugLog(applicationContext),
        )
    }

    private fun checkMiuiOp(opCode: Int): Boolean? {
        if (!Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)) return null
        return try {
            val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val method = AppOpsManager::class.java.getMethod(
                "checkOpNoThrow",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                String::class.java,
            )
            val result = method.invoke(appOps, opCode, Process.myUid(), packageName) as Int
            result == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            null
        }
    }

    private fun openXiaomiPermissions() {
        try {
            val intent = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
                putExtra("extra_pkgname", packageName)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                val intent = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                    putExtra("extra_pkgname", packageName)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(intent)
            } catch (_: Exception) {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", packageName, null)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(intent)
            }
        }
    }

    private fun openAutostartSettings() {
        val intents = listOf(
            Intent().setComponent(android.content.ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
            Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT),
            Intent().setComponent(android.content.ComponentName("com.miui.securitycenter", "com.miui.powercenter.PowerSettings")),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
            },
        )
        for (intent in intents) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                return
            } catch (_: Exception) {}
        }
    }

    private fun openBatteryOptimizationSettings() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(intent)
                return
            }
        } catch (_: Exception) {}
        try {
            val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(intent)
        } catch (_: Exception) {
            openXiaomiPermissions()
        }
    }

    private fun openFullScreenIntentSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                    data = Uri.fromParts("package", packageName, null)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(intent)
                return
            } catch (_: Exception) {}
        }
        openXiaomiPermissions()
    }

    private fun openAppNotificationSettings() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(intent)
                return
            }
        } catch (_: Exception) {}
        openXiaomiPermissions()
    }

    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.fromParts("package", packageName, null)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(intent)
                return
            } catch (_: Exception) {}
        }
        openXiaomiPermissions()
    }

    private fun openOverlaySettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                    data = Uri.parse("package:$packageName")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(intent)
                return
            } catch (_: Exception) {}
        }
        openXiaomiPermissions()
    }

    private fun openAppDetailsSettings() {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(intent)
        } catch (_: Exception) {
            openXiaomiPermissions()
        }
    }
}
