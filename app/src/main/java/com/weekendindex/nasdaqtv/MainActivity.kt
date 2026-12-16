package com.weekendindex.nasdaqtv

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.weekendindex.nasdaqtv.databinding.ActivityMainBinding
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val handler = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    private var symbol: String = "nasdaq"
    private var paused = false
    private var lastPrice: Double? = null
    private var aboveState = false
    private var belowState = false
    private var tone: ToneGenerator? = null

    // Слайд-шоу фоновых картинок (не символов)
    private val slides = intArrayOf(
        R.drawable.bg_slide_1,
        R.drawable.bg_slide_2,
        R.drawable.bg_slide_3,
        R.drawable.bg_slide_4,
        R.drawable.bg_slide_5
    )
    private var slideIndex = 0
    private var showingA = true

    private val mskZone = ZoneId.of("Europe/Moscow")
    private val nyZone = ZoneId.of("America/New_York")
    private val timeFmtMsk = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(mskZone)
    private val dateFmtMsk = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy ' (МСК)'", Locale("ru")).withZone(mskZone)
    private val timeFmtNy = DateTimeFormatter.ofPattern("EEE, d MMM HH:mm:ss", Locale("ru")).withZone(nyZone)

    private val tickClock = object : Runnable {
        override fun run() {
            val now = Instant.now()
            binding.clockText.text = timeFmtMsk.format(now)
            val d = dateFmtMsk.format(now)
            binding.dateText.text = d.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale("ru")) else it.toString() }
            binding.nyText.text = "Нью-Йорк: " + timeFmtNy.format(now)
            applyDrift()
            handler.postDelayed(this, 1000)
        }
    }

    private val refreshRunnable = object : Runnable {
        override fun run() {
            fetchCurrent()
            handler.postDelayed(this, (Prefs.refreshSec(this@MainActivity).coerceAtLeast(2) * 1000).toLong())
        }
    }

    private val slideRunnable = object : Runnable {
        override fun run() {
            val sec = Prefs.slideSec(this@MainActivity)
            if (!paused && sec > 0 && slides.size > 1) {
                nextSlide(animate = true)
            }
            val nextSec = Prefs.slideSec(this@MainActivity).coerceAtLeast(5)
            handler.postDelayed(this, (nextSec * 1000).toLong())
        }
    }

    private val chartRunnable = object : Runnable {
        override fun run() {
            fetchChart()
            handler.postDelayed(this, 60_000) // график раз в минуту
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        createNotificationChannel()
        requestNotifPermissionIfNeeded()

        binding.btnSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        binding.btnPause.setOnClickListener { togglePause() }
        binding.btnRefresh.setOnClickListener { fetchCurrent(manual = true); fetchChart() }

        binding.bgImageA.setImageResource(slides[0])
        binding.bgImageB.setImageResource(slides.getOrNull(1) ?: slides[0])
        binding.btnSettings.requestFocus()
        binding.btnSettings.postDelayed({ binding.btnSettings.requestFocus() }, 300)
    }

    override fun onResume() {
        super.onResume()
        loadConfig()
        handler.removeCallbacksAndMessages(null)
        handler.post(tickClock)
        handler.post(refreshRunnable)
        handler.post(chartRunnable)
        restartSlideTimer()
        updateSlideLabel()
        fetchCurrent()
        fetchChart()
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacksAndMessages(null)
    }

    override fun onDestroy() {
        tone?.release()
        tone = null
        super.onDestroy()
    }

    private fun loadConfig() {
        symbol = Prefs.symbol(this)
        binding.btnPause.text = if (paused) "Продолжить" else "Пауза слайд-шоу"
        binding.symbolText.text = symbolDisplayName(symbol)
        binding.gradientOverlay.visibility = if (Prefs.gradientBg(this)) View.VISIBLE else View.GONE
        binding.chartView.visibility = if (Prefs.showChart(this)) View.VISIBLE else View.GONE
        updateSlideLabel()
    }

    private fun restartSlideTimer() {
        handler.removeCallbacks(slideRunnable)
        val sec = Prefs.slideSec(this)
        if (sec > 0 && slides.size > 1) {
            handler.postDelayed(slideRunnable, (sec.coerceAtLeast(5) * 1000).toLong())
        }
    }

    private fun togglePause() {
        paused = !paused
        binding.btnPause.text = if (paused) "Продолжить" else "Пауза слайд-шоу"
        updateSlideLabel()
        Toast.makeText(this, if (paused) "Слайд-шоу на паузе" else "Слайд-шоу запущено", Toast.LENGTH_SHORT).show()
        restartSlideTimer()
    }

    private fun nextSlide(animate: Boolean) {
        slideIndex = (slideIndex + 1) % slides.size
        showSlide(slideIndex, animate)
    }

    private fun prevSlide(animate: Boolean) {
        slideIndex = (slideIndex - 1 + slides.size) % slides.size
        showSlide(slideIndex, animate)
    }

    private fun showSlide(index: Int, animate: Boolean) {
        val res = slides[index]
        val incoming = if (showingA) binding.bgImageB else binding.bgImageA
        val outgoing = if (showingA) binding.bgImageA else binding.bgImageB
        incoming.setImageResource(res)
        if (animate) {
            incoming.alpha = 0f
            incoming.animate().alpha(1f).setDuration(900).start()
            outgoing.animate().alpha(0f).setDuration(900).start()
        } else {
            incoming.alpha = 1f
            outgoing.alpha = 0f
        }
        showingA = !showingA
        updateSlideLabel()
    }

    private fun updateSlideLabel() {
        val sec = Prefs.slideSec(this)
        val status = when {
            slides.size <= 1 -> ""
            paused -> " [пауза]"
            sec <= 0 -> " [выкл.]"
            else -> " (каждые ${sec} с)"
        }
        binding.slideText.text = "Фон ${slideIndex + 1}/${slides.size}$status"
    }

    private fun fetchCurrent(manual: Boolean = false) {
        val sym = Prefs.symbol(this)
        symbol = sym
        val url = "https://www.weekendindex.com/api/quote.php?symbol=$sym"
        if (manual) binding.statusText.text = "Обновление..."
        val req = Request.Builder().url(url).header("User-Agent", "NasdaqTVDashboard/1.0").build()
        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                runOnUiThread {
                    binding.statusText.text = "Нет связи: ${e.message ?: "ошибка сети"}"
                    binding.statusText.setTextColor(color(R.color.down))
                }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    val body = it.body?.string().orEmpty()
                    if (!it.isSuccessful) {
                        runOnUiThread {
                            binding.statusText.text = "Ошибка API: HTTP ${it.code}"
                            binding.statusText.setTextColor(color(R.color.down))
                        }
                        return
                    }
                    try {
                        val q = parseQuote(body)
                        runOnUiThread { renderQuote(q) }
                    } catch (e: Exception) {
                        runOnUiThread {
                            binding.statusText.text = "Ошибка данных: ${e.message}"
                            binding.statusText.setTextColor(color(R.color.down))
                        }
                    }
                }
            }
        })
    }

    private fun fetchChart() {
        if (!Prefs.showChart(this)) return
        val sym = Prefs.symbol(this)
        val url = "https://www.weekendindex.com/api/candles.php?symbol=$sym"
        val req = Request.Builder().url(url).header("User-Agent", "NasdaqTVDashboard/1.0").build()
        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { /* график необязателен */ }
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!it.isSuccessful) return
                    val body = it.body?.string().orEmpty()
                    try {
                        val o = JSONObject(body)
                        val arr = o.optJSONArray("candles") ?: return
                        val points = ArrayList<CandlePoint>(arr.length())
                        for (i in 0 until arr.length()) {
                            val c = arr.optJSONObject(i) ?: continue
                            val close = c.optDouble("close", Double.NaN)
                            val t = c.optLong("time", 0L)
                            if (!close.isNaN()) points.add(CandlePoint(t, close))
                        }
                        runOnUiThread { if (Prefs.showChart(this@MainActivity)) binding.chartView.setData(points) }
                    } catch (_: Exception) { }
                }
            }
        })
    }

    private fun parseQuote(body: String): Quote {
        val o = JSONObject(body)
        if (o.has("error")) throw IllegalStateException(o.optString("error"))
        val markets = o.optJSONObject("markets")
        return Quote(
            symbol = o.optString("symbol"),
            name = o.optString("name"),
            price = o.optDoubleNullable("price"),
            prevClose = o.optDoubleNullable("prevClose"),
            changeAbs = o.optDoubleNullable("changeAbs"),
            changePct = o.optDoubleNullable("changePct"),
            sinceCloseAbs = o.optDoubleNullable("sinceCloseAbs"),
            sinceClosePct = o.optDoubleNullable("sinceClosePct"),
            high24h = o.optDoubleNullable("high24h"),
            low24h = o.optDoubleNullable("low24h"),
            asOf = if (o.has("asOf")) o.optLong("asOf") else null,
            stocksOpen = markets?.optBoolean("stocks"),
            futuresOpen = markets?.optBoolean("futures"),
            forexOpen = markets?.optBoolean("forex"),
        )
    }

    private fun JSONObject.optDoubleNullable(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        val v = optDouble(key, Double.NaN)
        return if (v.isNaN()) null else v
    }

    private fun renderQuote(q: Quote) {
        binding.symbolText.text = q.name.ifBlank { symbolDisplayName(q.symbol.ifBlank { symbol }) }
        binding.priceText.text = fmtPrice(q.price)

        val pct = q.changePct
        val absV = q.changeAbs
        val up = (pct ?: 0.0) >= 0.0
        val changeColor = when {
            pct == null -> color(R.color.muted)
            up -> color(R.color.up)
            else -> color(R.color.down)
        }
        val arrow = when {
            pct == null -> ""
            pct > 0 -> "▲ "
            pct < 0 -> "▼ "
            else -> ""
        }
        binding.changePctText.text = if (pct == null) "—" else "$arrow${fmt2(abs(pct))}%"
        binding.changeAbsText.text = if (absV == null) "—" else (if (absV > 0) "+" else "") + fmtPrice(absV) + " за 24ч"
        binding.changePctText.setTextColor(changeColor)
        binding.changeAbsText.setTextColor(changeColor)

        val sc = q.sinceClosePct
        val scAbs = q.sinceCloseAbs
        val scColor = when {
            sc == null -> color(R.color.muted)
            sc >= 0 -> color(R.color.up)
            else -> color(R.color.down)
        }
        val scText = when {
            sc == null -> "С закрытия: —"
            else -> {
                val sign = if (sc > 0) "+" else ""
                val absPart = if (scAbs != null) " (${if (scAbs > 0) "+" else ""}${fmtPrice(scAbs)})" else ""
                "С закрытия: $sign${fmt2(sc)}%$absPart"
            }
        }
        binding.sinceCloseText.text = scText
        binding.sinceCloseText.setTextColor(scColor)

        val pctSign = if ((pct ?: 0.0) > 0) "+" else ""
        val pctAbsPart = if (absV != null) " (${if (absV > 0) "+" else ""}${fmtPrice(absV)})" else ""
        binding.rangeText.text = "За 24 часа: ${if (pct==null) "—" else pctSign + fmt2(pct) + "%" + pctAbsPart}"
        binding.rangeText.setTextColor(if (pct == null) color(R.color.muted) else changeColor)

        binding.prevCloseValue.text = fmtPrice(q.prevClose)
        binding.highValue.text = fmtPrice(q.high24h)
        binding.lowValue.text = fmtPrice(q.low24h)

        val mParts = mutableListOf<String>()
        q.stocksOpen?.let { mParts.add("Акции: " + if (it) "открыто" else "закрыто") }
        q.futuresOpen?.let { mParts.add("Фьючерсы: " + if (it) "открыто" else "закрыто") }
        q.forexOpen?.let { mParts.add("Форекс: " + if (it) "открыто" else "закрыто") }
        binding.marketText.text = if (mParts.isEmpty()) "—" else mParts.joinToString("   •   ")

        val nowStr = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(mskZone).format(Instant.now())
        binding.updatedText.text = "Обновлено: $nowStr МСК"
        binding.updatedText.setTextColor(color(R.color.up))
        binding.statusText.text = "Связь OK • weekendindex.com"
        binding.statusText.setTextColor(color(R.color.up))

        checkAlerts(q)
        updateSlideLabel()
    }

    private fun checkAlerts(q: Quote) {
        val p = q.price ?: return
        val prev = lastPrice
        lastPrice = p

        val above = Prefs.alertAbove(this).trim().toDoubleOrNull()
        val below = Prefs.alertBelow(this).trim().toDoubleOrNull()
        val mode = Prefs.alertMode(this)
        val fired = mutableListOf<String>()

        if (above != null) {
            val isAbove = p >= above
            if (mode == "cross") {
                if (prev != null && prev < above && p >= above) fired.add("Пробой вверх: ${fmtPrice(p)} >= ${fmtPrice(above)}")
            } else {
                if (isAbove && !aboveState) fired.add("Цена выше уровня: ${fmtPrice(p)} >= ${fmtPrice(above)}")
            }
            aboveState = isAbove
        } else aboveState = false

        if (below != null) {
            val isBelow = p <= below
            if (mode == "cross") {
                if (prev != null && prev > below && p <= below) fired.add("Пробой вниз: ${fmtPrice(p)} <= ${fmtPrice(below)}")
            } else {
                if (isBelow && !belowState) fired.add("Цена ниже уровня: ${fmtPrice(p)} <= ${fmtPrice(below)}")
            }
            belowState = isBelow
        } else belowState = false

        if (fired.isNotEmpty()) {
            val msg = fired.joinToString(" | ")
            val title = q.name.ifBlank { symbolDisplayName(symbol) }
            showAlertBanner("$title: $msg")
            playAlertSound()
            showNotification("Уведомление: $title", msg)
        }
    }

    private fun showAlertBanner(text: String) {
        binding.alertBanner.text = text
        binding.alertBanner.visibility = View.VISIBLE
        handler.removeCallbacks(hideBannerRunnable)
        handler.postDelayed(hideBannerRunnable, 30_000)
    }

    private val hideBannerRunnable = Runnable {
        binding.alertBanner.visibility = View.GONE
    }

    private fun playAlertSound() {
        if (!Prefs.soundEnabled(this)) return
        try {
            if (tone == null) tone = ToneGenerator(AudioManager.STREAM_MUSIC, 100)
            tone?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 350)
            handler.postDelayed({ tone?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 350) }, 450)
        } catch (_: Exception) { }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Ценовые уведомления", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Уведомления о достижении/пробое уровней цены"
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
            }
        }
    }

    private fun showNotification(title: String, text: String) {
        val nm = NotificationManagerCompat.from(this)
        val granted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!granted) return
        val n = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        try { nm.notify((System.currentTimeMillis() % 100000).toInt(), n) } catch (_: SecurityException) {}
    }

    private fun applyDrift() {
        val px = Prefs.driftPx(this).coerceIn(0, 80)
        if (px == 0) {
            binding.content.translationX = 0f
            binding.content.translationY = 0f
            return
        }
        val t = System.currentTimeMillis() / 1000.0
        val x = (sin(t / 45.0) * px).toFloat()
        val y = (cos(t / 70.0) * px * 0.6).toFloat()
        binding.content.translationX = x
        binding.content.translationY = y
    }

    private fun fmtPrice(v: Double?): String {
        if (v == null) return "—"
        val absV = abs(v)
        val dp = when {
            absV >= 1 -> 2
            absV >= 0.01 -> 4
            else -> 6
        }
        val nf = NumberFormat.getNumberInstance(Locale.US)
        nf.minimumFractionDigits = dp
        nf.maximumFractionDigits = dp
        return nf.format(v)
    }

    private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)

    private fun color(id: Int): Int = ContextCompat.getColor(this, id)

    private fun symbolDisplayName(sym: String): String = when (sym.lowercase()) {
        "nasdaq" -> "Nasdaq 100"
        "sp500" -> "S&P 500"
        "gold" -> "Золото"
        "silver" -> "Серебро"
        "bitcoin" -> "Биткоин"
        "ethereum" -> "Эфириум"
        "wti" -> "Нефть WTI"
        "brent" -> "Нефть Brent"
        "natgas" -> "Природный газ"
        "eur-usd" -> "EUR/USD"
        "gbp-usd" -> "GBP/USD"
        "usd-jpy" -> "USD/JPY"
        "aud-usd" -> "AUD/USD"
        else -> sym.uppercase()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            // Когда фокус на кнопках - даём DPAD двигать фокус.
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT -> {
                if (currentFocus is android.widget.Button || currentFocus is android.widget.ImageButton) return super.onKeyDown(keyCode, event)
                nextSlide(true); restartSlideTimer(); true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                if (currentFocus is android.widget.Button || currentFocus is android.widget.ImageButton) return super.onKeyDown(keyCode, event)
                prevSlide(true); restartSlideTimer(); true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (currentFocus !is android.widget.Button && currentFocus !is android.widget.ImageButton) { binding.btnSettings.requestFocus(); return true }
                super.onKeyDown(keyCode, event)
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { togglePause(); true }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS -> { startActivity(Intent(this, SettingsActivity::class.java)); true }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    companion object {
        private const val CHANNEL_ID = "price_alerts"
    }
}
