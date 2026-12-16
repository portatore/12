package com.weekendindex.nasdaqtv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import kotlin.math.max
import kotlin.math.min

data class CandlePoint(val t: Long, val close: Double)

class ChartView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var points: List<CandlePoint> = emptyList()
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7FC7FF")
        strokeWidth = 3f
        style = Paint.Style.STROKE
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#337FC7FF")
        style = Paint.Style.FILL
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22FFFFFF")
        strokeWidth = 1f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#99B8D6")
        textSize = 24f
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#D7F0FF")
        style = Paint.Style.FILL
    }

    fun setData(newPoints: List<CandlePoint>) {
        points = newPoints.takeLast(288) // ~24h at 5m
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 10 || h <= 10) return

        // grid
        for (i in 1..3) {
            val y = h * i / 4f
            canvas.drawLine(0f, y, w, y, gridPaint)
        }

        if (points.size < 2) {
            canvas.drawText("Нет данных графика", 16f, h / 2f, textPaint)
            return
        }

        val minV = points.minOf { it.close }
        val maxV = points.maxOf { it.close }
        val span = max(0.0001, maxV - minV)
        val padTop = 18f
        val padBottom = 20f
        val usableH = (h - padTop - padBottom).coerceAtLeast(10f)
        fun x(i: Int): Float = (i.toFloat() / (points.size - 1).toFloat()) * w
        fun y(v: Double): Float = padTop + ((maxV - v) / span).toFloat() * usableH

        val path = Path()
        val fill = Path()
        points.forEachIndexed { i, p ->
            val px = x(i)
            val py = y(p.close)
            if (i == 0) {
                path.moveTo(px, py)
                fill.moveTo(px, h)
                fill.lineTo(px, py)
            } else {
                path.lineTo(px, py)
                fill.lineTo(px, py)
            }
        }
        fill.lineTo(x(points.lastIndex), h)
        fill.close()

        canvas.drawPath(fill, fillPaint)
        canvas.drawPath(path, linePaint)

        // last point
        val lastX = x(points.lastIndex)
        val lastY = y(points.last().close)
        canvas.drawCircle(lastX, lastY, 5f, dotPaint)

        // min/max labels
        canvas.drawText(String.format("%.2f", maxV), 10f, 24f, textPaint)
        canvas.drawText(String.format("%.2f", minV), 10f, h - 8f, textPaint)
    }
}
