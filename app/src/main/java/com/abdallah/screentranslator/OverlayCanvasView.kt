package com.abdallah.screentranslator

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View

class OverlayCanvasView(context: Context, private val onTap: () -> Unit) : View(context) {
    var blocks: List<TranslatedBlock> = emptyList()
    var fontSp = 15f
    private val background = Paint().apply { color = Color.argb(225, 0, 0, 0) }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val location = IntArray(2)

    override fun onDraw(canvas: Canvas) {
        getLocationOnScreen(location)
        textPaint.textSize = fontSp * resources.displayMetrics.scaledDensity
        for (block in blocks) {
            val r = block.rect
            val boxWidth = maxOf(r.width(), (textPaint.textSize * 8).toInt()).coerceAtMost(width)
            val layout = StaticLayout.Builder
                .obtain(block.text, 0, block.text.length, textPaint, boxWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .build()
            val left = (r.centerX() - boxWidth / 2 - location[0]).coerceIn(0, maxOf(0, width - boxWidth))
            val top = r.top - location[1]
            val bottom = top + maxOf(layout.height, r.height())
            canvas.drawRect(left.toFloat(), top.toFloat(), (left + boxWidth).toFloat(), bottom.toFloat(), background)
            canvas.save()
            canvas.translate(left.toFloat(), top.toFloat())
            layout.draw(canvas)
            canvas.restore()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) onTap()
        return true
    }
}
