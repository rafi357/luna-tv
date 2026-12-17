package com.example.lunatv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/** Visual overlay only; MainActivity sends remote clicks to the underlying content. */
class VirtualCursorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 5f * resources.displayMetrics.density
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * resources.displayMetrics.density
    }
    var cursorX = 0f
        private set
    var cursorY = 0f
        private set

    init {
        isFocusable = false
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cursorX = w / 2f
        cursorY = h / 2f
    }

    fun move(dx: Float, dy: Float) {
        cursorX = (cursorX + dx).coerceIn(1f, (width - 1).coerceAtLeast(1).toFloat())
        cursorY = (cursorY + dy).coerceIn(1f, (height - 1).coerceAtLeast(1).toFloat())
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val radius = 9f * resources.displayMetrics.density
        canvas.drawCircle(cursorX, cursorY, radius, outline)
        canvas.drawCircle(cursorX, cursorY, radius, ring)
        canvas.drawLine(cursorX - radius / 2, cursorY, cursorX + radius / 2, cursorY, ring)
        canvas.drawLine(cursorX, cursorY - radius / 2, cursorX, cursorY + radius / 2, ring)
    }
}
