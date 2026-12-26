package com.abdallah.screentranslator
import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.random.Random

class CodeRainView(context: Context) : View(context) {
    private val chars = "01ABCDEF<>/{}[]"
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(30, 0, 0, 0); textSize = 32f }
    private var drops = IntArray(0)
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        drops = IntArray(w / 32 + 1) { Random.nextInt(h / 32 + 1) }
    }
    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.WHITE)
        for (i in drops.indices) {
            for (j in 0..7) canvas.drawText(chars.random().toString(), i * 32f, (drops[i] - j) * 32f, paint)
            drops[i] = if (drops[i] * 32 > height && Random.nextInt(10) == 0) 0 else drops[i] + 1
        }
        postInvalidateDelayed(90)
    }
}
