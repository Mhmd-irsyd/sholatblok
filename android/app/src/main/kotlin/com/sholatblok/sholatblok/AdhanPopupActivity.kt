package com.sholatblok.sholatblok

import android.animation.ValueAnimator
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AdhanPopupActivity : Activity() {

    private var prayerKey: String = "dhuhr"
    private var prayerName: String = "Dzuhur"
    private var prayerTimeStr: String = ""
    private var remainingSeconds: Int = 0
    private var alarmId: Int = 777

    private val handler = Handler(Looper.getMainLooper())
    private var countdownText: TextView? = null
    private var pulseAnimator: ValueAnimator? = null

    private var createdAtMs: Long = 0L
    private var resumedWhileInteractive: Boolean = false
    private var hasGainedWindowFocus: Boolean = false
    private var hasStoppedByAction: Boolean = false
    private var receiverRegistered: Boolean = false
    private var backInvokedCallback: OnBackInvokedCallback? = null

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
        styleSystemBars()

        createdAtMs = System.currentTimeMillis()
        AdhanAlarmScheduler.appendDebugLog(this, "popup_created")
        readExtras(intent)
        buildContentView()

        val filter = IntentFilter(AdhanAlarmService.ACTION_ADHAN_FINISHED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(finishedReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            val cb = OnBackInvokedCallback { stopAdhanAndFinish() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                cb,
            )
            backInvokedCallback = cb
        } else {
            registerReceiver(finishedReceiver, filter)
        }
        receiverRegistered = true

        startCountdownIfNeeded()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        hasStoppedByAction = false
        hasGainedWindowFocus = false
        createdAtMs = System.currentTimeMillis()
        volumeControlStream = AudioManager.STREAM_MUSIC
        applyLockScreenWindowFlags()
        styleSystemBars()
        readExtras(intent)
        buildContentView()
        startCountdownIfNeeded()
    }

    private fun styleSystemBars() {
        try {
            val bgTop = Color.parseColor("#1D0F19")
            val bgBottom = Color.parseColor("#140A11")
            @Suppress("DEPRECATION")
            window.statusBarColor = bgTop
            @Suppress("DEPRECATION")
            window.navigationBarColor = bgBottom
        } catch (_: Exception) {}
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

    private fun formatSubtitleTime(): String {
        val nowClock = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        return when {
            prayerTimeStr.isBlank() || prayerTimeStr.equals("Sekarang", ignoreCase = true) ->
                "Pukul $nowClock"
            prayerTimeStr.equals("Uji Coba", ignoreCase = true) ->
                "Pukul $nowClock • Uji Coba"
            prayerTimeStr.startsWith("Pukul", ignoreCase = true) ->
                prayerTimeStr
            else ->
                "Pukul $prayerTimeStr"
        }
    }

    private fun buildContentView() {
        // Outer container menangani system window insets (status bar & nav bar)
        // tanpa menghapus padding dalam!
        val outerRoot = FrameLayout(this).apply {
            fitsSystemWindows = true
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#1D0F19"),
                    Color.parseColor("#160D14"),
                    Color.parseColor("#120910"),
                ),
            )
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(28), dp(28), dp(24))
        }

        val wrapCentered = { topMarginDp: Int ->
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(topMarginDp)
            }
        }

        // ── 1. Header Section ──
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        // Pill Badge: [Mosque Icon] ADZAN SEDANG BERKUMANDANG
        val badgeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(9), dp(18), dp(9))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2BC74B6A"))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.parseColor("#55E87A90"))
            }
        }

        val mosqueIcon = MosqueIconView(this, Color.parseColor("#E87A90"))
        badgeRow.addView(
            mosqueIcon,
            LinearLayout.LayoutParams(dp(17), dp(17)).apply {
                marginEnd = dp(8)
            },
        )

        val badgeLabel = TextView(this).apply {
            text = "ADZAN SEDANG BERKUMANDANG"
            setTextColor(Color.parseColor("#F08CA0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = 0.1f
        }
        badgeRow.addView(
            badgeLabel,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        header.addView(badgeRow, wrapCentered(0))

        val subtitle = TextView(this).apply {
            text = "Waktunya Sholat"
            setTextColor(Color.parseColor("#A6FFFFFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        header.addView(subtitle, wrapCentered(20))

        val title = TextView(this).apply {
            text = prayerName.uppercase(Locale.getDefault())
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            letterSpacing = 0.08f
        }
        header.addView(title, wrapCentered(4))

        val timeView = TextView(this).apply {
            text = formatSubtitleTime()
            setTextColor(Color.parseColor("#E0B454"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        header.addView(timeView, wrapCentered(6))

        content.addView(
            header,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        // ── 2. Center Logo dengan Dual-Ring Breathing Glow ──
        val centerWrap = FrameLayout(this)

        val outerHalo = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#1FC74B6A"))
            }
        }
        centerWrap.addView(
            outerHalo,
            FrameLayout.LayoutParams(dp(224), dp(224), Gravity.CENTER),
        )

        val innerHalo = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#38C74B6A"))
                setStroke(dp(1), Color.parseColor("#33E87A90"))
            }
        }
        centerWrap.addView(
            innerHalo,
            FrameLayout.LayoutParams(dp(182), dp(182), Gravity.CENTER),
        )

        val logoCard = FrameLayout(this).apply {
            val radius = dp(32).toFloat()
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E121B"))
                cornerRadius = radius
                setStroke(dp(1), Color.parseColor("#4DE87A90"))
            }
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radius)
                }
            }
            clipToOutline = true
            elevation = dp(10).toFloat()
        }

        val logoImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            val loadedFromFlutterAsset = try {
                assets.open("flutter_assets/assets/images/app_logo.png").use { stream ->
                    val bmp = BitmapFactory.decodeStream(stream)
                    if (bmp != null) {
                        setImageBitmap(bmp)
                        true
                    } else {
                        false
                    }
                }
            } catch (_: Exception) {
                false
            }
            if (!loadedFromFlutterAsset) {
                setImageResource(R.mipmap.ic_launcher)
            }
        }
        logoCard.addView(
            logoImage,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        centerWrap.addView(
            logoCard,
            FrameLayout.LayoutParams(dp(144), dp(144), Gravity.CENTER),
        )

        pulseAnimator?.cancel()
        pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1900L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                val outerScale = 0.90f + (0.16f * t)
                val innerScale = 0.94f + (0.10f * t)
                outerHalo.scaleX = outerScale
                outerHalo.scaleY = outerScale
                outerHalo.alpha = 0.45f + (0.55f * t)
                innerHalo.scaleX = innerScale
                innerHalo.scaleY = innerScale
                innerHalo.alpha = 0.65f + (0.35f * t)
            }
            start()
        }

        content.addView(
            centerWrap,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ),
        )

        // ── 3. Footer Kontrol Bawah ──
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val countdown = TextView(this).apply {
            setTextColor(Color.parseColor("#8CFFFFFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            visibility = if (remainingSeconds > 0) View.VISIBLE else View.GONE
            if (remainingSeconds > 0) {
                text = "Auto-stop dalam $remainingSeconds detik"
            }
        }
        countdownText = countdown
        footer.addView(
            countdown,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(16)
            },
        )

        // Tombol Merah Utama: [Stop Circle Icon] HENTIKAN SUARA SEKARANG
        val stopShape = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                Color.parseColor("#E53935"),
                Color.parseColor("#C62828"),
            ),
        ).apply {
            cornerRadius = dp(18).toFloat()
        }
        val stopRipple = RippleDrawable(
            ColorStateList.valueOf(Color.parseColor("#40FFFFFF")),
            stopShape,
            null,
        )

        val stopButtonLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = stopRipple
            isClickable = true
            isFocusable = true
            elevation = dp(6).toFloat()
            setOnClickListener { stopAdhanAndFinish() }
        }

        val stopIcon = StopCircleIconView(this)
        stopButtonLayout.addView(
            stopIcon,
            LinearLayout.LayoutParams(dp(26), dp(26)).apply {
                marginEnd = dp(10)
            },
        )

        val stopText = TextView(this).apply {
            text = "HENTIKAN SUARA SEKARANG"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            letterSpacing = 0.04f
        }
        stopButtonLayout.addView(
            stopText,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        footer.addView(
            stopButtonLayout,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(60),
            ),
        )

        // Tombol Snooze: [Clock Snooze Icon] Tunda 10 Menit (Snooze)
        val snoozeMask = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = dp(14).toFloat()
        }
        val snoozeRipple = RippleDrawable(
            ColorStateList.valueOf(Color.parseColor("#22FFFFFF")),
            null,
            snoozeMask,
        )

        val snoozeLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = snoozeRipple
            isClickable = true
            isFocusable = true
            setPadding(dp(18), dp(10), dp(18), dp(10))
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

        val snoozeIcon = SnoozeIconView(this, Color.parseColor("#99FFFFFF"))
        snoozeLayout.addView(
            snoozeIcon,
            LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                marginEnd = dp(8)
            },
        )

        val snoozeLabel = TextView(this).apply {
            text = "Tunda 10 Menit (Snooze)"
            setTextColor(Color.parseColor("#99FFFFFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        snoozeLayout.addView(
            snoozeLabel,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        footer.addView(
            snoozeLayout,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(10)
            },
        )

        content.addView(
            footer,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        outerRoot.addView(
            content,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )

        setContentView(outerRoot)
    }

    private fun startCountdownIfNeeded() {
        handler.removeCallbacks(countdownRunnable)
        if (remainingSeconds > 0) {
            handler.postDelayed(countdownRunnable, 1000L)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hasGainedWindowFocus = true
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (pm?.isInteractive == true) {
                resumedWhileInteractive = true
            }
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
            }, 300L)
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Dipanggil instan oleh Android saat user menekan tombol Home atau Recent Apps di navbar bawah
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (!hasStoppedByAction && pm?.isInteractive != false) {
            stopAdhanAndFinish()
        }
    }

    override fun onPause() {
        super.onPause()
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (!hasStoppedByAction &&
            !isChangingConfigurations &&
            (isFinishing || (hasGainedWindowFocus && pm?.isInteractive == true))
        ) {
            stopAdhanAndFinish()
        }
    }

    override fun onStop() {
        super.onStop()
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val elapsed = System.currentTimeMillis() - createdAtMs
        val readyToDismiss = hasGainedWindowFocus || elapsed > 800L
        if (!hasStoppedByAction &&
            !isChangingConfigurations &&
            resumedWhileInteractive &&
            readyToDismiss &&
            pm?.isInteractive == true
        ) {
            stopAdhanAndFinish()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            stopAdhanAndFinish()
            return true
        }
        return super.onKeyDown(keyCode, event)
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
        if (!isChangingConfigurations && !hasStoppedByAction) {
            AdhanAlarmService.stopAlarm(this)
            hasStoppedByAction = true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            backInvokedCallback?.let {
                try {
                    onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)
                } catch (_: Exception) {}
            }
            backInvokedCallback = null
        }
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

    // ── Custom Vector Views (tajam di semua resolusi layar) ──

    private class MosqueIconView(context: Context, color: Int) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            // Menara kiri & kanan
            canvas.drawRoundRect(RectF(w * 0.08f, h * 0.30f, w * 0.22f, h * 0.88f), w * 0.04f, w * 0.04f, paint)
            canvas.drawRoundRect(RectF(w * 0.78f, h * 0.30f, w * 0.92f, h * 0.88f), w * 0.04f, w * 0.04f, paint)

            // Kubah tengah
            path.reset()
            path.moveTo(w * 0.24f, h * 0.56f)
            path.quadTo(w * 0.24f, h * 0.22f, w * 0.50f, h * 0.14f)
            path.quadTo(w * 0.76f, h * 0.22f, w * 0.76f, h * 0.56f)
            path.close()
            canvas.drawPath(path, paint)

            // Badan masjid bawah
            canvas.drawRoundRect(RectF(w * 0.22f, h * 0.54f, w * 0.78f, h * 0.88f), w * 0.05f, w * 0.05f, paint)
        }
    }

    private class StopCircleIconView(context: Context) : View(context) {
        private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val squarePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D32F2F")
            style = Paint.Style.FILL
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val r = minOf(w, h) / 2f
            canvas.drawCircle(w / 2f, h / 2f, r, circlePaint)

            val half = r * 0.42f
            val rect = RectF(w / 2f - half, h / 2f - half, w / 2f + half, h / 2f + half)
            canvas.drawRoundRect(rect, r * 0.14f, r * 0.14f, squarePaint)
        }
    }

    private class SnoozeIconView(context: Context, color: Int) : View(context) {
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            strokePaint.strokeWidth = w * 0.09f
            val cx = w * 0.5f
            val cy = h * 0.54f
            val radius = minOf(w, h) * 0.36f

            // Lingkaran jam
            canvas.drawCircle(cx, cy, radius, strokePaint)
            // Telinga lonceng alarm kiri & kanan atas
            canvas.drawLine(w * 0.16f, h * 0.24f, w * 0.30f, h * 0.12f, strokePaint)
            canvas.drawLine(w * 0.84f, h * 0.24f, w * 0.70f, h * 0.12f, strokePaint)
            // Jarum jam / simbol Z kecil di tengah
            canvas.drawLine(cx, cy - radius * 0.45f, cx, cy, strokePaint)
            canvas.drawLine(cx, cy, cx + radius * 0.38f, cy + radius * 0.22f, strokePaint)
        }
    }
}
