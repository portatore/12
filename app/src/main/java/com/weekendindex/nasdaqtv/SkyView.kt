package com.weekendindex.nasdaqtv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.View
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Живое звёздное небо: реальное положение звёзд на текущий момент.
 * - Каталог 118 216 звёзд до 13,8-й величины (assets/stars_full.bin, на основе HYG / d3-celestial)
 *   + линии созвездий (assets/const_lines.dat).
 * - Местное звёздное время = гринвичское звёздное время (по UTC) + долгота наблюдателя.
 *   Наблюдатель определяется по часовому поясу устройства (для России — координаты
 *   соответствующего часового пояса; для МСК это Москва, 55.75° с.ш., 37.62° в.д.).
 * - Проекция: взгляд на юг, горизонт у нижнего края; небо медленно вращается
 *   в реальном темпе (1 секунда = 1 секунда, звёздные сутки 23ч56м).
 * - Млечный Путь рисуется мягкой подложкой по галактическим координатам.
 */
class SkyView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private class StarGroup(val vec: FloatArray) {
        val count = vec.size / 3
        val screen = FloatArray(count * 2)
    }

    private val density = resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())

    private var attached = false

    private var loaded = false
    private var groups: Array<StarGroup> = emptyArray()
    private var brightVec = FloatArray(0)   // x,y,z на звезду
    private var brightMag = FloatArray(0)
    private var brightColor = IntArray(0)
    private var lineA = FloatArray(0)       // x,y,z начала отрезков созвездий
    private var lineB = FloatArray(0)

    private val tanHalfH = tan(Math.toRadians(52.0)).toFloat() // горизонтальный обзор ~104°
    private val cameraAlt0 = Math.toRadians(36.0)              // центр взгляда: юг, 36° над горизонтом

    // Камера в экваториальных координатах (J2000)
    private val rightEq = FloatArray(3)
    private val upEq = FloatArray(3)
    private val fwdEq = FloatArray(3)
    private val zenithEq = FloatArray(3)

    private var lastW = 0f
    private var lastH = 0f

    // Галактическая система координат (для полосы Млечного Пути)
    private val galNgp: FloatArray = eqUnit(192.85948, 27.12825)
    private val galX: FloatArray = run {
        val gc = eqUnit(266.40500, -28.93617)
        val d = gc[0] * galNgp[0] + gc[1] * galNgp[1] + gc[2] * galNgp[2]
        val v = floatArrayOf(gc[0] - galNgp[0] * d, gc[1] - galNgp[1] * d, gc[2] - galNgp[2] * d)
        val n = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        if (n > 1e-6f) floatArrayOf(v[0] / n, v[1] / n, v[2] / n) else floatArrayOf(1f, 0f, 0f)
    }
    private val galY: FloatArray = run {
        floatArrayOf(
            galNgp[1] * galX[2] - galNgp[2] * galX[1],
            galNgp[2] * galX[0] - galNgp[0] * galX[2],
            galNgp[0] * galX[1] - galNgp[1] * galX[0]
        )
    }

    // Цвета звёзд по показателю B-V: голубовато-белые, белые, тёплые, оранжевые
    private val colorRgb = arrayOf(
        intArrayOf(201, 216, 255),
        intArrayOf(242, 246, 255),
        intArrayOf(255, 244, 224),
        intArrayOf(255, 214, 168)
    )
    // 8 классов яркости (от 2,6 до 13,8 зв. вел.) × 4 цвета
    private val sizeRadiiDp = floatArrayOf(2.35f, 1.65f, 1.12f, 0.88f, 0.74f, 0.65f, 0.58f, 0.52f)
    private val sizeAlphas = intArrayOf(250, 210, 155, 112, 82, 60, 44, 32)

    private val groupPaints: Array<Paint> = Array(sizeRadiiDp.size * 4) { gi ->
        val sizeCls = gi / 4
        val col = gi % 4
        val c = colorRgb[col]
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = sizeRadiiDp[sizeCls] * density
            color = Color.argb(sizeAlphas[sizeCls], c[0], c[1], c[2])
        }
    }
    private val brightHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val brightCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.8f * density
        color = Color.argb(60, 168, 196, 240)
    }
    private val linePath = Path()

    private val bgPaint = Paint()
    private val horizonPaint = Paint()
    private val glowDrawPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    // Млечный Путь: текстура 384×216, растягивается с билинейной фильтрацией
    private var glowBmp: Bitmap? = null
    private var glowPixels: IntArray? = null
    private var glowReady = false
    private var lastGlowSec = -1000L

    private val ticker = object : Runnable {
        override fun run() {
            if (!attached) return
            if (visibility == VISIBLE) tickNow()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        attached = false
        handler.removeCallbacks(ticker)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) setupShaders(w.toFloat(), h.toFloat())
    }

    private fun setupShaders(w: Float, h: Float) {
        bgPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(Color.parseColor("#04070E"), Color.parseColor("#07101D"), Color.parseColor("#0D1A2B")),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )
        horizonPaint.shader = RadialGradient(
            w * 0.5f, h * 1.06f, h * 0.66f,
            intArrayOf(Color.argb(64, 60, 92, 138), Color.argb(0, 0, 0, 0)),
            null,
            Shader.TileMode.CLAMP
        )
    }

    private fun tickNow() {
        if (visibility != VISIBLE) return
        if (!loaded) ensureLoaded()
        val now = System.currentTimeMillis()
        updateCamera(now)
        val sec = now / 1000L
        if (!glowReady || abs(sec - lastGlowSec) >= 12L) {
            rebuildGlow()
            lastGlowSec = sec
            glowReady = true
        }
        invalidate()
    }

    private fun eqUnit(raDeg: Double, decDeg: Double): FloatArray {
        val ra = Math.toRadians(raDeg)
        val dec = Math.toRadians(decDeg)
        val cd = cos(dec)
        return floatArrayOf((cd * cos(ra)).toFloat(), (cd * sin(ra)).toFloat(), sin(dec).toFloat())
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val nCls = sizeRadiiDp.size
        val lists = Array(nCls * 4) { ArrayList<Float>(1024) }
        val bx = ArrayList<Float>()
        val by = ArrayList<Float>()
        val bz = ArrayList<Float>()
        val bm = ArrayList<Float>()
        val bc = ArrayList<Int>()
        try {
            // Бинарный каталог: int32 count, далее записи <float ra°, float dec°, int16 mag×100, int16 bv×100>
            val bytes = context.assets.open("stars_full.bin").use { it.readBytes() }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val count = buf.int
            for (i in 0 until count) {
                val raDeg = buf.float.toDouble()
                val decDeg = buf.float.toDouble()
                val mag = buf.short / 100f
                val bv = buf.short / 100f
                val ra = Math.toRadians(raDeg)
                val dec = Math.toRadians(decDeg)
                val cd = cos(dec)
                val x = (cd * cos(ra)).toFloat()
                val y = (cd * sin(ra)).toFloat()
                val z = sin(dec).toFloat()
                val col = when {
                    bv < -0.05f -> 0
                    bv < 0.35f -> 1
                    bv < 0.85f -> 2
                    else -> 3
                }
                if (mag < 1.2f) {
                    bx.add(x); by.add(y); bz.add(z); bm.add(mag); bc.add(col)
                } else {
                    val sc = when {
                        mag < 2.6f -> 0
                        mag < 3.9f -> 1
                        mag < 5.1f -> 2
                        mag < 6.3f -> 3
                        mag < 7.5f -> 4
                        mag < 8.8f -> 5
                        mag < 10.2f -> 6
                        else -> 7
                    }
                    val list = lists[sc * 4 + col]
                    list.add(x); list.add(y); list.add(z)
                }
            }
        } catch (_: Exception) {
        }
        groups = Array(nCls * 4) { StarGroup(lists[it].toFloatArray()) }
        val bn = bx.size
        brightVec = FloatArray(bn * 3)
        brightMag = FloatArray(bn)
        brightColor = IntArray(bn)
        for (i in 0 until bn) {
            brightVec[i * 3] = bx[i]
            brightVec[i * 3 + 1] = by[i]
            brightVec[i * 3 + 2] = bz[i]
            brightMag[i] = bm[i]
            brightColor[i] = bc[i]
        }

        val a = ArrayList<Float>()
        val b = ArrayList<Float>()
        try {
            context.assets.open("const_lines.dat").bufferedReader().useLines { seq ->
                seq.forEach { raw ->
                    val line = raw.trim()
                    if (line.isEmpty()) return@forEach
                    val p = line.split(' ')
                    if (p.size < 4) return@forEach
                    addVec(a, p[0].toFloat(), p[1].toFloat())
                    addVec(b, p[2].toFloat(), p[3].toFloat())
                }
            }
        } catch (_: Exception) {
        }
        lineA = a.toFloatArray()
        lineB = b.toFloatArray()
    }

    private fun addVec(out: ArrayList<Float>, raDeg: Float, decDeg: Float) {
        val ra = Math.toRadians(raDeg.toDouble())
        val dec = Math.toRadians(decDeg.toDouble())
        val cd = cos(dec)
        out.add((cd * cos(ra)).toFloat())
        out.add((cd * sin(ra)).toFloat())
        out.add(sin(dec).toFloat())
    }

    /** Наблюдатель по часовому поясу устройства: (широта, долгота) в градусах. */
    private fun observer(nowMs: Long): DoubleArray {
        val tz = TimeZone.getDefault()
        val offH = tz.getOffset(nowMs) / 3600000.0
        val off = Math.round(offH).toInt()
        return when (off) {
            2 -> doubleArrayOf(54.71, 20.51)    // Калининград
            3 -> doubleArrayOf(55.75, 37.62)    // Москва
            4 -> doubleArrayOf(53.20, 50.15)    // Самара
            5 -> doubleArrayOf(56.84, 60.61)    // Екатеринбург
            6 -> doubleArrayOf(55.03, 82.92)    // Новосибирск
            7 -> doubleArrayOf(56.01, 92.87)    // Красноярск
            8 -> doubleArrayOf(52.29, 104.30)   // Иркутск
            9 -> doubleArrayOf(62.03, 129.73)   // Якутск
            10 -> doubleArrayOf(43.12, 131.89)  // Владивосток
            11 -> doubleArrayOf(59.56, 150.80)  // Магадан
            12 -> doubleArrayOf(53.02, 158.65)  // Петропавловск-Камчатский
            else -> doubleArrayOf(55.75, off * 15.0)
        }
    }

    private fun updateCamera(nowMs: Long) {
        val obs = observer(nowMs)
        val lat = Math.toRadians(obs[0])
        val lonDeg = obs[1]

        // Гринвичское звёздное время (градусы), затем местное звёздное время
        val unixSec = nowMs / 1000.0
        val d = unixSec / 86400.0 + 2440587.5 - 2451545.0
        val gmst = (280.46061837 + 360.98564736629 * d) % 360.0
        val lst = Math.toRadians(((gmst + lonDeg) % 360.0 + 360.0) % 360.0)

        val sinP = sin(lat)
        val cosP = cos(lat)
        val sinT = sin(lst)
        val cosT = cos(lst)

        // Локальный базис (восток, север, зенит) в экваториальных координатах
        val ex = -sinT
        val ey = cosT
        val nx = -sinP * cosT
        val ny = -sinP * sinT
        val nz = cosP
        val ux = cosP * cosT
        val uy = cosP * sinT
        val uz = sinP

        zenithEq[0] = ux.toFloat(); zenithEq[1] = uy.toFloat(); zenithEq[2] = uz.toFloat()

        // Камера смотрит на юг под углом cameraAlt0 к горизонту
        val fn = -cos(cameraAlt0)
        val fu = sin(cameraAlt0)
        // right = запад (-восток); up = fu*север - fn*зенит
        rightEq[0] = -ex.toFloat(); rightEq[1] = -ey.toFloat(); rightEq[2] = 0f
        upEq[0] = (fu * nx - fn * ux).toFloat()
        upEq[1] = (fu * ny - fn * uy).toFloat()
        upEq[2] = (fu * nz - fn * uz).toFloat()
        fwdEq[0] = (fn * nx + fu * ux).toFloat()
        fwdEq[1] = (fn * ny + fu * uy).toFloat()
        fwdEq[2] = (fn * nz + fu * uz).toFloat()
    }

    private fun rebuildGlow() {
        val gw = 384
        val gh = 216
        if (glowBmp == null) glowBmp = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888)
        if (glowPixels == null) glowPixels = IntArray(gw * gh)
        val px = glowPixels ?: return
        val tanHalfV = tanHalfH * gh.toFloat() / gw.toFloat()
        var idx = 0
        for (gy in 0 until gh) {
            val yn = (1f - (gy + 0.5f) / gh * 2f) * tanHalfV
            for (gx in 0 until gw) {
                val xn = ((gx + 0.5f) / gw * 2f - 1f) * tanHalfH
                var vx = fwdEq[0] + rightEq[0] * xn + upEq[0] * yn
                var vy = fwdEq[1] + rightEq[1] * xn + upEq[1] * yn
                var vz = fwdEq[2] + rightEq[2] * xn + upEq[2] * yn
                val inv = 1f / sqrt(vx * vx + vy * vy + vz * vz)
                vx *= inv; vy *= inv; vz *= inv
                val alt = vx * zenithEq[0] + vy * zenithEq[1] + vz * zenithEq[2]
                if (alt < -0.015f) {
                    px[idx++] = 0
                    continue
                }
                val sinB = (vx * galNgp[0] + vy * galNgp[1] + vz * galNgp[2]).coerceIn(-1f, 1f)
                val b = asin(sinB.toDouble()).toFloat()
                val l = Math.atan2(
                    (vx * galY[0] + vy * galY[1] + vz * galY[2]).toDouble(),
                    (vx * galX[0] + vy * galX[1] + vz * galX[2]).toDouble()
                ).toFloat()
                val bulge = exp(-((l / 0.85f) * (l / 0.85f)))
                val band = exp(-((b / 0.16f) * (b / 0.16f))) * (0.42f + 0.58f * bulge)
                val halo = exp(-((b / 0.42f) * (b / 0.42f))) * 0.22f
                var g = band + halo
                val db = (b - 0.015f) / 0.035f
                val rift = exp(-(db * db)) * (0.35f + 0.65f * bulge)
                g *= (1f - 0.5f * rift)
                // Тонкие пылевые прожилки и клочковатая структура звёздных облаков
                val d2 = (b + 0.03f + 0.015f * sin(l * 6.0f)) / 0.022f
                val dust = exp(-(d2 * d2)) * (0.4f + 0.6f * bulge)
                g *= (1f - 0.35f * dust)
                val n1 = sin(l * 9.7f + b * 17.3f + 0.7f) * sin(l * 21.0f - b * 11.0f + 2.1f)
                val n2 = sin(l * 37.0f + b * 29.0f + 4.3f)
                g *= 0.84f + 0.10f * n1 + 0.06f * n2
                g *= 1f + 0.08f * sin(l * 53.0f + b * 41.0f)
                val hf = ((alt + 0.015f) / 0.06f).coerceIn(0f, 1f)
                g *= hf
                if (g < 0.006f) {
                    px[idx++] = 0
                    continue
                }
                val a = (g * 118f).coerceIn(0f, 165f).toInt()
                val r = (188f + 40f * bulge).toInt().coerceIn(0, 255)
                val gg = (200f + 28f * bulge).toInt().coerceIn(0, 255)
                val bb = (238f - 22f * bulge).toInt().coerceIn(0, 255)
                px[idx++] = Color.argb(a, r, gg, bb)
            }
        }
        glowBmp?.setPixels(px, 0, gw, 0, 0, gw, gh)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 10f || h <= 10f) return
        if (w != lastW || h != lastH) {
            lastW = w
            lastH = h
            setupShaders(w, h)
        }
        if (!loaded) ensureLoaded()
        if (!glowReady) {
            val now = System.currentTimeMillis()
            updateCamera(now)
            rebuildGlow()
            lastGlowSec = now / 1000L
            glowReady = true
        }

        val cw = w * 0.5f
        val ch = h * 0.5f
        val focal = cw / tanHalfH

        // 1. Глубокий космос + свечение горизонта
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        canvas.drawRect(0f, 0f, w, h, horizonPaint)

        // 2. Млечный Путь
        glowBmp?.let { canvas.drawBitmap(it, null, RectF(0f, 0f, w, h), glowDrawPaint) }

        // 3. Линии созвездий
        val sc = lineA.size / 3
        if (sc > 0) {
            linePath.reset()
            for (i in 0 until sc) {
                val i3 = i * 3
                val ax = lineA[i3]; val ay = lineA[i3 + 1]; val az = lineA[i3 + 2]
                val bx = lineB[i3]; val by = lineB[i3 + 1]; val bz = lineB[i3 + 2]
                if (ax * zenithEq[0] + ay * zenithEq[1] + az * zenithEq[2] <= 0.02f) continue
                if (bx * zenithEq[0] + by * zenithEq[1] + bz * zenithEq[2] <= 0.02f) continue
                val azc = ax * fwdEq[0] + ay * fwdEq[1] + az * fwdEq[2]
                val bzc = bx * fwdEq[0] + by * fwdEq[1] + bz * fwdEq[2]
                if (azc <= 0.1f || bzc <= 0.1f) continue
                val axc = ax * rightEq[0] + ay * rightEq[1] + az * rightEq[2]
                val ayc = ax * upEq[0] + ay * upEq[1] + az * upEq[2]
                val bxc = bx * rightEq[0] + by * rightEq[1] + bz * rightEq[2]
                val byc = bx * upEq[0] + by * upEq[1] + bz * upEq[2]
                val x1 = cw + axc / azc * focal
                val y1 = ch - ayc / azc * focal
                val x2 = cw + bxc / bzc * focal
                val y2 = ch - byc / bzc * focal
                if ((x1 < -40f && x2 < -40f) || (x1 > w + 40f && x2 > w + 40f) ||
                    (y1 < -40f && y2 < -40f) || (y1 > h + 40f && y2 > h + 40f)
                ) continue
                linePath.moveTo(x1, y1)
                linePath.lineTo(x2, y2)
            }
            canvas.drawPath(linePath, linePaint)
        }

        // 4. Звёзды (кроме ярчайших) — пакетами по цвету и размеру
        val f0 = fwdEq[0]; val f1 = fwdEq[1]; val f2 = fwdEq[2]
        val r0 = rightEq[0]; val r1 = rightEq[1]; val r2 = rightEq[2]
        val u0 = upEq[0]; val u1 = upEq[1]; val u2 = upEq[2]
        val z0 = zenithEq[0]; val z1 = zenithEq[1]; val z2 = zenithEq[2]
        for (gi in 0 until groupPaints.size) {
            val g = groups[gi]
            if (g.count == 0) continue
            val vec = g.vec
            val pts = g.screen
            var n = 0
            var i = 0
            while (i < vec.size) {
                val vx = vec[i]; val vy = vec[i + 1]; val vz = vec[i + 2]
                if (vx * z0 + vy * z1 + vz * z2 > -0.005f) {
                    val zc = vx * f0 + vy * f1 + vz * f2
                    if (zc > 0.08f) {
                        val xc = vx * r0 + vy * r1 + vz * r2
                        val yc = vx * u0 + vy * u1 + vz * u2
                        val sx = cw + xc / zc * focal
                        val sy = ch - yc / zc * focal
                        if (sx > -8f && sx < w + 8f && sy > -8f && sy < h + 8f) {
                            pts[n++] = sx
                            pts[n++] = sy
                        }
                    }
                }
                i += 3
            }
            if (n > 0) canvas.drawPoints(pts, 0, n, groupPaints[gi])
        }

        // 5. Ярчайшие звёзды с мягким гало
        val bn = brightMag.size
        for (i in 0 until bn) {
            val i3 = i * 3
            val vx = brightVec[i3]; val vy = brightVec[i3 + 1]; val vz = brightVec[i3 + 2]
            if (vx * z0 + vy * z1 + vz * z2 <= 0f) continue
            val zc = vx * f0 + vy * f1 + vz * f2
            if (zc <= 0.08f) continue
            val xc = vx * r0 + vy * r1 + vz * r2
            val yc = vx * u0 + vy * u1 + vz * u2
            val sx = cw + xc / zc * focal
            val sy = ch - yc / zc * focal
            if (sx < -20f || sx > w + 20f || sy < -20f || sy > h + 20f) continue
            val c = colorRgb[brightColor[i]]
            val rr = (2.35f - brightMag[i] * 0.55f).coerceIn(1.6f, 3.7f) * density
            brightHaloPaint.color = Color.argb(20, c[0], c[1], c[2])
            canvas.drawCircle(sx, sy, rr * 3.8f, brightHaloPaint)
            brightHaloPaint.color = Color.argb(46, c[0], c[1], c[2])
            canvas.drawCircle(sx, sy, rr * 2.0f, brightHaloPaint)
            brightCorePaint.color = Color.argb(255, c[0], c[1], c[2])
            canvas.drawCircle(sx, sy, rr, brightCorePaint)
        }
    }
}
