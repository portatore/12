package com.weekendindex.nasdaqtv

import android.animation.ValueAnimator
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
import android.view.animation.DecelerateInterpolator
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
import kotlin.math.min
import kotlin.math.pow

data class CandlePoint(val t: Long, val close: Double, val state: String? = null)

private data class SessionZone(val start: Long, val end: Long, val state: String)

/**
 * Живой линейный график по 5-минутным закрытиям.
 * В API нет OHLC/объёма, поэтому линия с заливкой (без свечей).
 * Окно всегда привязано к «сейчас»: график прокручивается во времени,
 * а последняя точка плавно тянется к текущей цене (обновляется на каждом тике котировки).
 * Показывает последние N часов (24/12/6/3), 6 временных секторов,
 * подложку торговых сессий, уровни уведомлений, границу закрытия торгов,
 * динамическую шкалу с гистерезисом и «бирку» текущей цены в колонке шкалы.
 */
class ChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var allPoints: List<CandlePoint> = emptyList()
    private var points: List<CandlePoint> = emptyList()
    private var closeBoundaries: List<Long> = emptyList()
    private var zones: List<SessionZone> = emptyList()
    private var windowHours = 24
    private var up = true
    private var hasData = false
    private var hasAnyData = false
    private var liveTarget: Double? = null
    private var liveShown: Double? = null
    private var liveAnimator: ValueAnimator? = null
    private var alertAbove: Double? = null
    private var alertBelow: Double? = null
    private var windowFrom = 0L
    private var windowTo = 0L

    // Гистерезис шкалы: не пересчитываем деления на каждом тике, чтобы ось не «дёргалась»
    private var axisValid = false
    private var axisLo = 0.0
    private var axisHi = 0.0
    private var axisStep = 0.0
    private var axisKLo = 0L
    private var axisKHi = 0L
    private var axisPlotH = 0f

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#12FFFFFF")
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
    }
    private val sectorLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1AFFFFFF")
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
    }
    private val zonePrePaint = Paint().apply {
        color = Color.parseColor("#127FA9FF")
        style = Paint.Style.FILL
    }
    private val zoneRthPaint = Paint().apply {
        color = Color.parseColor("#1234D399")
        style = Paint.Style.FILL
    }
    private val zoneAfterPaint = Paint().apply {
        color = Color.parseColor("#12F5C15C")
        style = Paint.Style.FILL
    }
    private val zoneTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 8.5f * scaledDensity
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.12f
        textAlign = Paint.Align.LEFT
    }
    private val closeLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E8B44C")
        strokeWidth = 1.5f * density
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(5f * density, 4f * density), 0f)
    }
    private val closeLabelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F00A1016")
        style = Paint.Style.FILL
    }
    private val closeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F0C470")
        textSize = 10f * scaledDensity
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.06f
        fontFeatureSettings = "tnum"
    }
    private val alertLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(4f * density, 4f * density), 0f)
    }
    private val alertBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E60C131B")
        style = Paint.Style.FILL
    }
    private val alertBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
    }
    private val alertTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9.5f * scaledDensity
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.05f
        fontFeatureSettings = "tnum"
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 2.6f * density
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(3f * density, 4f * density), 0f)
    }
    private val tagBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val tagTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#06120C")
        textSize = 10.5f * scaledDensity
        typeface = Typeface.DEFAULT_BOLD
        fontFeatureSettings = "tnum"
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
        color = Color.parseColor("#7E93A7")
        textSize = 10.5f * scaledDensity
        textAlign = Paint.Align.RIGHT
        fontFeatureSettings = "tnum"
    }
    private val timeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#71869A")
        textSize = 10.5f * scaledDensity
        textAlign = Paint.Align.CENTER
        fontFeatureSettings = "tnum"
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8A97A5")
        textSize = 13f * scaledDensity
        textAlign = Paint.Align.CENTER
    }
    private val timeFmt = SimpleDateFormat("HH:mm", Locale("ru")).apply {
        timeZone = TimeZone.getTimeZone("Europe/Moscow")
    }
    private val tzOffsetSec = 3 * 3600L // МСК = UTC+3 (без перехода на летнее время)

    fun setWindowHours(hours: Int) {
        val h = if (hours == 3 || hours == 6 || hours == 12) hours else 24
        if (h == windowHours) return
        windowHours = h
        axisValid = false
        rebuild()
        invalidate()
    }

    /** Принимает точки (t в секундах, state — rth/pre/after/closed). */
    fun setData(list: List<CandlePoint>) {
        allPoints = list.sortedBy { it.t }
        hasAnyData = allPoints.isNotEmpty()
        rebuild()
        invalidate()
    }

    /** Уровни уведомлений «выше» / «ниже» — рисуются пунктиром на графике. */
    fun setAlertLevels(above: Double?, below: Double?) {
        if (above == alertAbove && below == alertBelow) return
        alertAbove = above
        alertBelow = below
        invalidate()
    }

    /** Текущая цена: линия плавно «дотягивается» до неё между обновлениями свечей. */
    fun setLive(price: Double?) {
        val now = System.currentTimeMillis() / 1000L
        val p = if (price != null && price > 0.0) price else null
        if (p == liveTarget && now == windowTo) return
        liveTarget = p
        val oldAnim = liveAnimator
        liveAnimator = null
        oldAnim?.cancel()

        if (p == null) {
            liveShown = null
            rebuild()
            invalidate()
            return
        }
        val from = liveShown
        val canAnimate = isAttachedToWindow && from != null && from > 0.0 && from != p &&
            abs(p - from) / from < 0.05
        if (!canAnimate) {
            liveShown = p
            rebuild()
            invalidate()
            return
        }
        val anim = ValueAnimator.ofFloat(from!!.toFloat(), p.toFloat()).apply {
            duration = 550L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                liveShown = (it.animatedValue as Float).toDouble()
                rebuild()
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (liveAnimator === animation) {
                        liveAnimator = null
                        liveShown = liveTarget
                        rebuild()
                        invalidate()
                    }
                }
            })
        }
        liveAnimator = anim
        anim.start()
    }

    fun clear() {
        liveAnimator?.cancel()
        liveAnimator = null
        allPoints = emptyList()
        points = emptyList()
        closeBoundaries = emptyList()
        zones = emptyList()
        hasData = false
        hasAnyData = false
        liveTarget = null
        liveShown = null
        axisValid = false
        invalidate()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        liveAnimator?.cancel()
        liveAnimator = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        axisValid = false
    }

    private fun rebuild() {
        val nowSec = System.currentTimeMillis() / 1000L
        if (allPoints.size < 2) {
            points = emptyList()
            closeBoundaries = emptyList()
            zones = emptyList()
            hasData = false
            windowFrom = nowSec - windowHours * 3600L
            windowTo = nowSec
            return
        }
        val lastCandle = allPoints.last()
        val toT = max(nowSec, lastCandle.t)
        val fromT = toT - windowHours * 3600L
        windowFrom = fromT
        windowTo = toT

        val filtered = allPoints.filter { it.t in fromT..toT }
        val lp = liveShown
        // Дотягиваем линию до текущей цены, только если данные свежие (не «висят» с закрытия)
        val extend = lp != null && lp > 0.0 && (toT - lastCandle.t) in 0..900L
        points = if (extend && lp != null) filtered + CandlePoint(toT, lp, lastCandle.state) else filtered
        hasData = points.size >= 2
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
        closeBoundaries = bounds.filter { it in fromT..toT }

        // Зоны торговых сессий (pre / rth / after) в пределах окна
        val z = ArrayList<SessionZone>()
        val lastState = lastCandle.state?.lowercase(Locale.US)
        for (i in allPoints.indices) {
            val cur = allPoints[i]
            val st = cur.state?.lowercase(Locale.US) ?: continue
            if (st != "pre" && st != "rth" && st != "after") continue
            val segStart = max(cur.t, fromT)
            val defaultEnd = if (i + 1 < allPoints.size) allPoints[i + 1].t else cur.t + 300L
            val segEnd = min(
                if (i == allPoints.lastIndex && extend && st == lastState) toT else defaultEnd,
                toT
            )
            if (segEnd <= segStart) continue
            val lastZ = z.lastOrNull()
            if (lastZ != null && lastZ.state == st && lastZ.end == segStart) {
                z[z.size - 1] = lastZ.copy(end = segEnd)
            } else {
                z.add(SessionZone(segStart, segEnd, st))
            }
        }
        zones = z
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

    private fun fmtAlert(v: Double): String {
        val isInt = abs(v - Math.round(v).toDouble()) < 0.005
        val nf = NumberFormat.getNumberInstance(Locale("ru")).apply {
            minimumFractionDigits = if (isInt) 0 else 2
            maximumFractionDigits = if (isInt) 0 else 2
            isGroupingUsed = true
        }
        return nf.format(v)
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
            val msg = if (hasAnyData) "Нет данных за период" else "Загрузка графика…"
            canvas.drawText(msg, w / 2f, h / 2f, emptyPaint)
            return
        }

        // --- Шкала цен: «круглый» шаг + гистерезис, чтобы ось не дёргалась на каждом тике ---
        val minV = points.minOf { it.close }
        val maxV = points.maxOf { it.close }
        val plotH = plotBottom - plotTop
        val reuseAxis = axisValid && abs(plotH - axisPlotH) < 1f &&
            minV >= axisLo + axisStep * 0.05 && maxV <= axisHi - axisStep * 0.05 &&
            (maxV - minV) >= (axisHi - axisLo) * 0.5
        if (!reuseAxis) {
            val rawSpan = maxV - minV
            val targetTicks = (plotH / (32f * density)).toInt().coerceIn(3, 7)
            val spanForStep = if (rawSpan > 0.0) rawSpan else max(abs(maxV) * 0.002, 1e-6)
            val step = niceStep(spanForStep * 1.1 / (targetTicks - 1))
            var kLo = floor(minV / step).toLong()
            var kHi = ceil(maxV / step).toLong()
            if (kHi <= kLo) kHi = kLo + 1
            if (maxV - kHi * step > -step * 0.08) kHi += 1
            if (kLo * step - minV > -step * 0.08) kLo -= 1
            axisStep = step
            axisKLo = kLo
            axisKHi = kHi
            axisLo = kLo * step
            axisHi = kHi * step
            axisPlotH = plotH
            axisValid = true
        }
        val step = axisStep
        val kLo = axisKLo
        val kHi = axisKHi
        val lo = axisLo
        val hi = axisHi
        val tickVals = ArrayList<Double>()
        var k = kLo
        while (k <= kHi) {
            tickVals.add(k * step)
            k++
        }
        val dp = decimalsForStep(step)
        val nf = NumberFormat.getNumberInstance(Locale("ru")).apply {
            minimumFractionDigits = dp
            maximumFractionDigits = dp
            isGroupingUsed = true
        }
        val labels = tickVals.map { nf.format(it) }
        val maxLabelW = labels.maxOf { priceTextPaint.measureText(it) }

        // --- «Бирка» текущей цены: живёт в колонке шкалы, а не поверх графика ---
        val lastP = points.last()
        val tagDp = when {
            abs(lastP.close) >= 1.0 -> 2
            abs(lastP.close) >= 0.01 -> 4
            else -> 6
        }
        val tagFmt = NumberFormat.getNumberInstance(Locale("ru")).apply {
            minimumFractionDigits = tagDp
            maximumFractionDigits = tagDp
            isGroupingUsed = true
        }
        val tagTxt = tagFmt.format(lastP.close)
        val tagPadH = 5f * density
        val tagPadV = 2.5f * density
        val fmTag = tagTextPaint.fontMetrics
        val tagH = (fmTag.descent - fmTag.ascent) + tagPadV * 2f
        val tagW = tagTextPaint.measureText(tagTxt) + tagPadH * 2f
        val axisGap = 7f * density

        val plotLeft = leftPad
        // Колонка шкалы должна вмещать и подписи цен, и «бирку» текущей цены
        val axisW = maxOf(maxLabelW, tagW)
        val plotRight = (w - rightPad - axisW - axisGap).coerceAtLeast(plotLeft + 60f * density)
        val plotW = plotRight - plotLeft

        val fromT = windowFrom
        val windowSeconds = (windowTo - windowFrom).toDouble().coerceAtLeast(1.0)

        fun xOf(t: Long): Float =
            plotLeft + plotW * ((t - fromT).toDouble() / windowSeconds).toFloat()

        fun yOf(v: Double): Float =
            plotTop + ((hi - v) / (hi - lo)).toFloat() * plotH

        val lastX = xOf(lastP.t).coerceIn(plotLeft, plotRight)
        val lastY = yOf(lastP.close).coerceIn(plotTop, plotBottom)
        val tagTop = (lastY - tagH / 2f).coerceIn(plotTop, (plotBottom - tagH).coerceAtLeast(plotTop))
        val tagCenterY = tagTop + tagH / 2f

        // --- Подложка торговых сессий: пре-маркет / торги / после сессии ---
        canvas.save()
        canvas.clipRect(plotLeft, plotTop, plotRight, plotBottom)
        for (z in zones) {
            val x1 = xOf(z.start).coerceIn(plotLeft, plotRight)
            val x2 = xOf(z.end).coerceIn(plotLeft, plotRight)
            if (x2 - x1 < 1f) continue
            val zp = when (z.state) {
                "pre" -> zonePrePaint
                "rth" -> zoneRthPaint
                "after" -> zoneAfterPaint
                else -> continue
            }
            canvas.drawRect(x1, plotTop, x2, plotBottom, zp)
            val labelLines = when (z.state) {
                "pre" -> arrayOf("ПРЕ-", "МАРКЕТ")
                "rth" -> arrayOf("ТОРГИ")
                else -> arrayOf("ПОСЛЕ", "СЕССИИ")
            }
            zoneTextPaint.color = when (z.state) {
                "pre" -> Color.argb(150, 143, 182, 232)
                "rth" -> Color.argb(150, 122, 221, 181)
                else -> Color.argb(150, 217, 190, 138)
            }
            val availW = x2 - x1 - 8f * density
            val fullW = zoneTextPaint.measureText(labelLines.joinToString(" "))
            val leftX = x1 + 4f * density
            if (availW >= fullW) {
                canvas.drawText(labelLines.joinToString(" "), leftX, plotTop + 13f * density, zoneTextPaint)
            } else {
                val widest = labelLines.maxOf { zoneTextPaint.measureText(it) }
                if (labelLines.size > 1 && availW >= widest) {
                    labelLines.forEachIndexed { li, line ->
                        canvas.drawText(line, leftX, plotTop + (13f + li * 10f) * density, zoneTextPaint)
                    }
                }
            }
        }
        canvas.restore()

        // --- Сектора по времени (6 секторов: 4ч/2ч/1ч/30мин) ---
        val sectorSec = windowHours * 3600L / 6L
        var tBoundary = ceil(((fromT + tzOffsetSec).toDouble() / sectorSec)).toLong() * sectorSec - tzOffsetSec
        if (tBoundary < fromT) tBoundary += sectorSec
        val sectorBounds = ArrayList<Long>()
        while (tBoundary <= windowTo) {
            sectorBounds.add(tBoundary)
            tBoundary += sectorSec
        }
        for (t in sectorBounds) {
            val x = xOf(t)
            canvas.drawLine(x, plotTop, x, plotBottom, sectorLinePaint)
        }

        // --- Горизонтальная сетка и подписи цен (подпись, на месте которой стоит бирка, скрываем) ---
        val skipRadius = tagH / 2f + priceTextPaint.textSize * 0.8f
        tickVals.forEachIndexed { i, v ->
            val y = yOf(v)
            canvas.drawLine(plotLeft, y, plotRight, y, gridPaint)
            if (abs(y - tagCenterY) > skipRadius) {
                val base = (y + priceTextPaint.textSize * 0.36f)
                    .coerceIn(plotTop - 2f * density, plotBottom + 5f * density)
                canvas.drawText(labels[i], w - rightPad, base, priceTextPaint)
            }
        }

        // --- Область графика ---
        val lineColor = if (up) Color.parseColor("#34D399") else Color.parseColor("#FF5D6C")
        val r = Color.red(lineColor)
        val g = Color.green(lineColor)
        val b = Color.blue(lineColor)
        val fillTop = Color.argb(88, r, g, b)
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
        canvas.restore()

        // --- Уровни уведомлений (выше / ниже) ---
        val alertLevels = arrayOf(
            Triple(alertAbove, "ВЫШЕ", Color.parseColor("#34D399")),
            Triple(alertBelow, "НИЖЕ", Color.parseColor("#FF5D6C"))
        )
        for ((lvl, prefix, col) in alertLevels) {
            if (lvl == null || lvl <= 0.0 || lvl < lo || lvl > hi) continue
            val ay = yOf(lvl)
            val ar = Color.red(col)
            val ag = Color.green(col)
            val ab = Color.blue(col)
            alertLinePaint.color = Color.argb(170, ar, ag, ab)
            canvas.drawLine(plotLeft, ay, plotRight, ay, alertLinePaint)

            val ltxt = prefix + " " + fmtAlert(lvl)
            val apH = 5f * density
            val apV = 2.5f * density
            val afm = alertTextPaint.fontMetrics
            val aH = (afm.descent - afm.ascent) + apV * 2f
            val aW = alertTextPaint.measureText(ltxt) + apH * 2f
            val aLeft = plotLeft + 4f * density
            val aTop = if (ay - aH - 4f * density >= plotTop) {
                ay - aH - 4f * density
            } else {
                (ay + 4f * density).coerceAtMost((plotBottom - aH).coerceAtLeast(plotTop))
            }
            val aRect = RectF(aLeft, aTop, aLeft + aW, aTop + aH)
            canvas.drawRoundRect(aRect, 4f * density, 4f * density, alertBgPaint)
            alertBorderPaint.color = Color.argb(150, ar, ag, ab)
            canvas.drawRoundRect(aRect, 4f * density, 4f * density, alertBorderPaint)
            alertTextPaint.color = col
            canvas.drawText(ltxt, aLeft + apH, aTop + apV - afm.ascent, alertTextPaint)
        }

        // --- Пунктирная направляющая от последней точки к шкале ---
        guidePaint.color = Color.argb(70, r, g, b)
        canvas.drawLine(lastX, lastY, plotRight, lastY, guidePaint)

        // --- Точка на конце линии (видна, т.к. бирка больше её не закрывает) ---
        val dotX = lastX.coerceIn(plotLeft + 6f * density, plotRight)
        dotHalo.color = Color.argb(56, r, g, b)
        canvas.drawCircle(dotX, lastY, 7f * density, dotHalo)
        canvas.drawCircle(dotX, lastY, 3.4f * density, dotFill)
        dotRing.color = lineColor
        canvas.drawCircle(dotX, lastY, 3.4f * density, dotRing)

        // --- «Бирка» текущей цены в колонке шкалы (справа от поля графика) ---
        val tagLeft = w - rightPad - tagW
        tagBgPaint.color = Color.argb(246, r, g, b)
        val tagRect = RectF(tagLeft, tagTop, tagLeft + tagW, tagTop + tagH)
        canvas.drawRoundRect(tagRect, 4f * density, 4f * density, tagBgPaint)
        canvas.drawText(tagTxt, tagLeft + tagPadH, tagTop + tagPadV - fmTag.ascent, tagTextPaint)

        // --- Граница закрытия торгов ---
        var prevLabelRight = -1e9f
        for (bt in closeBoundaries) {
            val x = xOf(bt)
            canvas.drawLine(x, plotTop - 3f * density, x, plotBottom, closeLinePaint)
            val label = "ЗАКРЫТИЕ " + timeFmt.format(Date(bt * 1000L))
            val tw = closeTextPaint.measureText(label)
            val bPadH = 5f * density
            val bPadV = 2.5f * density
            val boxW = tw + bPadH * 2f
            val fm = closeTextPaint.fontMetrics
            val textH = fm.descent - fm.ascent
            val boxH = textH + bPadV * 2f
            var boxLeft = x - boxW / 2f
            boxLeft = boxLeft.coerceIn(plotLeft, (plotRight - boxW).coerceAtLeast(plotLeft))
            if (boxLeft > prevLabelRight + 6f * density) {
                val boxTop = 1f * density
                val rect = RectF(boxLeft, boxTop, boxLeft + boxW, boxTop + boxH)
                canvas.drawRoundRect(rect, 5f * density, 5f * density, closeLabelBgPaint)
                val baseline = boxTop + bPadV - fm.ascent
                canvas.drawText(label, boxLeft + bPadH, baseline, closeTextPaint)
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
