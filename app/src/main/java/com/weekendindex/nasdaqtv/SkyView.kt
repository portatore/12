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
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.View
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Живое звёздное небо: реальное положение звёзд на текущий момент.
 * - Каталог 118 216 звёзд до 13,8-й величины (assets/stars_full.bin, на основе HYG / d3-celestial)
 *   + линии созвездий (assets/const_lines.dat).
 * - 110 объектов Мессье (assets/messier.dat), подписи 88 созвездий (assets/constellations.dat),
 *   пять видимых невооружённым глазом планет (Меркурий, Венера, Марс, Юпитер, Сатурн) —
 *   их положение пересчитывается по орбитальным элементам на текущий день.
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

    // Объект Мессье / глубокого космоса
    private class Dso(
        val x: Float, val y: Float, val z: Float,
        val mag: Float,
        val typeCls: Int,          // 0 галактика, 1 туманность, 2 планетарная, 3 остаток сверхновой, 4 рассеянное, 5 шаровое
        val majorRad: Float, val minorRad: Float,
        val angle: Float,
        val label: String,
        val showLabel: Boolean
    )

    // Подпись созвездия (центр по линиям созвездия)
    private class ConstLabel(val x: Float, val y: Float, val z: Float, val name: String)

    // Планета (геоцентрическое направление на текущий день)
    private class Planet(
        val x: Float, val y: Float, val z: Float,
        val name: String, val r: Int, val g: Int, val b: Int, val radiusDp: Float
    )

    // Падающая звезда (метеор)
    private class Meteor(
        val x0: Float, val y0: Float,
        val dx: Float, val dy: Float,
        val len: Float,
        val speed: Float,      // px/ms
        val startMs: Long, val lifeMs: Long,
        val width: Float, val brightness: Float
    )

    // Искусственный спутник
    private class Satellite(
        val x0: Float, val y0: Float,
        val vx: Float, val vy: Float,  // px/ms
        val startMs: Long, val lifeMs: Long
    )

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

    private var dsoList: Array<Dso> = emptyArray()
    private var constList: Array<ConstLabel> = emptyArray()
    private var planets: Array<Planet> = emptyArray()
    private var planetDay = Long.MIN_VALUE
    private val fuzzTex: Array<Bitmap?> = arrayOfNulls(6)
    private val fuzzPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val tmpRect = RectF()
    private val tmpRing = RectF()
    private val labelScratch = RectF()
    private val tmpPt = FloatArray(2)
    private val labelBoxes = ArrayList<RectF>()
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.15f * density
    }
    private val planetHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val planetCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val constellationLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = 10.5f * density
        letterSpacing = 0.16f
        textAlign = Paint.Align.CENTER
        color = Color.argb(112, 166, 192, 226)
        setShadowLayer(3f * density, 0f, 1f * density, Color.argb(170, 0, 0, 0))
    }
    private val planetLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        textSize = 11.5f * density
        letterSpacing = 0.12f
        setShadowLayer(4f * density, 0f, 1.2f * density, Color.argb(220, 0, 0, 0))
    }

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

    // Кэш статичной сцены: небо пересобирается раз в секунду,
    // а метеоры и спутник рисуются плавно поверх готового кадра.
    private var cacheBmp: Bitmap? = null
    private var cacheCanvas: Canvas? = null
    private var cacheDirty = true
    private var lastStaticSec = -1L

    // Метеоры, метеорные потоки и спутники
    private val meteors = ArrayList<Meteor>()
    private var satellite: Satellite? = null
    private var fastUntil = 0L
    private var nextMeteorAt = 0L
    private var nextShowerAt = 0L
    private var nextSatAt = 0L
    private val rand = java.util.Random()
    private val meteorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val meteorHeadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val ticker = object : Runnable {
        override fun run() {
            if (!attached) return
            if (visibility == VISIBLE) tickNow()
            val delay = if (System.currentTimeMillis() < fastUntil) 66L else 1000L
            handler.postDelayed(this, delay)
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
        updatePlanets(now)
        val sec = now / 1000L
        if (sec != lastStaticSec) {
            lastStaticSec = sec
            if (!glowReady || abs(sec - lastGlowSec) >= 12L) {
                rebuildGlow()
                lastGlowSec = sec
                glowReady = true
            }
            scheduleTransients(now)
            cacheDirty = true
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

        // Объекты Мессье: ra°|dec°|mag|тип|большая ось'|малая ось'|угол|подпись
        val ds = ArrayList<Dso>()
        try {
            context.assets.open("messier.dat").bufferedReader(Charsets.UTF_8).useLines { seq ->
                seq.forEach { raw ->
                    val line = raw.trim()
                    if (line.isEmpty()) return@forEach
                    val p = line.split('|')
                    if (p.size < 8) return@forEach
                    val eq = eqUnit(p[0].toDouble(), p[1].toDouble())
                    val typeCls = when (p[3].trim()) {
                        "s", "e", "i" -> 0                  // галактики
                        "sfr", "rn" -> 1                    // эмиссионные туманности
                        "pn" -> 2                           // планетарные туманности
                        "snr" -> 3                          // остатки сверхновых
                        "oc", "pos" -> 4                    // рассеянные скопления и звёздные облака
                        "gc" -> 5                           // шаровые скопления
                        else -> 4
                    }
                    ds.add(
                        Dso(
                            eq[0], eq[1], eq[2],
                            p[2].toFloat(), typeCls,
                            p[4].toFloat(), p[5].toFloat(), p[6].toFloat(),
                            p[7].trim(), true
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        // Сначала подписываем именованные объекты (М31, М42, М45...), затем остальные по яркости
        dsoList = ds.sortedWith(compareBy<Dso>({ if (it.label.contains("·")) 0 else 1 }, { it.mag })).toTypedArray()

        // Центры созвездий: ra°|dec°|название
        val cs = ArrayList<ConstLabel>()
        try {
            context.assets.open("constellations.dat").bufferedReader(Charsets.UTF_8).useLines { seq ->
                seq.forEach { raw ->
                    val line = raw.trim()
                    if (line.isEmpty()) return@forEach
                    val p = line.split('|')
                    if (p.size < 3) return@forEach
                    val eq = eqUnit(p[0].toDouble(), p[1].toDouble())
                    cs.add(ConstLabel(eq[0], eq[1], eq[2], p[2].trim()))
                }
            }
        } catch (_: Exception) {
        }
        constList = cs.toTypedArray()
    }

    /** Проекция направления на экран; true, если объект над горизонтом и перед камерой. tmpPt = (x, y). */
    private fun project(vx: Float, vy: Float, vz: Float, cw: Float, ch: Float, focal: Float): Boolean {
        if (vx * zenithEq[0] + vy * zenithEq[1] + vz * zenithEq[2] <= 0.012f) return false
        val zc = vx * fwdEq[0] + vy * fwdEq[1] + vz * fwdEq[2]
        if (zc <= 0.1f) return false
        val xc = vx * rightEq[0] + vy * rightEq[1] + vz * rightEq[2]
        val yc = vx * upEq[0] + vy * upEq[1] + vz * upEq[2]
        tmpPt[0] = cw + xc / zc * focal
        tmpPt[1] = ch - yc / zc * focal
        return true
    }

    private fun dsoMajorPx(d: Dso, focal: Float): Float {
        val minR = when (d.typeCls) {
            0 -> 5.0f
            1 -> 5.5f
            2 -> 4.0f
            3 -> 4.5f
            4 -> 4.5f
            else -> 5.0f
        } * density
        val majPx = tan(Math.toRadians(d.majorRad / 120.0)).toFloat() * focal
        return max(majPx, minR)
    }

    private fun dsoRatio(d: Dso): Float {
        if (d.majorRad <= 0f) return 1f
        val r = d.minorRad / d.majorRad
        return when (d.typeCls) {
            0 -> r.coerceIn(0.36f, 1f)
            1 -> r.coerceIn(0.65f, 1f)
            else -> 1f
        }
    }

    /** Мягкое пятно объекта: 0 галактика, 1 туманность, 2 планетарная, 3 остаток сверхновой, 4 рассеянное, 5 шаровое. */
    private fun fuzzTexFor(kind: Int): Bitmap {
        fuzzTex[kind]?.let { return it }
        val size = 96
        val px = IntArray(size * size)
        var seed = 0x2545F491L + kind * 7919L
        fun rnd(): Float {
            seed = seed * 6364136223846793005L + 1442695040888963407L
            return ((seed ushr 40) and 0xFFFFFF).toFloat() / 16777215f
        }
        // Сгустки для туманностей
        val blobs = Array(10) {
            floatArrayOf(rnd() * 1.1f - 0.55f, rnd() * 1.1f - 0.55f, 0.15f + rnd() * 0.24f, rnd())
        }
        // Звёздочки для скоплений (нормальное распределение вокруг центра)
        val dots = Array(95) {
            fun g(): Float = ((rnd() + rnd() + rnd()) / 1.5f - 1f) * 0.95f
            floatArrayOf(g(), g(), 0.030f + rnd() * 0.045f, rnd())
        }
        var idx = 0
        for (py in 0 until size) {
            val y = (py + 0.5f) / size * 2f - 1f
            for (pX in 0 until size) {
                val x = (pX + 0.5f) / size * 2f - 1f
                val d = sqrt(x * x + y * y)
                val tEdge = ((1f - d) / 0.3f).coerceIn(0f, 1f)
                val edge = tEdge * tEdge * (3f - 2f * tEdge)
                var a = 0f
                var r = 0f
                var g = 0f
                var b = 0f
                when (kind) {
                    0 -> { // Галактика: яркое тёплое ядро и голубовато-белый диск
                        val disc = exp(-d * 2.7f)
                        val core = exp(-(d / 0.15f) * (d / 0.15f))
                        val ang = atan2(y, x)
                        val arms = 0.82f + 0.18f * sin(ang * 2f + d * 9f)
                        a = (disc * 0.40f * arms + core * 0.85f) * edge
                        val k = (core * 0.85f / (disc * 0.40f + core * 0.85f + 1e-4f)).coerceIn(0f, 1f)
                        r = 196f + 59f * k
                        g = 216f + 33f * k
                        b = 255f - 20f * k
                    }
                    1 -> { // Эмиссионная туманность: розовые и бирюзовые облака с тёмными прожилками
                        var sum = 0f
                        var rr = 0f
                        var gg = 0f
                        var bb = 0f
                        for (bl in blobs) {
                            val dx = x - bl[0]
                            val dy = y - bl[1]
                            val sg = bl[2]
                            val wgt = exp(-(dx * dx + dy * dy) / (sg * sg))
                            val hue = bl[3]
                            if (hue < 0.58f) {
                                rr += wgt * 255f; gg += wgt * 104f; bb += wgt * 172f
                            } else {
                                rr += wgt * 112f; gg += wgt * 208f; bb += wgt * 226f
                            }
                            sum += wgt
                        }
                        val laneArg = (x * 0.72f + y * 0.48f) / 0.13f
                        sum *= 1f - 0.42f * exp(-laneArg * laneArg)
                        if (sum > 0.004f) {
                            a = (sum * 0.56f).coerceAtMost(0.95f) * edge
                            r = rr / sum * 1.08f
                            g = gg / sum * 1.08f
                            b = bb / sum * 1.08f
                        }
                    }
                    2 -> { // Планетарная туманность: бирюзовое кольцо с голубым просветом
                        val ang = atan2(y, x)
                        val ring = exp(-((d - 0.52f) / 0.17f) * ((d - 0.52f) / 0.17f)) *
                            (0.86f + 0.14f * sin(ang * 3f + 1f))
                        val inner = 0.22f * exp(-(d / 0.27f) * (d / 0.27f))
                        a = (ring * 0.82f + inner) * edge
                        val k = (inner / (ring * 0.82f + inner + 1e-4f)).coerceIn(0f, 1f)
                        r = 126f + 52f * k
                        g = 234f - 22f * k
                        b = 204f + 48f * k
                    }
                    3 -> { // Остаток сверхновой: волокнистая оболочка
                        val ang = atan2(y, x)
                        val rad = 0.38f + 0.06f * sin(ang * 3f + 0.4f) + 0.04f * sin(ang * 5f + 1.7f)
                        val ring = exp(-((d - rad) / 0.16f) * ((d - rad) / 0.16f)) *
                            (0.8f + 0.2f * sin(ang * 7f + d * 10f))
                        val fill = 0.18f * exp(-(d / 0.42f) * (d / 0.42f))
                        a = (ring * 0.76f + fill) * edge
                        val k = (fill / (ring * 0.76f + fill + 1e-4f)).coerceIn(0f, 1f)
                        r = 246f - 44f * k
                        g = 172f + 46f * k
                        b = 184f + 56f * k
                    }
                    4 -> { // Рассеянное скопление: россыпь голубовато-белых звёзд
                        var sum = 0.10f * exp(-(d / 0.5f) * (d / 0.5f))
                        var rr = sum * 190f
                        var gg = sum * 214f
                        var bb = sum * 255f
                        for (dt in dots) {
                            val dx = x - dt[0]
                            val dy = y - dt[1]
                            val sg = dt[2]
                            val wgt = exp(-(dx * dx + dy * dy) / (sg * sg))
                            if (wgt > 0.002f) {
                                if (dt[3] < 0.72f) {
                                    rr += wgt * 228f; gg += wgt * 238f; bb += wgt * 255f
                                } else {
                                    rr += wgt * 255f; gg += wgt * 234f; bb += wgt * 206f
                                }
                                sum += wgt
                            }
                        }
                        a = sum.coerceAtMost(1f) * edge
                        r = rr / sum.coerceAtLeast(1e-3f)
                        g = gg / sum.coerceAtLeast(1e-3f)
                        b = bb / sum.coerceAtLeast(1e-3f)
                    }
                    else -> { // Шаровое скопление: плотное ядро и звёздная вуаль
                        val core = exp(-(d / 0.20f) * (d / 0.20f))
                        val halo = exp(-(d / 0.50f) * (d / 0.50f))
                        var sum = core * 0.86f + halo * 0.40f
                        var rr = sum * 255f
                        var gg = sum * 244f
                        var bb = sum * 224f
                        for (dt in dots) {
                            val dx = x - dt[0] * 0.55f
                            val dy = y - dt[1] * 0.55f
                            val sg = dt[2] * 0.9f
                            val wgt = exp(-(dx * dx + dy * dy) / (sg * sg))
                            if (wgt > 0.01f) {
                                rr += wgt * 250f; gg += wgt * 242f; bb += wgt * 228f
                                sum += wgt
                            }
                        }
                        a = sum.coerceAtMost(1f) * edge
                        r = rr / sum.coerceAtLeast(1e-3f)
                        g = gg / sum.coerceAtLeast(1e-3f)
                        b = bb / sum.coerceAtLeast(1e-3f)
                    }
                }
                px[idx++] = if (a < 0.004f) 0 else Color.argb(
                    (a * 255f).toInt().coerceIn(0, 255),
                    r.toInt().coerceIn(0, 255),
                    g.toInt().coerceIn(0, 255),
                    b.toInt().coerceIn(0, 255)
                )
            }
        }
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        bmp.setPixels(px, 0, size, 0, 0, size, size)
        fuzzTex[kind] = bmp
        return bmp
    }

    /** Положения пяти видимых планет на текущий день (геоцентрические единичные векторы, J2000). */
    private fun updatePlanets(nowMs: Long) {
        val day = nowMs / 86400000L
        if (day == planetDay) return
        planetDay = day
        val d = nowMs / 86400000.0 + 2440587.5 - 2451543.5
        val wS = Math.toRadians(282.9404 + 4.70935E-5 * d)
        val eS = 0.016709 - 1.151E-9 * d
        val mS = Math.toRadians(((356.0470 + 0.9856002585 * d) % 360.0 + 360.0) % 360.0)
        var eSAn = mS + eS * sin(mS) * (1.0 + eS * cos(mS))
        repeat(8) {
            eSAn -= (eSAn - eS * sin(eSAn) - mS) / (1.0 - eS * cos(eSAn))
        }
        val xvS = cos(eSAn) - eS
        val yvS = sqrt(1.0 - eS * eS) * sin(eSAn)
        val lonS = Math.atan2(yvS, xvS) + wS
        val rS = sqrt(xvS * xvS + yvS * yvS)
        val xs = rS * cos(lonS)
        val ys = rS * sin(lonS)
        val ecl = Math.toRadians(23.4393 - 3.563E-7 * d)
        val cosEcl = cos(ecl)
        val sinEcl = sin(ecl)

        // N, N', i, i', w, w', a, e, e', M, M' (градусы и доли за сутки от 2000-01-00.0)
        val names = arrayOf("Меркурий", "Венера", "Марс", "Юпитер", "Сатурн")
        val orbits = arrayOf(
            doubleArrayOf(48.3313, 3.24587E-5, 7.0047, 5.00E-8, 29.1241, 1.01444E-5, 0.387098, 0.205635, 5.59E-10, 168.6562, 4.0923344368),
            doubleArrayOf(76.6799, 2.46590E-5, 3.3946, 2.75E-8, 54.8910, 1.38374E-5, 0.723330, 0.006773, -1.302E-9, 48.0052, 1.6021302244),
            doubleArrayOf(49.5574, 2.11081E-5, 1.8497, -1.78E-8, 286.5016, 2.92961E-5, 1.523688, 0.093405, 2.516E-9, 18.6021, 0.5240207766),
            doubleArrayOf(100.4542, 2.76854E-5, 1.3030, -1.557E-7, 273.8777, 1.64505E-5, 5.20256, 0.048498, 4.469E-9, 19.8950, 0.0830853001),
            doubleArrayOf(113.6634, 2.38980E-5, 2.4886, -1.081E-7, 339.3939, 2.97661E-5, 9.55475, 0.055546, -9.499E-9, 316.9670, 0.0334442282)
        )
        val out = ArrayList<Planet>()
        for (k in orbits.indices) {
            val el = orbits[k]
            val name = names[k]
            val nNode = Math.toRadians(el[0] + el[1] * d)
            val inc = Math.toRadians(el[2] + el[3] * d)
            val w = Math.toRadians(el[4] + el[5] * d)
            val a = el[6]
            val e = el[7] + el[8] * d
            val m = Math.toRadians(((el[9] + el[10] * d) % 360.0 + 360.0) % 360.0)
            var eAn = m + e * sin(m) * (1.0 + e * cos(m))
            repeat(8) {
                eAn -= (eAn - e * sin(eAn) - m) / (1.0 - e * cos(eAn))
            }
            val xv = a * (cos(eAn) - e)
            val yv = a * sqrt(1.0 - e * e) * sin(eAn)
            val vw = Math.atan2(yv, xv) + w
            val rr = sqrt(xv * xv + yv * yv)
            val cN = cos(nNode); val sN = sin(nNode)
            val cV = cos(vw); val sV = sin(vw)
            val ci = cos(inc); val si = sin(inc)
            val xh = rr * (cN * cV - sN * sV * ci)
            val yh = rr * (sN * cV + cN * sV * ci)
            val zh = rr * sV * si
            val xg = xh + xs
            val yg = yh + ys
            val zg = zh
            val xe = xg
            val ye = yg * cosEcl - zg * sinEcl
            val ze = yg * sinEcl + zg * cosEcl
            val len = sqrt(xe * xe + ye * ye + ze * ze)
            if (len < 1e-9) continue
            val r: Int; val g: Int; val b: Int; val rad: Float
            when (k) {
                0 -> { r = 208; g = 204; b = 198; rad = 1.6f }
                1 -> { r = 255; g = 246; b = 220; rad = 3.1f }
                2 -> { r = 255; g = 138; b = 88; rad = 2.5f }
                3 -> { r = 246; g = 226; b = 190; rad = 3.3f }
                else -> { r = 240; g = 216; b = 160; rad = 2.7f }
            }
            out.add(Planet((xe / len).toFloat(), (ye / len).toFloat(), (ze / len).toFloat(), name, r, g, b, rad))
        }
        planets = out.toTypedArray()
    }

    /** Подпись с проверкой границ экрана и пересечений с уже размещёнными подписями. */
    private fun tryDrawLabel(
        canvas: Canvas, text: String, tx: Float, baseline: Float, paint: Paint,
        w: Float, h: Float, margin: Float, pad: Float, force: Boolean
    ): Boolean {
        val tw = paint.measureText(text)
        val fs = paint.textSize
        val left = when (paint.textAlign) {
            Paint.Align.CENTER -> tx - tw * 0.5f
            Paint.Align.RIGHT -> tx - tw
            else -> tx
        }
        val b = labelScratch
        b.set(left - pad, baseline - fs * 0.90f - pad, left + tw + pad, baseline + fs * 0.30f + pad)
        if (!force) {
            if (b.left < margin || b.right > w - margin || b.top < margin || b.bottom > h - margin) return false
            for (o in labelBoxes) {
                if (b.left < o.right && b.right > o.left && b.top < o.bottom && b.bottom > o.top) return false
            }
        }
        canvas.drawText(text, tx, baseline, paint)
        labelBoxes.add(RectF(b))
        return true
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
            cacheDirty = true
        }
        if (!loaded) ensureLoaded()
        val now = System.currentTimeMillis()
        if (!glowReady) {
            updateCamera(now)
            updatePlanets(now)
            rebuildGlow()
            lastGlowSec = now / 1000L
            glowReady = true
            cacheDirty = true
        }
        var bmp = cacheBmp
        if (bmp == null || bmp.width != width || bmp.height != height) {
            bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            cacheBmp = bmp
            cacheCanvas = Canvas(bmp)
            cacheDirty = true
        }
        if (cacheDirty) {
            cacheCanvas?.let { drawStaticScene(it, w, h, now) }
            cacheDirty = false
        }
        bmp?.let { canvas.drawBitmap(it, 0f, 0f, null) }

        // Метеоры и спутники — поверх готового кадра, с плавной анимацией
        drawTransients(canvas, w, h, now)
    }

    private fun drawStaticScene(canvas: Canvas, w: Float, h: Float, nowMs: Long) {
        updatePlanets(nowMs)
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

        // 6. Объекты Мессье: галактики, туманности, скопления (мягкие спрайты, повёрнутые по позиционному углу)
        for (d in dsoList) {
            if (!project(d.x, d.y, d.z, cw, ch, focal)) continue
            val sx = tmpPt[0]
            val sy = tmpPt[1]
            var rmaj = dsoMajorPx(d, focal)
            val cap = w * 0.22f
            if (rmaj > cap) rmaj = cap
            val rmin = rmaj * dsoRatio(d)
            if (sx < -rmaj * 1.5f || sx > w + rmaj * 1.5f || sy < -rmaj * 1.5f || sy > h + rmaj * 1.5f) continue
            val bf = when {
                d.mag <= 4f -> 1f
                d.mag <= 6f -> 0.9f
                d.mag <= 8f -> 0.78f
                else -> 0.62f
            }
            fuzzPaint.alpha = (255f * bf).toInt()
            canvas.save()
            canvas.translate(sx, sy)
            canvas.rotate(-d.angle)
            tmpRect.set(-rmaj, -rmin, rmaj, rmin)
            canvas.drawBitmap(fuzzTexFor(d.typeCls), null, tmpRect, fuzzPaint)
            canvas.restore()
        }

        // 7. Планеты (Меркурий, Венера, Марс, Юпитер, Сатурн) — положение на текущий день
        for (p in planets) {
            if (!project(p.x, p.y, p.z, cw, ch, focal)) continue
            val sx = tmpPt[0]
            val sy = tmpPt[1]
            val rad = p.radiusDp * density * 1.25f
            if (sx < -rad * 6f || sx > w + rad * 6f || sy < -rad * 6f || sy > h + rad * 6f) continue
            planetHaloPaint.color = Color.argb(26, p.r, p.g, p.b)
            canvas.drawCircle(sx, sy, rad * 4.2f, planetHaloPaint)
            planetHaloPaint.color = Color.argb(64, p.r, p.g, p.b)
            canvas.drawCircle(sx, sy, rad * 2.1f, planetHaloPaint)
            if (p.name == "Сатурн") {
                canvas.save()
                canvas.translate(sx, sy)
                canvas.rotate(-22f)
                ringPaint.color = Color.argb(195, p.r, p.g, p.b)
                tmpRing.set(-rad * 2.3f, -rad * 0.62f, rad * 2.3f, rad * 0.62f)
                canvas.drawOval(tmpRing, ringPaint)
                canvas.restore()
            }
            planetCorePaint.color = Color.argb(255, p.r, p.g, p.b)
            canvas.drawCircle(sx, sy, rad, planetCorePaint)
            planetCorePaint.color = Color.argb(110, 255, 255, 255)
            canvas.drawCircle(sx - rad * 0.28f, sy - rad * 0.28f, rad * 0.42f, planetCorePaint)
        }

        // 8. Подписи: только планеты и созвездия (объекты Мессье рисуются без подписей)
        labelBoxes.clear()
        val margin = 8f * density
        // 8a. Планеты
        planetLabelPaint.textAlign = Paint.Align.LEFT
        for (p in planets) {
            if (!project(p.x, p.y, p.z, cw, ch, focal)) continue
            val sx = tmpPt[0]
            val sy = tmpPt[1]
            if (sx < -20f || sx > w + 20f || sy < -20f || sy > h + 20f) continue
            val rad = max(p.radiusDp * density * 1.25f, 5f * density)
            planetLabelPaint.color = Color.argb(
                240, min(255, p.r + 12), min(255, p.g + 12), min(255, p.b + 12)
            )
            val tx = sx + rad + 4f * density
            val ty = sy - rad * 0.55f
            tryDrawLabel(canvas, p.name, tx, ty, planetLabelPaint, w, h, margin, 3f * density, true)
        }
        // 8b. Созвездия (лёгкие, разреженные подписи)
        for (c in constList) {
            if (!project(c.x, c.y, c.z, cw, ch, focal)) continue
            val sx = tmpPt[0]
            val sy = tmpPt[1]
            if (sx < 40f * density || sx > w - 40f * density || sy < 14f * density || sy > h - 14f * density) continue
            tryDrawLabel(
                canvas, c.name, sx, sy + constellationLabelPaint.textSize * 0.35f,
                constellationLabelPaint, w, h, margin, 4f * density, false
            )
        }
    }

    /** Планирование случайных событий: одиночные метеоры, метеорные потоки, спутники. */
    private fun scheduleTransients(now: Long) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 100f || h < 100f) return
        if (nextMeteorAt == 0L) {
            nextMeteorAt = now + 5000L + rand.nextInt(5000)
            nextShowerAt = now + 20000L + rand.nextInt(20000)
            nextSatAt = now + 20000L + rand.nextInt(20000)
        }
        if (now >= nextMeteorAt) {
            spawnMeteor(now, 0L, w, h, null)
            nextMeteorAt = now + 15000L + rand.nextInt(30000)
        }
        if (now >= nextShowerAt) {
            // Метеорный поток: несколько метеоров из одной области неба за 4 секунды
            val rx = w * (0.12f + rand.nextFloat() * 0.76f)
            val ry = -h * (0.05f + rand.nextFloat() * 0.30f)
            val count = 6 + rand.nextInt(4)
            for (i in 0 until count) {
                spawnMeteor(now, rand.nextInt(4200).toLong(), w, h, floatArrayOf(rx, ry))
            }
            fastUntil = max(fastUntil, now + 5600L)
            nextShowerAt = now + 110000L + rand.nextInt(170000)
        }
        if (now >= nextSatAt && satellite == null) {
            spawnSatellite(now, w, h)
            nextSatAt = now + 130000L + rand.nextInt(170000)
        }
    }

    private fun spawnMeteor(now: Long, delay: Long, w: Float, h: Float, radiant: FloatArray?) {
        val x0 = (-0.12f + rand.nextFloat() * 1.24f) * w
        val y0 = (-0.06f + rand.nextFloat() * 0.58f) * h
        val ang: Float
        if (radiant != null) {
            var dx = x0 - radiant[0]
            var dy = y0 - radiant[1]
            val n = sqrt(dx * dx + dy * dy)
            if (n < 1f) {
                dx = 0f; dy = 1f
            } else {
                dx /= n; dy /= n
            }
            ang = atan2(dy, dx) + (rand.nextFloat() - 0.5f) * 0.36f
        } else {
            val base = 0.55f + rand.nextFloat() * 0.60f // 31°..66° вниз
            ang = if (rand.nextBoolean()) base else (Math.PI.toFloat() - base)
        }
        val dx = cos(ang)
        val dy = sin(ang)
        val scale = (w / 1920f).coerceAtLeast(0.5f)
        val speed = (0.85f + rand.nextFloat() * 0.75f) * scale
        val life = 560L + rand.nextInt(420)
        // Небольшие и малозаметные: короткий тонкий полупрозрачный след
        val len = (48f + rand.nextFloat() * 78f) * scale
        val width = (0.55f + rand.nextFloat() * 0.35f) * density
        val bright = 0.62f + rand.nextFloat() * 0.25f
        meteors.add(Meteor(x0, y0, dx, dy, len, speed, now + delay, life, width, bright))
        fastUntil = max(fastUntil, now + delay + life + 120L)
    }

    private fun spawnSatellite(now: Long, w: Float, h: Float) {
        val fromLeft = rand.nextBoolean()
        val x0 = if (fromLeft) -50f else w + 50f
        val y0 = h * (0.05f + rand.nextFloat() * 0.45f)
        val x1 = if (fromLeft) w + 50f else -50f
        val y1 = h * (0.15f + rand.nextFloat() * 0.55f)
        val dist = sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0))
        val speed = 55f + rand.nextFloat() * 30f // px/s
        val life = (dist / speed * 1000f).toLong().coerceAtLeast(8000L)
        satellite = Satellite(x0, y0, (x1 - x0) / life, (y1 - y0) / life, now, life)
        fastUntil = max(fastUntil, now + life + 120L)
    }

    private fun drawTransients(canvas: Canvas, w: Float, h: Float, now: Long) {
        // Спутник: маленькая тусклая мерцающая звёздочка с коротким едва заметным следом
        val s = satellite
        if (s != null) {
            val age = now - s.startMs
            if (age < 0 || age > s.lifeMs) {
                if (age > s.lifeMs) satellite = null
            } else {
                val x = s.x0 + s.vx * age
                val y = s.y0 + s.vy * age
                if (x > -40f && x < w + 40f && y > -40f && y < h + 40f) {
                    val blink = 0.72f + 0.28f * sin((now % 3000L).toFloat() / 3000f * (Math.PI.toFloat() * 4f))
                    // короткий тонкий полупрозрачный след (хвост)
                    val trailMs = 600f
                    meteorPaint.color = Color.argb((30f * blink).toInt().coerceIn(0, 255), 202, 224, 255)
                    meteorPaint.strokeWidth = 0.5f * density
                    canvas.drawLine(x - s.vx * trailMs, y - s.vy * trailMs, x, y, meteorPaint)
                    // маленькое мягкое гало и тусклая точка-звёздочка
                    meteorHeadPaint.color = Color.argb((16f * blink).toInt().coerceIn(0, 255), 210, 230, 255)
                    canvas.drawCircle(x, y, 3.0f * density, meteorHeadPaint)
                    meteorHeadPaint.color = Color.argb((44f * blink).toInt().coerceIn(0, 255), 214, 232, 255)
                    canvas.drawCircle(x, y, 1.7f * density, meteorHeadPaint)
                    meteorHeadPaint.color = Color.argb((165f * blink).toInt().coerceIn(0, 255), 238, 245, 255)
                    canvas.drawCircle(x, y, 0.6f * density, meteorHeadPaint)
                }
            }
        }
        // Метеоры: короткий тонкий полупрозрачный штрих с маленькой головой, гаснет к концу жизни
        val it = meteors.iterator()
        while (it.hasNext()) {
            val m = it.next()
            val age = now - m.startMs
            if (age < 0) continue
            if (age > m.lifeMs) {
                it.remove()
                continue
            }
            val t = age.toFloat()
            val hx = m.x0 + m.dx * m.speed * t
            val hy = m.y0 + m.dy * m.speed * t
            val tx = hx - m.dx * m.len
            val ty = hy - m.dy * m.len
            val p = t / m.lifeMs
            val fade = (1f - p * p).coerceIn(0f, 1f)
            val a = (255f * fade * m.brightness).toInt().coerceIn(0, 255)
            // едва заметный мягкий ореол следа
            meteorPaint.color = Color.argb((a / 9f).toInt().coerceIn(0, 255), 188, 212, 255)
            meteorPaint.strokeWidth = m.width * 1.9f
            canvas.drawLine(tx, ty, hx, hy, meteorPaint)
            // тонкий полупрозрачный след
            meteorPaint.color = Color.argb((a * 0.62f).toInt().coerceIn(0, 255), 228, 240, 255)
            meteorPaint.strokeWidth = m.width
            canvas.drawLine(tx, ty, hx, hy, meteorPaint)
            // голова: маленький ореол и тусклая точка
            meteorHeadPaint.color = Color.argb((a / 5f).toInt().coerceIn(0, 255), 215, 232, 255)
            canvas.drawCircle(hx, hy, 2.4f * density, meteorHeadPaint)
            meteorHeadPaint.color = Color.argb((a * 0.92f).toInt().coerceIn(0, 255), 250, 252, 255)
            canvas.drawCircle(hx, hy, (m.width * 0.85f).coerceAtLeast(0.6f * density), meteorHeadPaint)
        }
    }
}
