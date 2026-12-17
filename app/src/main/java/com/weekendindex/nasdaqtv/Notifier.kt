package com.weekendindex.nasdaqtv

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object Notifier {
    const val ALERT_CHANNEL = "price_alerts"
    const val SERVICE_CHANNEL = "price_watch"

    private var tone: ToneGenerator? = null

    fun createChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(
                    ALERT_CHANNEL,
                    "Ценовые уведомления",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Уведомления о достижении и пробое уровней цены"
                    enableVibration(true)
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    SERVICE_CHANNEL,
                    "Фоновый мониторинг",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Постоянное уведомление о работе мониторинга цены"
                    setShowBadge(false)
                }
            )
        }
    }

    fun notifyAlert(ctx: Context, title: String, text: String) {
        val granted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!granted) return
        val nm = NotificationManagerCompat.from(ctx)
        val n = NotificationCompat.Builder(ctx, ALERT_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        try {
            nm.notify((System.currentTimeMillis() % 100000).toInt(), n)
        } catch (_: SecurityException) {
        }
    }

    // Разные сигналы: рост - выше тон, падение - ниже.
    fun playTone(ctx: Context, up: Boolean) {
        if (!Prefs.soundEnabled(ctx)) return
        try {
            val t = tone ?: ToneGenerator(AudioManager.STREAM_MUSIC, 100).also { tone = it }
            val kind = if (up) ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD else ToneGenerator.TONE_CDMA_ABBR_ALERT
            t.startTone(kind, 350)
        } catch (_: Exception) {
        }
    }
}
