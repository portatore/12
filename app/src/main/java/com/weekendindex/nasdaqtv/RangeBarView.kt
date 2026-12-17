package com.weekendindex.nasdaqtv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

/**
 * Полоса диапазона: показывает, где текущая цена находится между минимумом и максимумом.
 */
class RangeBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var fraction = 0.5f
    private var hasData = false

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2EFFFFFF")
        style = Paint.Style.FILL
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val dotRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8C0A1018")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    fun setRange(low: Double?, high: Double?, current: Double?) {
        if (low == null || high == null || current == null || high <= low) {
            hasData = false
            fraction = 0.5f
        } else {
            hasData = true
            fraction = ((current - low) / (high - low)).toFloat().coerceIn(0f, 1f)
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return

        val barH = h.coerceAtMost(10f)
        val top = (h - barH) / 2f
        val radius = barH / 2f

        canvas.drawRoundRect(RectF(0f, top, w, top + barH), radius, radius, trackPaint)
        if (!hasData) return

        val x = radius + fraction * (w - 2f * radius)
        fillPaint.shader = LinearGradient(
            0f, 0f, w, 0f,
            Color.parseColor("#8066B3FF"),
            Color.parseColor("#E666B3FF"),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(RectF(0f, top, x.coerceAtLeast(barH), top + barH), radius, radius, fillPaint)
        canvas.drawCircle(x, h / 2f, barH * 0.95f, dotPaint)
        canvas.drawCircle(x, h / 2f, barH * 0.95f, dotRingPaint)
    }
}
