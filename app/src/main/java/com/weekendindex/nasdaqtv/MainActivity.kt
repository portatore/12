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
import kotlin.math.roundToInt
import kotlin.math.sin

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val handler = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    private var symbols: MutableList<String> = mutableListOf("nasdaq")
    private var symbolIndex = 0
    private var paused = false
    private var lastPrices = mutableMapOf<String, Double>()
    private var alertState = mutableMapOf<String, Pair<Boolean, Boolean>>() // above,below fired-state
    private var tone: ToneGenerator? = null

    private val mskZone = ZoneId.of("Europe/Moscow")
    private val nyZone = ZoneId.of("America/New_York")
    private val timeFmtMsk = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(mskZone)
    private val dateFmtMsk = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy ' (МСК)'", Locale("ru")).withZone(mskZone)
    private val timeFmtNy = DateTimeFormatter.ofPattern("EEE, MMM d HH:mm:ss", Locale.US).withZone(nyZone)

    private val tickClock = object : Runnable {
        override fun run() {
            val now = Instant.now()
            binding.clockText.text = timeFmtMsk.format(now)
            binding.dateText.text = dateFmtMsk.format(now).replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale("ru")) else it.toString() }
            binding.nyText.text = "New York: " + timeFmtNy.format(now)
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

    private val rotateRunnable = object : Runnable {
        override fun run() {
            val rotate = Prefs.rotateSec(this@MainActivity)
            if (!paused && rotate > 0 && symbols.size > 1) {
                symbolIndex = (symbolIndex + 1) % symbols.size
                updateSlideLabel()
                fetchCurrent()
            }
            handler.postDelayed(this, ((rotate.coerceAtLeast(5)) * 1000).toLong())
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
        binding.btnNext.setOnClickListener { nextSymbol() }
        binding.btnPrev.setOnClickListener { prevSymbol() }
        binding.btnRefresh.setOnClickListener { fetchCurrent(manual = true) }

        // Make buttons D-pad friendly
        binding.btnSettings.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        loadConfig()
        handler.removeCallbacksAndMessages(null)
        handler.post(tickClock)
        handler.post(refreshRunnable)
        handler.postDelayed(rotateRunnable, (Prefs.rotateSec(this).coerceAtLeast(5) * 1000).toLong())
        updateSlideLabel()
        fetchCurrent()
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
        symbols = Prefs.symbols(this)
        if (symbolIndex >= symbols.size) symbolIndex = 0
        binding.btnPause.text = if (paused) "Продолжить" else "Пауза"
    }

    private fun currentSymbol(): String = symbols[symbolIndex % symbols.size]

    private fun togglePause() {
        paused = !paused
        binding.btnPause.text = if (paused) "Продолжить" else "Пауза"
        updateSlideLabel()
        Toast.makeText(this, if (paused) "Слайд-шоу на паузе" else "Слайд-шоу запущено", Toast.LENGTH_SHORT).show()
    }

    private fun nextSymbol() {
        if (symbols.isEmpty()) return
        symbolIndex = (symbolIndex + 1) % symbols.size
        updateSlideLabel(); fetchCurrent()
    }

    private fun prevSymbol() {
        if (symbols.isEmpty()) return
        symbolIndex = (symbolIndex - 1 + symbols.size) % symbols.size
        updateSlideLabel(); fetchCurrent()
    }

    private fun updateSlideLabel() {
        val sym = currentSymbol()
        val total = symbols.size
        val rot = Prefs.rotateSec(this)
        val status = if (paused) " [пауза]" else if (rot <= 0 || total <= 1) "" else " (каждые ${rot}с)"
        binding.slideText.text = "Слайд ${symbolIndex + 1}/$total: ${sym.uppercase()}$status"
    }

    private fun fetchCurrent(manual: Boolean = false) {
        val symbol = currentSymbol()
        val url = "https://www.weekendindex.com/api/quote.php?symbol=$symbol"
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
        binding.symbolText.text = q.name.ifBlank { q.symbol.uppercase() }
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
        binding.changeAbsText.text = if (absV == null) "—" else (if (absV > 0) "+" else "") + fmtPrice(absV)
        binding.changePctText.setTextColor(changeColor)
        binding.changeAbsText.setTextColor(changeColor)

        val sc = q.sinceClosePct
        val scColor = when {
            sc == null -> color(R.color.muted)
            sc >= 0 -> color(R.color.up)
            else -> color(R.color.down)
        }
        binding.sinceCloseText.text = (if (sc == null) "—" else (if (sc > 0) "+" else "") + fmt2(sc) + "%") + " since close"
        binding.sinceCloseText.setTextColor(scColor)

        binding.statsText.text = "24h High: ${fmtPrice(q.high24h)}   24h Low: ${fmtPrice(q.low24h)}   Prev close: ${fmtPrice(q.prevClose)}"

        val mParts = mutableListOf<String>()
        q.stocksOpen?.let { mParts.add("Stocks: " + if (it) "open" else "closed") }
        q.futuresOpen?.let { mParts.add("Futures: " + if (it) "open" else "closed") }
        q.forexOpen?.let { mParts.add("Forex: " + if (it) "open" else "closed") }
        binding.marketText.text = if (mParts.isEmpty()) "—" else mParts.joinToString("   •   ")

        val nowStr = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(mskZone).format(Instant.now())
        binding.updatedText.text = "Обновление: $nowStr МСК"
        binding.updatedText.setTextColor(color(R.color.up))
        binding.statusText.text = "Связь OK • weekendindex.com"
        binding.statusText.setTextColor(color(R.color.up))

        checkAlerts(q)
        updateSlideLabel()
    }

    private fun checkAlerts(q: Quote) {
        val p = q.price ?: return
        val sym = q.symbol.ifBlank { currentSymbol() }
        val prev = lastPrices[sym]
        lastPrices[sym] = p

        val above = Prefs.alertAbove(this).trim().toDoubleOrNull()
        val below = Prefs.alertBelow(this).trim().toDoubleOrNull()
        val mode = Prefs.alertMode(this)
        val st = alertState[sym] ?: Pair(false, false)
        var aboveState = st.first
        var belowState = st.second
        val fired = mutableListOf<String>()

        if (above != null) {
            val isAbove = p >= above
            if (mode == "cross") {
                if (prev != null && prev < above && p >= above) fired.add("Пробитие ВВЕРХ: ${fmtPrice(p)} >= ${fmtPrice(above)}")
            } else {
                if (isAbove && !aboveState) fired.add("Цена выше уровня: ${fmtPrice(p)} >= ${fmtPrice(above)}")
            }
            aboveState = isAbove
        } else aboveState = false

        if (below != null) {
            val isBelow = p <= below
            if (mode == "cross") {
                if (prev != null && prev > below && p <= below) fired.add("Пробитие ВНИЗ: ${fmtPrice(p)} <= ${fmtPrice(below)}")
            } else {
                if (isBelow && !belowState) fired.add("Цена ниже уровня: ${fmtPrice(p)} <= ${fmtPrice(below)}")
            }
            belowState = isBelow
        } else belowState = false

        alertState[sym] = Pair(aboveState, belowState)

        if (fired.isNotEmpty()) {
            val msg = fired.joinToString(" | ")
            showAlertBanner("${q.name.ifBlank { sym }}: $msg")
            playAlertSound()
            showNotification("Алерт цены: ${q.name.ifBlank { sym }}", msg)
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
            val channel = NotificationChannel(CHANNEL_ID, "Ценовые алерты", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Уведомления о достижении/пробитии уровней цены"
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
            binding.card.translationX = 0f
            binding.card.translationY = 0f
            return
        }
        val t = System.currentTimeMillis() / 1000.0
        val x = (sin(t / 45.0) * px).toFloat()
        val y = (cos(t / 60.0) * px * 0.6).toFloat()
        binding.card.translationX = x
        binding.card.translationY = y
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

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT -> { nextSymbol(); true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { prevSymbol(); true }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { togglePause(); true }
            KeyEvent.KEYCODE_MENU -> { startActivity(Intent(this, SettingsActivity::class.java)); true }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    companion object {
        private const val CHANNEL_ID = "price_alerts"
    }
}
