package com.abdallah.screentranslator
import android.app.*
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.view.*
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

class FloatingTranslatorService : Service() {
    private val wm by lazy { getSystemService(WindowManager::class.java) }
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private val main = Handler(Looper.getMainLooper())
    private val engine = TranslatorEngine()
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var icon: TextView? = null
    private var overlay: OverlayCanvasView? = null
    private var auto = false
    private var busy = false
    private var alive = true
    private var session = 0
    private var lastFrameSig = 0L
    private val overlayParams = params(-1, -1)
    private val iconParams = params(160, 160).apply { x = 40; y = 420 }
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> applyIcon() }
    private val autoLoop = Runnable { capture() }

    private fun params(w: Int, h: Int) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.LEFT }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") { stopSelf(); return START_NOT_STICKY }
        if (projection != null) return START_NOT_STICKY
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>("data")
        if (intent == null || data == null) { stopSelf(); return START_NOT_STICKY }
        notifyRunning()
        val p = getSystemService(MediaProjectionManager::class.java)
            .getMediaProjection(intent.getIntExtra("code", 0), data)
        if (p == null) { stopSelf(); return START_NOT_STICKY }
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, main)
        projection = p
        setupViews()
        setupDisplay()
        return START_NOT_STICKY
    }

    private fun notifyRunning() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("tr", "المترجم", NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(
            this, 0, Intent(this, FloatingTranslatorService::class.java).setAction("STOP"),
            PendingIntent.FLAG_IMMUTABLE
        )
        startForeground(
            1, Notification.Builder(this, "tr")
                .setContentTitle("مترجم ميكو")
                .setSmallIcon(android.R.drawable.ic_menu_search)
                .addAction(Notification.Action.Builder(null, "إيقاف", stop).build())
                .build()
        )
    }

    private fun setupDisplay() {
        val m = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(m)
        val old = reader
        val r = ImageReader.newInstance(m.wi
