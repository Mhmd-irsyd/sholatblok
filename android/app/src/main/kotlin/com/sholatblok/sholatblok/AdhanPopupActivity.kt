package com.sholatblok.sholatblok

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class AdhanPopupActivity : Activity() {

    private var prayerKey: String = "dhuhr"
    private var prayerName: String = "Dzuhur"
    private var prayerTimeStr: String = ""
    private var remainingSeconds: Int = 0
    private var alarmId: Int = 777

    private val handler = Handler(Looper.getMainLooper())
    private var countdownText: TextView? = null
    private var pulseAnimator: ObjectAnimator? = null

    private var createdAtMs: Long = 0L
    private var resumedWhileInteractive: Boolean = false
    private var hasStoppedByAction: Boolean = false
    private var receiverRegistered: Boolean = false

    private val finishedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!isFinishing) {
                hasStoppedByAction = true
                finishAndRemoveTaskSafe()
            }
        }
    }

    private val countdownRunnable = object : Runnable {
        override fun run() {
            if (remainingSeconds <= 1) {
                countdownText?.visibility = View.GONE
            } else {
                remainingSeconds--
                countdownText?.text = "Auto-stop dalam $remainingSeconds detik"
                handler.postDelayed(this, 1000L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        volumeControlStream = AudioManager.STREAM_MUSIC
        applyLockScreenWindowFlags()

        createdAtMs = System.currentTimeMillis()
        AdhanAlarmScheduler.appendDebugLog(this, "popup_created")
        readExtras(intent)
        buildContentView()

        val filter = IntentFilter(AdhanAlarmService.ACTION_ADHAN_FINISHED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(finishedReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(finishedReceiver, filter)
        }
        receiverRegistered = true

        startCountdownIfNeeded()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        volumeControlStream = AudioManager.STREAM_MUSIC
        applyLockScreenWindowFlags()
        readExtras(intent)
        buildContentView()
        startCountdownIfNeeded()
    }

    private fun applyLockScreenWindowFlags() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
        )
    }

    private fun readExtras(intent: Intent?) {
        prayerKey = intent?.getStringExtra("adhan_prayer_key") ?: "dhuhr"
        prayerName = intent?.getStringExtra("prayer_name") ?: when (prayerKey) {
            "fajr" -> "Subuh"
            "dhuhr" -> "Dzuhur"
            "asr" -> "Ashar"
            "maghrib" -> "Maghrib"
            "isha" -> "Isya"
            else -> "Waktu Sholat"
        }
        prayerTimeStr = intent?.getStringExtra("prayer_time_str") ?: ""
        remainingSeconds = intent?.getIntExtra("duration_seconds", 0) ?: 0
        alarmId = intent?.getIntExtra("alarm_id", 777) ?: 777
    }

    private fun buildContentView() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#14090D"))
            setPadding(dp(24), dp(48), dp(24), dp(36))
            fitsSystemWindows = true
        }

        // ── Header ──
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val badge = TextView(this).apply {
            text = "ADZAN SEDANG BERKUMANDANG"
            setTextColor(Color.parseColor("#E87A90"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#26C74B6A"))
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.parseColor("#4DE87A90"))
            }
        }
        header.addView(badge)

        val subtitle = TextView(this).apply {
            text = "Waktunya Sholat"
            setTextColor(Color.parseColor("#99FFFFFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setPadding(0, dp(18), 0, dp(4))
        }
        header.addView(subtitle)

        val title = TextView(this).apply {
            text = prayerName.uppercase()
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 40f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
        }
        header.addView(title)

        if (prayerTimeStr.isNotBlank()) {
            val timeView = TextView(this).apply {
                text = "Pukul $prayerTimeStr"
                setTextColor(Color.parseColor("#D4A843"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(4), 0, 0)
            }
            header.addView(timeView)
        }

        root.addView(
            header,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        // ── Logo Tengah dengan Animasi Pulsa ──
        val centerWrap = FrameLayout(this)
        val pulseHalo = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#3DC74B6A"))
            }
        }
        val haloParams = FrameLayout.LayoutParams(dp(188), dp(188), Gravity.CENTER)
        centerWrap.addView(pulseHalo, haloParams)

        val logo = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        centerWrap.addView(logo, FrameLayout.LayoutParams(dp(138), dp(138), Gravity.CENTER))

        pulseAnimator?.cancel()
        pulseAnimator = ObjectAnimator.ofPropertyValuesHolder(
            pulseHalo,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.92f, 1.08f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.92f, 1.08f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.55f, 1.0f),
        ).apply {
            duration = 1600L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }

        val centerParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f,
        )
        root.addView(centerWrap, centerParams)

        // ── Bagian Kontrol Bawah ──
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val countdown = TextView(this).apply {
            setTextColor(Color.parseColor("#80FFFFFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, 0, 0, dp(16))
            visibility = if (remainingSeconds > 0) View.VISIBLE else View.GONE
            if (remainingSeconds > 0) {
                text = "Auto-stop dalam $remainingSeconds detik"
            }
        }
        countdownText = countdown
        footer.addView(countdown)

        val stopButton = Button(this).apply {
            text = "HENTIKAN SUARA SEKARANG"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = true
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#D32F2F"))
                cornerRadius = dp(18).toFloat()
            }
            setOnClickListener {
                stopAdhanAndFinish()
            }
        }
        footer.addView(
            stopButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(60),
            ),
        )

        val snoozeButton = Button(this).apply {
            text = "Tunda 10 Menit (Snooze)"
            setTextColor(Color.parseColor("#99FFFFFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            isAllCaps = false
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener {
                val triggerAt = System.currentTimeMillis() + 10 * 60 * 1000L
                AdhanAlarmScheduler.scheduleAlarm(
                    context = this@AdhanPopupActivity,
                    id = 950,
                    triggerAtMillis = triggerAt,
                    prayerKey = prayerKey,
                    prayerName = prayerName,
                    prayerTimeStr = prayerTimeStr,
                    persist = false,
                )
                Toast.makeText(
                    this@AdhanPopupActivity,
                    "Adzan ditunda 10 menit.",
                    Toast.LENGTH_SHORT,
                ).show()
                stopAdhanAndFinish()
            }
        }
        val snoozeParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(48),
        ).apply {
            topMargin = dp(8)
        }
        footer.addView(snoozeButton, snoozeParams)

        root.addView(
            footer,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        setContentView(root)
    }

    private fun startCountdownIfNeeded() {
        handler.removeCallbacks(countdownRunnable)
        if (remainingSeconds > 0) {
            handler.postDelayed(countdownRunnable, 1000L)
        }
    }

    override fun onResume() {
        super.onResume()
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm?.isInteractive == true) {
            resumedWhileInteractive = true
        } else {
            handler.postDelayed({
                val pmDelayed = getSystemService(Context.POWER_SERVICE) as? PowerManager
                if (!isFinishing && pmDelayed?.isInteractive == true) {
                    resumedWhileInteractive = true
                }
            }, 450L)
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val elapsed = System.currentTimeMillis() - createdAtMs
        if (!hasStoppedByAction && elapsed > 600L && pm?.isInteractive == true) {
            stopAdhanAndFinish()
        }
    }

    override fun onStop() {
        super.onStop()
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val elapsed = System.currentTimeMillis() - createdAtMs
        if (!hasStoppedByAction &&
            !isFinishing &&
            !isChangingConfigurations &&
            resumedWhileInteractive &&
            pm?.isInteractive == true &&
            elapsed > 1200L
        ) {
            stopAdhanAndFinish()
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        stopAdhanAndFinish()
    }

    private fun stopAdhanAndFinish() {
        if (hasStoppedByAction) return
        hasStoppedByAction = true
        handler.removeCallbacks(countdownRunnable)
        AdhanAlarmService.stopAlarm(this)
        finishAndRemoveTaskSafe()
    }

    private fun finishAndRemoveTaskSafe() {
        try {
            finishAndRemoveTask()
        } catch (_: Exception) {
            finish()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(countdownRunnable)
        pulseAnimator?.cancel()
        if (receiverRegistered) {
            try {
                unregisterReceiver(finishedReceiver)
            } catch (_: Exception) {}
            receiverRegistered = false
        }
        super.onDestroy()
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics,
        ).toInt()
    }
}
