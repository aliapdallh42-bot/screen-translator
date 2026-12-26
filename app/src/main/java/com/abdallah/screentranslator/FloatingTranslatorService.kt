package com.abdallah.screentranslator

import android.app.*
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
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
    private var latest: Image? = null
    private var icon: TextView? = null
    private var overlay: OverlayCanvasView? = null
    private var auto = false
    private var busy = false
    private var alive = true
    private var touching = false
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
        val r = ImageReader.newInstance(m.widthPixels, m.heightPixels, PixelFormat.RGBA_8888, 3)
        r.setOnImageAvailableListener({ source ->
            val image = source.acquireLatestImage()
            if (image != null) {
                latest?.close()
                latest = image
            }
        }, main)
        latest?.close()
        latest = null
        reader = r
        val d = display
        if (d == null) {
            display = projection?.createVirtualDisplay(
                "translator", m.widthPixels, m.heightPixels, m.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, main
            )
        } else {
            d.resize(m.widthPixels, m.heightPixels, m.densityDpi)
            d.surface = r.surface
        }
        old?.close()
    }

    private fun setupViews() {
        val o = OverlayCanvasView(this) { hideOverlay() }
        o.visibility = View.GONE
        overlay = o
        wm.addView(o, overlayParams)

        val i = TextView(this).apply {
            text = "م"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 22f
        }
        icon = i
        var startX = 0
        var startY = 0
        var downX = 0f
        var downY = 0f
        var moved = false
        var longPressed = false
        val longPress = Runnable {
            longPressed = true
            toggleAuto()
        }
        i.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    touching = true
                    moved = false
                    longPressed = false
                    startX = iconParams.x
                    startY = iconParams.y
                    downX = e.rawX
                    downY = e.rawY
                    main.postDelayed(longPress, 600)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > 20 || abs(dy) > 20) {
                        moved = true
                        main.removeCallbacks(longPress)
                    }
                    if (moved) {
                        iconParams.x = startX + dx.toInt()
                        iconParams.y = startY + dy.toInt()
                        wm.updateViewLayout(i, iconParams)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    touching = false
                    main.removeCallbacks(longPress)
                    if (e.action == MotionEvent.ACTION_UP && !moved && !longPressed) {
                        if (auto) toggleAuto()
                        else if (overlay?.visibility == View.VISIBLE) hideOverlay()
                        else capture()
                    }
                }
            }
            true
        }
        wm.addView(i, iconParams)
        applyIcon()
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
    }

    private fun applyIcon() {
        val i = icon ?: return
        val size = (prefs.getInt("size", 60) * resources.displayMetrics.density).toInt()
        iconParams.width = size
        iconParams.height = size
        i.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (auto) Color.rgb(46, 125, 50) else Color.rgb(123, 31, 162))
        }
        i.alpha = prefs.getInt("opacity", 75) / 100f
        wm.updateViewLayout(i, iconParams)
    }

    private fun toggleAuto() {
        auto = !auto
        session++
        busy = false
        lastFrameSig = 0L
        main.removeCallbacks(autoLoop)
        hideOverlay()
        applyIcon()
        val o = overlay ?: return
        if (auto) {
            overlayParams.flags = overlayParams.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            overlayParams.alpha = 0.8f
        } else {
            overlayParams.flags = overlayParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            overlayParams.alpha = 1f
        }
        wm.updateViewLayout(o, overlayParams)
        Toast.makeText(this, if (auto) "الترجمة التلقائية شغالة" else "الترجمة التلقائية وقفت", Toast.LENGTH_SHORT).show()
        if (auto) capture()
    }

    private fun hideOverlay() {
        overlay?.visibility = View.GONE
    }

    private fun capture() {
        if (!alive || busy) return
        if (touching && auto) {
            main.postDelayed(autoLoop, 500)
            return
        }
        busy = true
        val id = ++session
        icon?.alpha = 0f
        overlay?.alpha = 0f
        main.postDelayed({
            if (!alive || id != session) return@postDelayed
            val bitmap = grab()
            icon?.alpha = prefs.getInt("opacity", 75) / 100f
            overlay?.alpha = 1f
            if (bitmap == null) {
                finish()
                return@postDelayed
            }
            val cropTop = if (prefs.getBoolean("subtitles_only", false)) bitmap.height * 65 / 100 else 0
            val part = Bitmap.createBitmap(bitmap, 0, cropTop, bitmap.width, bitmap.height - cropTop)
            val sig = signature(part)
            if (auto && sig == lastFrameSig) {
                finish()
                return@postDelayed
            }
            engine.online = prefs.getBoolean("online", true)
            engine.translate(part, prefs.getString("lang", "auto") ?: "auto", { message ->
                if (alive && id == session) {
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                    finish()
                }
            }) { blocks ->
                if (alive && id == session) {
                    lastFrameSig = sig
                    show(blocks.map { TranslatedBlock(Rect(it.rect).apply { offset(0, cropTop) }, it.text) })
                    finish()
                }
            }
        }, 200)
    }

    private fun finish() {
        busy = false
        main.removeCallbacks(autoLoop)
        if (auto && alive) main.postDelayed(autoLoop, 1500)
    }

    private fun grab(): Bitmap? {
        val image = latest ?: return null
        val plane = image.planes[0]
        val buffer = plane.buffer
        buffer.rewind()
        val rowWidth = plane.rowStride / plane.pixelStride
        val full = Bitmap.createBitmap(rowWidth, image.height, Bitmap.Config.ARGB_8888)
        full.copyPixelsFromBuffer(buffer)
        return Bitmap.createBitmap(full, 0, 0, image.width, image.height)
    }

    private fun signature(b: Bitmap): Long {
        var sig = 1L
        for (y in b.height / 10 until b.height step 24) {
            for (x in 0 until b.width step 24) {
                sig = sig * 31 + (b.getPixel(x, y) and 0x00F0F0F0)
            }
        }
        return sig
    }

    private fun show(blocks: List<TranslatedBlock>) {
        val o = overlay ?: return
        if (blocks.isEmpty()) {
            hideOverlay()
            if (!auto) Toast.makeText(this, "مفيش نص على الشاشة", Toast.LENGTH_SHORT).show()
            return
        }
        o.blocks = blocks
        o.fontSp = prefs.getInt("font", 15).toFloat()
        o.visibility = View.VISIBLE
        o.invalidate()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (projection == null) return
        session++
        busy = false
        lastFrameSig = 0L
        hideOverlay()
        icon?.alpha = prefs.getInt("opacity", 75) / 100f
        overlay?.alpha = 1f
        setupDisplay()
        finish()
    }

    override fun onDestroy() {
        alive = false
        main.removeCallbacksAndMessages(null)
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        icon?.let { wm.removeView(it) }
        overlay?.let { wm.removeView(it) }
        latest?.close()
        display?.release()
        reader?.close()
        projection?.stop()
        engine.release()
        super.onDestroy()
    }
}
