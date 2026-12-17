package com.weekendindex.nasdaqtv

import android.Manifest
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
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
import java.time.ZonedDateTime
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
    private var lastFetchSymbol: String = ""
    private var paused = false
    private var lastQuote: Quote? = null
    private var candles: List<Pair<Long, Double>> = emptyList()
    private var liveAnimator: ValueAnimator? = null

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
            val timeStr = timeFmtMsk.format(now)
            binding.clockText.text = timeStr
            binding.clockBigText.text = timeStr

            val d = dateFmtMsk.format(now)
                .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale("ru")) else it.toString() }
            binding.dateText.text = d
            binding.dateBigText.text = d

            val ny = "Нью-Йорк: " + timeFmtNy.format(now)
            binding.nyText.text = ny
            binding.nyBigText.text = ny

            updateTimeUi()
            applyDrift()
            handler.postDelayed(this, 1000)
        }
    }

    private val refreshRunnable = object : Runnable {
        override fun run() {
            fetchCurrent()
            handler.postDelayed(this, effectiveRefreshSec() * 1000L)
        }
    }

    private val candlesRunnable = object : Runnable {
        override fun run() {
            fetchCandles()
            handler.postDelayed(this, 60_000L)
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

    private val hideBannerRunnable = Runnable {
        binding.alertBanner.visibility = View.GONE
    }

    private val restoreHeroRunnable = Runnable {
        binding.heroCard.setBackgroundResource(R.drawable.hero_card_bg)
    }

    private val hideChromeRunnable = Runnable {
        if (Prefs.priceOnly(this)) return@Runnable
        if (binding.bottomBar.visibility == View.VISIBLE) {
            if (binding.bottomBar.hasFocus()) currentFocus?.clearFocus()
            binding.bottomBar.visibility = View.GONE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        Notifier.createChannels(this)
        requestNotifPermissionIfNeeded()
        startAlertService()

        binding.btnSettings.setOnClickListener { openSettings() }
        binding.btnSettingsBig.setOnClickListener { openSettings() }
        binding.btnPause.setOnClickListener { togglePause() }
        binding.btnRefresh.setOnClickListener { fetchCurrent(manual = true) }

        binding.bgImageA.setImageResource(slides[0])
        binding.bgImageB.setImageResource(slides.getOrNull(1) ?: slides[0])
    }

    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    private fun startAlertService() {
        try {
            ContextCompat.startForegroundService(this, Intent(this, AlertService::class.java))
        } catch (_: Exception) {
        }
    }

    override fun onResume() {
        super.onResume()
        isForeground = true
        loadConfig()
        handler.removeCallbacksAndMessages(null)
        handler.post(tickClock)
        handler.post(refreshRunnable)
        handler.post(candlesRunnable)
        restartSlideTimer()
        updateSlideLabel()
        startLivePulse()
        loadCachedQuote()
        if (!Prefs.priceOnly(this)) {
            binding.btnSettings.requestFocus()
            showChrome()
        }
    }

    override fun onPause() {
        super.onPause()
        isForeground = false
        liveAnimator?.cancel()
        liveAnimator = null
        handler.removeCallbacksAndMessages(null)
    }

    private fun loadConfig() {
        symbol = Prefs.symbol(this)
        binding.btnPause.text = if (paused) "Продолжить" else "Пауза фона"
        binding.symbolText.text = symbolDisplayName(symbol)
        binding.symbolBigText.text = symbolDisplayName(symbol)
        binding.gradientOverlay.visibility = if (Prefs.gradientBg(this)) View.VISIBLE else View.GONE

        val priceOnly = Prefs.priceOnly(this)
        binding.content.visibility = if (priceOnly) View.GONE else View.VISIBLE
        binding.priceOnlyContainer.visibility = if (priceOnly) View.VISIBLE else View.GONE
        binding.btnSettingsBig.visibility = if (priceOnly) View.VISIBLE else View.GONE
        updateSlideLabel()
    }

    private fun startLivePulse() {
        liveAnimator?.cancel()
        liveAnimator = ValueAnimator.ofFloat(1f, 0.25f).apply {
            duration = 900
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener { binding.liveDot.alpha = it.animatedValue as Float }
            start()
        }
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
        binding.btnPause.text = if (paused) "Продолжить" else "Пауза фона"
        updateSlideLabel()
        Toast.makeText(this, if (paused) "Смена фона на паузе" else "Смена фона включена", Toast.LENGTH_SHORT).show()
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

    private fun showChrome() {
        if (Prefs.priceOnly(this)) return
        if (binding.bottomBar.visibility != View.VISIBLE) binding.bottomBar.visibility = View.VISIBLE
        handler.removeCallbacks(hideChromeRunnable)
        handler.postDelayed(hideChromeRunnable, 15_000L)
    }

    private fun effectiveRefreshSec(): Int {
        val base = Prefs.refreshSec(this).coerceAtLeast(2)
        val q = lastQuote
        val closed = q != null && q.stocksOpen == false && q.futuresOpen == false && q.forexOpen == false
        return if (closed) maxOf(base, 30) else base
    }

    private fun loadCachedQuote() {
        val raw = Prefs.lastQuote(this)
        if (raw.isBlank()) return
        try {
            val q = QuoteParser.parse(raw)
            if (q.symbol.isNotBlank() && q.symbol.lowercase() != Prefs.symbol(this)) return
            renderQuote(q, allowAlerts = false)
            binding.statusText.text = "Обновление..."
            binding.statusText.setTextColor(color(R.color.warn))
            binding.liveDot.backgroundTintList = ColorStateList.valueOf(color(R.color.warn))
        } catch (_: Exception) {
        }
    }

    private fun fetchCurrent(manual: Boolean = false) {
        val sym = Prefs.symbol(this)
        if (sym != lastFetchSymbol) {
            lastFetchSymbol = sym
            AlertEngine.resetForNewSymbol()
            if (lastQuote != null && lastQuote?.symbol?.lowercase() != sym) {
                lastQuote = null
                candles = emptyList()
            }
        }
        val url = "https://www.weekendindex.com/api/quote.php?symbol=$sym"
        if (manual) {
            binding.statusText.text = "Обновление..."
            binding.statusText.setTextColor(color(R.color.warn))
            binding.liveDot.backgroundTintList = ColorStateList.valueOf(color(R.color.warn))
        }
        val req = Request.Builder().url(url).header("User-Agent", "NasdaqTVDashboard/1.0").build()
        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                runOnUiThread {
                    if (Prefs.symbol(this@MainActivity) != sym) return@runOnUiThread
                    applyStatus(lastQuote, errorMsg = e.message ?: "ошибка сети", cached = lastQuote != null)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    val body = it.body?.string().orEmpty()
                    if (!it.isSuccessful) {
                        runOnUiThread {
                            if (Prefs.symbol(this@MainActivity) != sym) return@runOnUiThread
                            applyStatus(lastQuote, errorMsg = "HTTP ${it.code}", cached = lastQuote != null)
                        }
                        return
                    }
                    try {
                        val q = QuoteParser.parse(body)
                        runOnUiThread {
                            if (Prefs.symbol(this@MainActivity) != sym) return@runOnUiThread
                            Prefs.setLastQuote(this@MainActivity, body)
                            renderQuote(q)
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            if (Prefs.symbol(this@MainActivity) != sym) return@runOnUiThread
                            applyStatus(lastQuote, errorMsg = e.message ?: "ошибка данных", cached = lastQuote != null)
                        }
                    }
                }
            }
        })
    }

    private fun fetchCandles() {
        val sym = Prefs.symbol(this)
        val url = "https://www.weekendindex.com/api/candles.php?symbol=$sym"
        val req = Request.Builder().url(url).header("User-Agent", "NasdaqTVDashboard/1.0").build()
        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!it.isSuccessful) return
                    val body = it.body?.string().orEmpty()
                    try {
                        val o = JSONObject(body)
                        val arr = o.optJSONArray("candles") ?: return
                        val list = ArrayList<Pair<Long, Double>>(arr.length())
                        for (i in 0 until arr.length()) {
                            val c = arr.optJSONObject(i) ?: continue
                            val close = c.optDouble("close", Double.NaN)
                            val t = c.optLong("time", 0L)
                            if (!close.isNaN() && t > 0L) list.add(t to close)
                        }
                        runOnUiThread {
                            if (Prefs.symbol(this@MainActivity) != sym) return@runOnUiThread
                            candles = list
                            updateMomentum()
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        })
    }

    private fun renderQuote(q: Quote, allowAlerts: Boolean = true) {
        if (q.symbol.isNotBlank() && q.symbol.lowercase() != Prefs.symbol(this)) return
        lastQuote = q

        val name = q.name.ifBlank { symbolDisplayName(q.symbol.ifBlank { symbol }) }
        binding.symbolText.text = name
        binding.symbolBigText.text = name

        val priceStr = fmtPrice(q.price)
        binding.priceText.text = priceStr
        binding.priceBigText.text = priceStr

        val pct = q.changePct
        val absV = q.changeAbs
        val sc = q.sinceClosePct
        val scAbs = q.sinceCloseAbs

        val c24 = when {
            pct == null -> color(R.color.muted)
            pct >= 0.0 -> color(R.color.up)
            else -> color(R.color.down)
        }
        val cSince = when {
            sc == null -> color(R.color.muted)
            sc >= 0.0 -> color(R.color.up)
            else -> color(R.color.down)
        }

        // Карточки: изменение за 24 часа
        binding.change24Value.text = if (pct == null) "—" else signedPct(pct)
        binding.change24Value.setTextColor(c24)
        binding.change24Sub.text = if (absV == null) "нет данных" else signedPoints(absV)
        binding.change24Sub.setTextColor(c24)

        // Карточки: с момента закрытия
        binding.sinceCloseValue.text = if (sc == null) "—" else signedPct(sc)
        binding.sinceCloseValue.setTextColor(cSince)
        binding.sinceCloseSub.text = if (scAbs == null) "нет данных" else signedPoints(scAbs)
        binding.sinceCloseSub.setTextColor(cSince)

        // Крупный блок: плашка 24ч + пункты
        val arrow = when {
            pct == null -> ""
            pct > 0.0 -> "▲ "
            pct < 0.0 -> "▼ "
            else -> ""
        }
        val pctPill = if (pct == null) "—" else arrow + signedPct(pct)
        binding.changePctText.text = pctPill
        binding.changePctText.setTextColor(c24)
        binding.changePctBigText.text = pctPill
        binding.changePctBigText.setTextColor(c24)

        val absText = if (absV == null) "—" else signedPoints(absV) + " за 24 ч"
        binding.changeAbsText.text = absText
        binding.changeAbsText.setTextColor(c24)
        binding.changeAbsBigText.text = absText
        binding.changeAbsBigText.setTextColor(c24)

        // Крупный блок: плашка "С закрытия" + пункты (в том же стиле)
        val scPill = if (sc == null) "С закрытия —" else "С закрытия " + signedPct(sc)
        binding.sinceClosePill.text = scPill
        binding.sinceClosePill.setTextColor(cSince)
        binding.sinceCloseBigPill.text = scPill
        binding.sinceCloseBigPill.setTextColor(cSince)

        val scAbsStr = if (scAbs == null) "—" else signedPoints(scAbs)
        binding.sinceCloseAbsText.text = scAbsStr
        binding.sinceCloseAbsText.setTextColor(cSince)
        binding.sinceCloseBigAbsText.text = scAbsStr
        binding.sinceCloseBigAbsText.setTextColor(cSince)

        // Карточки: макс / мин / цена закрытия (подписи сохраняем)
        binding.prevCloseValue.text = fmtPrice(q.prevClose)
        binding.highValue.text = fmtPrice(q.high24h)
        binding.lowValue.text = fmtPrice(q.low24h)

        // Подпись к цене закрытия: расстояние от текущей цены в процентах
        val prev = q.prevClose
        val curPrice = q.price
        if (prev != null && prev > 0.0 && curPrice != null) {
            val d = (curPrice - prev) / prev * 100.0
            binding.prevCloseSub.text = signedPct(d) + " к закрытию"
            binding.prevCloseSub.setTextColor(if (d >= 0.0) color(R.color.up) else color(R.color.down))
        } else {
            binding.prevCloseSub.text = "предыдущее закрытие"
            binding.prevCloseSub.setTextColor(color(R.color.muted))
        }

        // Диапазон 24ч
        val low = q.low24h
        val high = q.high24h
        val p = q.price
        binding.rangeBar.setRange(low, high, p)
        val posPct = if (low != null && high != null && p != null && high > low) {
            ((p - low) / (high - low) * 100.0).coerceIn(0.0, 100.0)
        } else null
        binding.rangePosText.text = if (posPct == null) "позиция —" else "позиция ${Math.round(posPct)}%"
        binding.rangeLowText.text = when {
            low == null -> "мин —"
            p != null && p > 0 -> "мин " + fmtPrice(low) + "  (" + signedPct((low - p) / p * 100.0) + ")"
            else -> "мин " + fmtPrice(low)
        }
        binding.rangeHighText.text = when {
            high == null -> "макс —"
            p != null && p > 0 -> "макс " + fmtPrice(high) + "  (" + signedPct((high - p) / p * 100.0) + ")"
            else -> "макс " + fmtPrice(high)
        }

        binding.marketStatusValue.text = marketStatusText(q)
        applyStatus(q)
        updateTimeUi()
        updateMomentum()

        if (allowAlerts) {
            val events = AlertEngine.check(this, q)
            if (events.isNotEmpty()) handleEvents(events, name)
        }
        updateSlideLabel()
    }

    private fun applyStatus(q: Quote?, errorMsg: String? = null, cached: Boolean = false) {
        val text: String
        val col: Int
        when {
            q == null && errorMsg != null -> {
                text = "Нет связи: $errorMsg"
                col = color(R.color.down)
            }
            q == null -> {
                text = "Подключение..."
                col = color(R.color.warn)
            }
            errorMsg != null -> {
                text = if (cached) "Нет связи • последние данные" else "Нет связи: $errorMsg"
                col = if (cached) color(R.color.warn) else color(R.color.down)
            }
            q.degraded == true -> {
                text = "Данные могут быть с задержкой"
                col = color(R.color.warn)
            }
            else -> {
                text = "Связь: OK • weekendindex.com"
                col = color(R.color.up)
            }
        }
        binding.statusText.text = text
        binding.statusText.setTextColor(col)
        binding.liveDot.backgroundTintList = ColorStateList.valueOf(col)
    }

    private fun updateTimeUi() {
        val q = lastQuote
        val timeText = quoteTimeText(q)
        binding.updatedText.text = timeText
        binding.updatedBigText.text = timeText
        val stale = q?.asOf?.let { System.currentTimeMillis() - it > 45_000L } ?: false
        val c = if (stale) color(R.color.warn) else color(R.color.muted)
        binding.updatedText.setTextColor(c)
        binding.updatedBigText.setTextColor(c)
        binding.sessionText.text = sessionText(q)

        val hour = ZonedDateTime.now(mskZone).hour
        val dim = Prefs.nightDim(this) && (hour >= 23 || hour < 7)
        binding.nightOverlay.alpha = if (dim) 0.45f else 0f
    }

    private fun quoteTimeText(q: Quote?): String {
        val asOf = q?.asOf ?: return "Котировка: —"
        val t = timeFmtMsk.format(Instant.ofEpochMilli(asOf))
        val ageSec = ((System.currentTimeMillis() - asOf) / 1000).coerceAtLeast(0)
        return if (ageSec > 45) "Котировка: $t МСК • устарела ($ageSec с)" else "Котировка: $t МСК"
    }

    private fun sessionText(q: Quote?): String {
        if (q == null) return ""
        if (q.weekend == true) return "Выходной режим торгов"
        val next = q.nextStocks ?: return ""
        val diff = next - System.currentTimeMillis()
        if (diff <= 0) return ""
        val h = diff / 3_600_000L
        val m = (diff % 3_600_000L) / 60_000L
        val s = (diff % 60_000L) / 1000L
        val label = if (q.stocksOpen == true) "До закрытия торгов" else "До открытия торгов"
        return String.format(Locale.US, "%s: %02d:%02d:%02d", label, h, m, s)
    }

    private fun updateMomentum() {
        val list = candles
        val cur = lastQuote?.price ?: list.lastOrNull()?.second
        if (list.size < 2 || cur == null) {
            binding.momentumText.visibility = View.GONE
            binding.momentumBigText.visibility = View.GONE
            return
        }
        val lastT = list.last().first
        fun pctAgo(seconds: Long): Double? {
            val target = lastT - seconds
            var base: Double? = null
            for ((t, c) in list) {
                if (t <= target) base = c else break
            }
            val b = base ?: return null
            if (b <= 0.0) return null
            return (cur - b) / b * 100.0
        }
        val h1 = pctAgo(3600)
        val h4 = pctAgo(4 * 3600)
        if (h1 == null && h4 == null) {
            binding.momentumText.visibility = View.GONE
            binding.momentumBigText.visibility = View.GONE
            return
        }
        val sb = SpannableStringBuilder()
        fun add(label: String, v: Double?) {
            sb.append(label).append(": ")
            if (v == null) {
                sb.append("—")
                return
            }
            val start = sb.length
            sb.append((if (v > 0) "+" else "") + fmt2(v) + "%")
            sb.setSpan(
                ForegroundColorSpan(if (v >= 0) color(R.color.up) else color(R.color.down)),
                start,
                sb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        add("За 1 час", h1)
        sb.append("    •    ")
        add("За 4 часа", h4)
        binding.momentumText.text = sb
        binding.momentumText.visibility = View.VISIBLE
        binding.momentumBigText.text = sb
        binding.momentumBigText.visibility = View.VISIBLE
    }

    private fun marketStatusText(q: Quote): CharSequence {
        val parts = mutableListOf<Pair<String, Boolean>>()
        q.stocksOpen?.let { parts.add("Акции" to it) }
        q.futuresOpen?.let { parts.add("Фьючерсы" to it) }
        q.forexOpen?.let { parts.add("Форекс" to it) }
        if (parts.isEmpty()) return "—"

        val sb = SpannableStringBuilder()
        val closedColor = Color.parseColor("#7C8794")
        parts.forEachIndexed { index, (name, open) ->
            if (index > 0) sb.append("\n")
            sb.append(name).append("  ")
            val start = sb.length
            sb.append(if (open) "● открыто" else "● закрыто")
            sb.setSpan(
                ForegroundColorSpan(if (open) color(R.color.up) else closedColor),
                start,
                sb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        return sb
    }

    private fun handleEvents(events: List<AlertEngine.Event>, title: String) {
        val up = events.last().up
        binding.alertBanner.setBackgroundResource(if (up) R.drawable.alert_up_bg else R.drawable.alert_down_bg)
        binding.alertBanner.setTextColor(if (up) Color.parseColor("#F2FFF7") else Color.parseColor("#FFF2F3"))
        binding.alertBanner.text = AlertEngine.historyLines().joinToString("\n")
        binding.alertBanner.visibility = View.VISIBLE
        handler.removeCallbacks(hideBannerRunnable)
        handler.postDelayed(hideBannerRunnable, 30_000L)

        binding.heroCard.setBackgroundResource(if (up) R.drawable.hero_card_alert_up else R.drawable.hero_card_alert_down)
        handler.removeCallbacks(restoreHeroRunnable)
        handler.postDelayed(restoreHeroRunnable, 2500L)

        Notifier.playTone(this, up)
        Notifier.notifyAlert(this, "Уведомление: $title", events.joinToString(" | ") { it.text })
    }

    private fun signedPct(v: Double): String = (if (v > 0) "+" else "") + fmt2(v) + "%"

    private fun signedPoints(v: Double): String = when {
        v > 0 -> "+" + fmtPrice(abs(v)) + " пт"
        v < 0 -> "\u2212" + fmtPrice(abs(v)) + " пт"
        else -> fmtPrice(0.0) + " пт"
    }

    private fun requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
            }
        }
    }

    private fun applyDrift() {
        val px = Prefs.driftPx(this).coerceIn(0, 80)
        val t = System.currentTimeMillis() / 1000.0
        val x = if (px == 0) 0f else (sin(t / 45.0) * px).toFloat()
        val y = if (px == 0) 0f else (cos(t / 70.0) * px * 0.6).toFloat()
        binding.content.translationX = x
        binding.content.translationY = y
        binding.priceOnlyContainer.translationX = x
        binding.priceOnlyContainer.translationY = y
    }

    private fun fmtPrice(v: Double?): String {
        if (v == null) return "—"
        val absV = abs(v)
        val dp = when {
            absV >= 1 -> 2
            absV >= 0.01 -> 4
            else -> 6
        }
        val nf = NumberFormat.getNumberInstance(Locale("ru"))
        nf.minimumFractionDigits = dp
        nf.maximumFractionDigits = dp
        return nf.format(v)
    }

    private fun fmt2(v: Double): String = String.format(Locale("ru"), "%.2f", v).replace('-', '\u2212')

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
        val priceOnly = Prefs.priceOnly(this)
        if (!priceOnly) showChrome()
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT -> {
                if (!priceOnly && (currentFocus is android.widget.Button || currentFocus is android.widget.ImageButton)) {
                    return super.onKeyDown(keyCode, event)
                }
                nextSlide(true); restartSlideTimer(); true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                if (!priceOnly && (currentFocus is android.widget.Button || currentFocus is android.widget.ImageButton)) {
                    return super.onKeyDown(keyCode, event)
                }
                prevSlide(true); restartSlideTimer(); true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (priceOnly) {
                    if (currentFocus !== binding.btnSettingsBig) binding.btnSettingsBig.requestFocus()
                    true
                } else if (binding.bottomBar.visibility != View.VISIBLE) {
                    showChrome()
                    binding.btnSettings.requestFocus()
                    true
                } else if (currentFocus !is android.widget.Button && currentFocus !is android.widget.ImageButton) {
                    binding.btnSettings.requestFocus()
                    true
                } else {
                    super.onKeyDown(keyCode, event)
                }
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                togglePause(); true
            }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS -> {
                openSettings(); true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    companion object {
        @Volatile
        var isForeground: Boolean = false
    }
}
