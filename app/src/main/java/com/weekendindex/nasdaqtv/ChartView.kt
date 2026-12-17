package com.weekendindex.nasdaqtv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

data class CandlePoint(val t: Long, val close: Double, val state: String? = null)

/**
 * Линейный график по 5-минутным закрытиям.
 * В API нет OHLC/объёма, поэтому линия с заливкой (без свечей).
 * Время свечей — в секундах Unix. Показывает последние N часов (24/12/6/3),
 * 6 временных секторов, границу закрытия торгов и динамическую шкалу цен.
 */
class ChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var allPoints: List<CandlePoint> = emptyList()
    private var points: List<CandlePoint> = emptyList()
    private var closeBoundaries: List<Long> = emptyList()
    private var windowHours = 24
    private var up = true
    private var hasData = false

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val emptyText = "Загрузка графика…"

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1FFFFFFF")
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
    }
    private val sectorLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#26FFFFFF")
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
    }
    private val closeLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F2B84B")
        strokeWidth = 1.5f * density
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(5f * density, 4f * density), 0f)
    }
    private val closeLabelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E60D141D")
        style = Paint.Style.FILL
    }
    private val closeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F6C65B")
        textSize = 10f * scaledDensity
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.04f
        fontFeatureSettings = "tnum"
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
    private val priceTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#9FB2C4")
        textSize = 10.5f * scaledDensity
        textAlign = Paint.Align.RIGHT
        fontFeatureSettings = "tnum"
    }
    private val timeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#93A6B8")
        textSize = 10.5f * scaledDensity
        textAlign = Paint.Align.CENTER
        fontFeatureSettings = "tnum"
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#9AA7B4")
        textSize = 13f * scaledDensity
        textAlign = Paint.Align.CENTER
    }
    private val timeFmt = SimpleDateFormat("HH:mm", Locale("ru")).apply {
        timeZone = TimeZone.getTimeZone("Europe/Moscow")
    }
    private val tzOffsetSec = 3 * 3600L // МСК = UTC+3 (без перехода на летнее время)

    fun setWindowHours(hours: Int) {
        val h = if (hours == 3 || hours == 6 || hours == 12) hours else 24
        if (h == windowHours && points.isNotEmpty()) return
        windowHours = h
        rebuild()
        invalidate()
    }

    /** Принимает точки (t в секундах, state — rth/pre/after/closed). */
    fun setData(list: List<CandlePoint>) {
        allPoints = list.sortedBy { it.t }
        rebuild()
        invalidate()
    }

    fun clear() {
        allPoints = emptyList()
        points = emptyList()
        closeBoundaries = emptyList()
        hasData = false
        invalidate()
    }

    private fun rebuild() {
        if (allPoints.size < 2) {
            points = emptyList()
            closeBoundaries = emptyList()
            hasData = false
            return
        }
        val lastT = allPoints.last().t
        val from = lastT - windowHours * 3600L
        val filtered = allPoints.filter { it.t in from..lastT }
        points = filtered
        hasData = filtered.size >= 2
        up = if (points.size >= 2) points.last().close >= points.first().close else true

        // Граница закрытия регулярной сессии: переход rth -> after/closed
        val bounds = ArrayList<Long>()
        for (i in 1 until allPoints.size) {
            val prev = allPoints[i - 1]
            val cur = allPoints[i]
            val curState = cur.state?.lowercase(Locale.US)
            if (prev.state.equals("rth", true) && (curState == "after" || curState == "closed")) {
                bounds.add(cur.t)
            }
        }
        closeBoundaries = bounds.filter { it in from..lastT }
    }

    private fun niceStep(raw: Double): Double {
        if (raw <= 0.0 || raw.isNaN() || raw.isInfinite()) return 1.0
        val exp = floor(log10(raw))
        val base = 10.0.pow(exp)
        val f = raw / base
        val nf = when {
            f <= 1.0 -> 1.0
            f <= 2.0 -> 2.0
            f <= 2.5 -> 2.5
            f <= 5.0 -> 5.0
            else -> 10.0
        }
        return nf * base
    }

    private fun decimalsForStep(step: Double): Int {
        var dp = 0
        var s = step
        while (dp < 6 && abs(s - Math.round(s).toDouble()) > 1e-6) {
            s *= 10.0
            dp++
        }
        return dp
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 40f || h <= 40f) return

        val leftPad = 2f * density
        val rightPad = 4f * density
        val topPad = 21f * density
        val bottomPad = 22f * density

        val plotTop = topPad
        val plotBottom = (h - bottomPad).coerceAtLeast(plotTop + 24f)

        if (!hasData || points.size < 2) {
            val plotRight = w - rightPad
            for (i in 0..3) {
                val y = plotTop + (plotBottom - plotTop) * i / 3f
                canvas.drawLine(leftPad, y, plotRight, y, gridPaint)
            }
            canvas.drawText(emptyText, w / 2f, h / 2f, emptyPaint)
            return
        }

        // --- Шкала цен: динамический шаг, чтобы подписи не наслаивались ---
        val minV = points.minOf { it.close }
        val maxV = points.maxOf { it.close }
        val rawSpan = maxV - minV
        val plotH = plotBottom - plotTop
        val targetTicks = (plotH / (32f * density)).toInt().coerceIn(3, 7)
        val spanForStep = if (rawSpan > 0.0) rawSpan else max(abs(maxV) * 0.002, 1e-6)
        val step = niceStep(spanForStep * 1.1 / (targetTicks - 1))
        var kLo = floor(minV / step).toLong()
        var kHi = ceil(maxV / step).toLong()
        if (kHi <= kLo) kHi = kLo + 1
        if (maxV - kHi * step > -step * 0.08) kHi += 1
        if (kLo * step - minV > -step * 0.08) kLo -= 1
        val tickVals = ArrayList<Double>()
        var k = kLo
        while (k <= kHi) {
            tickVals.add(k * step)
            k++
        }
        val lo = kLo * step
        val hi = kHi * step
        val dp = decimalsForStep(step)
        val nf = NumberFormat.getNumberInstance(Locale("ru")).apply {
            minimumFractionDigits = dp
            maximumFractionDigits = dp
            isGroupingUsed = true
        }
        val labels = tickVals.map { nf.format(it) }
        val maxLabelW = labels.maxOf { priceTextPaint.measureText(it) }
        val plotLeft = leftPad
        val plotRight = (w - rightPad - maxLabelW - 7f * density).coerceAtLeast(plotLeft + 60f * density)
        val plotW = plotRight - plotLeft

        val lastT = points.last().t
        val windowSeconds = windowHours * 3600.0
        val fromT = lastT - windowHours * 3600L

        fun xOf(t: Long): Float =
            plotLeft + plotW * ((t - fromT).toDouble() / windowSeconds).toFloat()

        fun yOf(v: Double): Float =
            plotTop + ((hi - v) / (hi - lo)).toFloat() * plotH

        // --- Сектора по времени (6 секторов: 4ч/2ч/1ч/30мин) ---
        val sectorSec = windowHours * 3600L / 6L
        // Границы секторов, выровненные по МСК
        var tBoundary = ceil(((fromT + tzOffsetSec).toDouble() / sectorSec)).toLong() * sectorSec - tzOffsetSec
        if (tBoundary < fromT) tBoundary += sectorSec
        val sectorBounds = ArrayList<Long>()
        while (tBoundary <= lastT) {
            sectorBounds.add(tBoundary)
            tBoundary += sectorSec
        }
        for (t in sectorBounds) {
            val x = xOf(t)
            canvas.drawLine(x, plotTop, x, plotBottom, sectorLinePaint)
        }

        // --- Горизонтальная сетка и подписи цен ---
        tickVals.forEachIndexed { i, v ->
            val y = yOf(v)
            canvas.drawLine(plotLeft, y, plotRight, y, gridPaint)
            val base = (y + priceTextPaint.textSize * 0.36f)
                .coerceIn(plotTop - 2f * density, plotBottom + 5f * density)
            canvas.drawText(labels[i], w - rightPad, base, priceTextPaint)
        }

        // --- Область графика ---
        val lineColor = if (up) Color.parseColor("#35D07F") else Color.parseColor("#FF6B6B")
        val r = Color.red(lineColor)
        val g = Color.green(lineColor)
        val b = Color.blue(lineColor)
        val fillTop = Color.argb(84, r, g, b)
        val fillBottom = Color.argb(0, r, g, b)

        canvas.save()
        canvas.clipRect(plotLeft, plotTop, plotRight, plotBottom)

        val linePath = Path()
        val fillPath = Path()
        points.forEachIndexed { i, p ->
            val px = xOf(p.t)
            val py = yOf(p.close)
            if (i == 0) {
                linePath.moveTo(px, py)
                fillPath.moveTo(px, plotBottom)
                fillPath.lineTo(px, py)
            } else {
                linePath.lineTo(px, py)
                fillPath.lineTo(px, py)
            }
        }
        fillPath.lineTo(xOf(points.last().t), plotBottom)
        fillPath.close()

        fillPaint.shader = LinearGradient(0f, plotTop, 0f, plotBottom, fillTop, fillBottom, Shader.TileMode.CLAMP)
        canvas.drawPath(fillPath, fillPaint)

        linePaint.color = lineColor
        canvas.drawPath(linePath, linePaint)

        // Текущая точка
        val lastX = xOf(points.last().t).coerceIn(plotLeft + 4f * density, plotRight - 4f * density)
        val lastY = yOf(points.last().close).coerceIn(plotTop, plotBottom)
        dotHalo.color = Color.argb(56, r, g, b)
        canvas.drawCircle(lastX, lastY, 7f * density, dotHalo)
        canvas.drawCircle(lastX, lastY, 3.4f * density, dotFill)
        dotRing.color = lineColor
        canvas.drawCircle(lastX, lastY, 3.4f * density, dotRing)
        canvas.restore()

        // --- Граница закрытия торгов ---
        var prevLabelRight = -1e9f
        for (bt in closeBoundaries) {
            val x = xOf(bt)
            canvas.drawLine(x, plotTop - 3f * density, x, plotBottom, closeLinePaint)
            val label = "ЗАКРЫТИЕ " + timeFmt.format(Date(bt * 1000L))
            val tw = closeTextPaint.measureText(label)
            val padH = 5f * density
            val padV = 2.5f * density
            val boxW = tw + padH * 2f
            val fm = closeTextPaint.fontMetrics
            val textH = fm.descent - fm.ascent
            val boxH = textH + padV * 2f
            var boxLeft = x - boxW / 2f
            boxLeft = boxLeft.coerceIn(plotLeft, (plotRight - boxW).coerceAtLeast(plotLeft))
            if (boxLeft > prevLabelRight + 6f * density) {
                val boxTop = 1f * density
                val rect = RectF(boxLeft, boxTop, boxLeft + boxW, boxTop + boxH)
                canvas.drawRoundRect(rect, 5f * density, 5f * density, closeLabelBgPaint)
                val baseline = boxTop + padV - fm.ascent
                canvas.drawText(label, boxLeft + padH, baseline, closeTextPaint)
                prevLabelRight = boxLeft + boxW
            }
        }

        // --- Подписи времени секторов (МСК) ---
        val baseline = plotBottom + 15f * density
        val halfLabel = timeTextPaint.measureText("00:00") / 2f
        for (t in sectorBounds) {
            val x = xOf(t).coerceIn(plotLeft + halfLabel, plotRight - halfLabel)
            canvas.drawText(timeFmt.format(Date(t * 1000L)), x, baseline, timeTextPaint)
        }
    }
}
