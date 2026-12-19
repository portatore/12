package com.weekendindex.nasdaqtv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            // Автозапуск только если приложение включено на ТВ и разрешён фоновый режим
            if (!Prefs.appEnabled(context) || !Prefs.bgMode(context)) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, AlertService::class.java))
            } catch (_: Exception) {
            }
        }
    }
}
