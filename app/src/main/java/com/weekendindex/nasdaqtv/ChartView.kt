package com.weekendindex.nasdaqtv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.max

data class CandlePoint(val t: Long, val close: Double)

class ChartView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var points: List<CandlePoint> = emptyList()
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#BFE6FF")
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#26FFFFFF")
        strokeWidth = 1.5f
        pathEffect = DashPathEffect(floatArrayOf(8f, 8f), 0f)
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#D0DEEA")
        textSize = 26f
    }
    private val labelBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#66000000")
        style = Paint.Style.FILL
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFFFF")
        style = Paint.Style.FILL
    }

    fun setData(newPoints: List<CandlePoint>) {
        points = newPoints.takeLast(288) // ~24ч при 5м
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 10 || h <= 10) return

        // сетка
        for (i in 0..4) {
            val y = h * i / 4f
            canvas.drawLine(0f, y, w, y, gridPaint)
        }

        if (points.size < 2) {
            val msg = "График за 24 часа загружается..."
            val tw = axisPaint.measureText(msg)
            canvas.drawRect(16f, h/2f - 34f, 32f + tw, h/2f + 10f, labelBg)
            canvas.drawText(msg, 24f, h / 2f, axisPaint)
            return
        }

        val minV = points.minOf { it.close }
        val maxV = points.maxOf { it.close }
        val span = max(0.0001, maxV - minV)
        val padTop = 28f
        val padBottom = 34f
        val padRight = 20f
        val usableH = (h - padTop - padBottom).coerceAtLeast(10f)
        fun x(i: Int): Float = (i.toFloat() / (points.size - 1).toFloat()) * (w - padRight)
        fun y(v: Double): Float = padTop + ((maxV - v) / span).toFloat() * usableH

        val path = Path()
        val fill = Path()
        points.forEachIndexed { i, p ->
            val px = x(i)
            val py = y(p.close)
            if (i == 0) {
                path.moveTo(px, py)
                fill.moveTo(px, h - padBottom)
                fill.lineTo(px, py)
            } else {
                path.lineTo(px, py)
                fill.lineTo(px, py)
            }
        }
        fill.lineTo(x(points.lastIndex), h - padBottom)
        fill.close()

        fillPaint.shader = LinearGradient(0f, padTop, 0f, h, Color.parseColor("#66A8D8FF"), Color.parseColor("#00A8D8FF"), Shader.TileMode.CLAMP)
        canvas.drawPath(fill, fillPaint)
        canvas.drawPath(path, linePaint)

        val last = points.last()
        val lastX = x(points.lastIndex)
        val lastY = y(last.close)
        canvas.drawCircle(lastX, lastY, 5f, dotPaint)

        // метки мин/макс
        val maxLabel = String.format(java.util.Locale.US, "макс %.2f", maxV)
        val minLabel = String.format(java.util.Locale.US, "мин %.2f", minV)
        canvas.drawRect(8f, 2f, 20f + axisPaint.measureText(maxLabel), 34f, labelBg)
        canvas.drawText(maxLabel, 14f, 28f, axisPaint)
        canvas.drawRect(8f, h - 34f, 20f + axisPaint.measureText(minLabel), h - 2f, labelBg)
        canvas.drawText(minLabel, 14f, h - 10f, axisPaint)
    }
}
