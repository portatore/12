package com.weekendindex.nasdaqtv

import android.app.Notification
import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Фоновый мониторинг цены: проверяет котировку, когда приложение не на экране,
 * и присылает уведомления при срабатывании алертов.
 */
class AlertService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .callTimeout(10, TimeUnit.SECONDS)
        .build()
    private var inFlight = false
    private var lastSymbol: String = ""

    private val poll = object : Runnable {
        override fun run() {
            if (!Prefs.appEnabled(this@AlertService) || !Prefs.bgMode(this@AlertService)) {
                stopSelf()
                return
            }
            if (!MainActivity.isForeground) fetch()
            handler.postDelayed(this, 15_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        Notifier.createChannels(this)
        val n: Notification = NotificationCompat.Builder(this, Notifier.SERVICE_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Мониторинг цены")
            .setContentText("Проверка котировок и уведомления")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        startForeground(1001, n)
        handler.post(poll)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Не работаем, если приложение выключено на ТВ или фоновый режим отключён
        if (!Prefs.appEnabled(this) || !Prefs.bgMode(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(poll)
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun fetch() {
        if (inFlight) return
        if (!Prefs.appEnabled(this) || !Prefs.bgMode(this)) return
        val sym = Prefs.symbol(this)
        if (sym != lastSymbol) {
            AlertEngine.resetForNewSymbol()
            lastSymbol = sym
        }
        val url = "https://www.weekendindex.com/api/quote.php?symbol=$sym"
        val req = Request.Builder().url(url).header("User-Agent", "NasdaqTVDashboard/1.0").build()
        inFlight = true
        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                inFlight = false
            }

            override fun onResponse(call: Call, response: Response) {
                inFlight = false
                response.use {
                    if (!it.isSuccessful) return
                    val body = it.body?.string().orEmpty()
                    val q = try {
                        QuoteParser.parse(body)
                    } catch (_: Exception) {
                        return
                    }
                    if (q.symbol.isNotBlank() && q.symbol.lowercase() != Prefs.symbol(this@AlertService)) return
                    handler.post {
                        // Пока ждали ответ, приложение могли выключить или снять фоновый режим
                        if (!Prefs.appEnabled(this@AlertService) || !Prefs.bgMode(this@AlertService)) return@post
                        if (MainActivity.isForeground) return@post
                        val events = AlertEngine.check(this@AlertService, q)
                        if (events.isNotEmpty()) {
                            val title = q.name.ifBlank { q.symbol.uppercase() }
                            events.forEach { e ->
                                Notifier.notifyAlert(this@AlertService, title, e.text)
                                Notifier.playTone(this@AlertService, e.up)
                            }
                            // Плашка внизу экрана поверх фильма/другого приложения
                            AlertOverlay.show(this@AlertService, title, events)
                        }
                    }
                }
            }
        })
    }
}
