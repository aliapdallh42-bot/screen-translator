package com.abdallah.screentranslator
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(60, 60, 60, 60)
        }
        fun label(t: String) = TextView(this).apply {
            text = t; textSize = 18f; setTextColor(Color.BLACK); setPadding(0, 24, 0, 8)
            box.addView(this)
        }
        fun card(v: View) {
            v.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(243, 229, 245)); cornerRadius = 32f
            }
            v.setPadding(32, 24, 32, 24)
        }
        fun button(t: String, action: () -> Unit) =
            box.addView(Button(this).apply { text = t; setOnClickListener { action() } })
        fun slider(title: String, key: String, min: Int, max: Int, def: Int) {
            val caption = label("$title: ${prefs.getInt(key, def)}")
            val group = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            card(group)
            box.removeView(caption)
            group.addView(caption)
            box.addView(group, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 20 })
            group.addView(SeekBar(this).apply {
                this.max = max - min
                progress = prefs.getInt(key, def) - min
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) {
                        prefs.edit().putInt(key, p + min).apply()
                        caption.text = "$title: ${p + min}"
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            }, LinearLayout.LayoutParams(-1, -2))
        }
        label("مترجم ميكو")
        label("لغة النص اللي على الشاشة")
        val codes = listOf("auto", "en", "ja", "ko", "zh", "de", "it", "fr", "es")
        val names = listOf(
            "تلقائي (يتعرف على اللغة)", "الإنجليزية", "اليابانية", "الكورية", "الصينية",
            "الألمانية", "الإيطالية", "الفرنسية", "الإسبانية"
        )
        box.addView(Spinner(this).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, names)
            setSelection(codes.indexOf(prefs.getString("lang", "auto")).coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    prefs.edit().putString("lang", codes[position]).apply()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        })
        slider("حجم الخط", "font", 10, 28, 15)
        slider("حجم الأيقونة", "size", 40, 90, 60)
        slider("شفافية الأيقونة", "opacity", 30, 100, 75)
        box.addView(Switch(this).apply {
            text = "ترجمة أونلاين (أدق)"
            isChecked = prefs.getBoolean("online", true)
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("online", on).apply() }
        })
        box.addView(Switch(this).apply {
            text = "ترجمة الشريط السفلي فقط (توفير بطارية)"
            isChecked = prefs.getBoolean("subtitles_only", false)
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("subtitles_only", on).apply() }
        })
        button("تشغيل الأيقونة العايمة") { start() }
        button("إيقاف") { stopService(Intent(this, FloatingTranslatorService::class.java)) }

        box.setBackgroundColor(Color.TRANSPARENT)
        val root = FrameLayout(this)
        root.addView(CodeRainView(this), FrameLayout.LayoutParams(-1, -1))
        root.addView(ScrollView(this).apply {
            isFillViewport = true
            addView(box)
        }, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 2)
        }
    }

    private fun start() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "فعّل الظهور فوق التطبيقات وارجع دوس تشغيل", Toast.LENGTH_LONG).show()
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        val manager = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(manager.createScreenCaptureIntent(), 1)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 1 || resultCode != RESULT_OK || data == null) return
        startForegroundService(
            Intent(this, FloatingTranslatorService::class.java)
                .putExtra("code", resultCode)
                .putExtra("data", data)
        )
        moveTaskToBack(true)
    }
}
