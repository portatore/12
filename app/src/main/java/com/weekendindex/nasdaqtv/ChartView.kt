package com.weekendindex.nasdaqtv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.max

data class CandlePoint(val t: Long, val close: Double)

/**
 * Линейный график по 5-минутным закрытиям за последние 24 часа.
 * В API нет OHLC/объёма, поэтому рисуем линию с заливкой (без свечей).
 * Время свечей — в секундах Unix.
 */
class ChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var points: List<CandlePoint> = emptyList()
    private var up = true
    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val emptyText = "Загрузка графика…"
    private var hasData = false

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1FFFFFFF")
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 2.4f * density
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val dotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val dotHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val dotRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#93A6B8")
        textSize = 10.5f * scaledDensity
        letterSpacing = 0.03f
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#9AA7B4")
        textSize = 13f * scaledDensity
        textAlign = Paint.Align.CENTER
    }
    private val timeFmt = SimpleDateFormat("HH:mm", Locale("ru")).apply {
        timeZone = TimeZone.getTimeZone("Europe/Moscow")
    }

    /** Принимает точки (t в секундах); оставляет последние 24 часа. */
    fun setData(list: List<CandlePoint>) {
        if (list.size < 2) {
            points = emptyList()
            hasData = false
            invalidate()
            return
        }
        val lastT = list.last().t
        val from = lastT - 24 * 3600L
        val filtered = list.filter { it.t >= from }
        points = if (filtered.size >= 2) filtered else list
        hasData = true
        up = points.last().close >= points.first().close
        invalidate()
    }

    fun clear() {
        points = emptyList()
        hasData = false
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 20f || h <= 20f) return

        val bottomBand = 20f * density
        val chartTop = 6f * density
        val chartBottom = h - bottomBand
        val chartH = (chartBottom - chartTop).coerceAtLeast(10f)

        // Горизонтальная сетка
        for (i in 0..3) {
            val y = chartTop + chartH * i / 3f
            canvas.drawLine(0f, y, w, y, gridPaint)
        }

        if (!hasData || points.size < 2) {
            canvas.drawText(emptyText, w / 2f, h / 2f, emptyPaint)
            return
        }

        val minV = points.minOf { it.close }
        val maxV = points.maxOf { it.close }
        val rawSpan = maxV - minV
        val span = max(rawSpan, max(abs(maxV) * 0.0004, 1e-6))
        val pad = span * 0.08
        val lo = minV - pad
        val hi = maxV + pad

        val insetL = 2f * density
        val insetR = 5f * density
        val usableW = (w - insetL - insetR).coerceAtLeast(1f)
        val n = points.size

        fun x(i: Int): Float = insetL + usableW * i.toFloat() / (n - 1).toFloat()
        fun y(v: Double): Float = chartTop + ((hi - v) / (hi - lo)).toFloat() * chartH

        val lineColor = if (up) Color.parseColor("#35D07F") else Color.parseColor("#FF6B6B")
        val fillTop = Color.argb(84, Color.red(lineColor), Color.green(lineColor), Color.blue(lineColor))
        val fillBottom = Color.argb(0, Color.red(lineColor), Color.green(lineColor), Color.blue(lineColor))

        val path = Path()
        val fill = Path()
        points.forEachIndexed { i, p ->
            val px = x(i)
            val py = y(p.close)
            if (i == 0) {
                path.moveTo(px, py)
                fill.moveTo(px, chartBottom)
                fill.lineTo(px, py)
            } else {
                path.lineTo(px, py)
                fill.lineTo(px, py)
            }
        }
        fill.lineTo(x(n - 1), chartBottom)
        fill.close()

        fillPaint.shader = LinearGradient(0f, chartTop, 0f, chartBottom, fillTop, fillBottom, Shader.TileMode.CLAMP)
        canvas.drawPath(fill, fillPaint)

        linePaint.color = lineColor
        canvas.drawPath(path, linePaint)

        // Текущая точка
        val lastX = x(n - 1)
        val lastY = y(points.last().close).coerceIn(chartTop, chartBottom)
        dotHalo.color = Color.argb(56, Color.red(lineColor), Color.green(lineColor), Color.blue(lineColor))
        canvas.drawCircle(lastX, lastY, 7f * density, dotHalo)
        canvas.drawCircle(lastX, lastY, 3.4f * density, dotFill)
        dotRing.color = lineColor
        canvas.drawCircle(lastX, lastY, 3.4f * density, dotRing)

        // Подписи времени (МСК): начало, середина, конец
        val baseline = h - 4f * density
        val tFirst = timeFmt.format(Date(points.first().t * 1000L))
        val tMid = timeFmt.format(Date(points[n / 2].t * 1000L))
        val tLast = timeFmt.format(Date(points.last().t * 1000L))

        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(tFirst, 0f, baseline, textPaint)
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(tMid, w / 2f, baseline, textPaint)
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(tLast, w, baseline, textPaint)
    }
}
