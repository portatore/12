package com.weekendindex.nasdaqtv

import android.content.Context

object Prefs {
    private const val FILE = "nasdaq_tv_prefs"

    fun symbol(ctx: Context): String {
        val raw = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getString("symbol", "nasdaq") ?: "nasdaq"
        val s = raw.trim().lowercase()
        return if (s.isEmpty()) "nasdaq" else s
    }
    fun setSymbol(ctx: Context, value: String) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString("symbol", value.trim().lowercase()).apply()
    }

    // Интервал смены фоновых картинок (сек). 0 = выкл.
    fun slideSec(ctx: Context): Int = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getInt("slide_sec", 15)
    fun setSlideSec(ctx: Context, v: Int) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putInt("slide_sec", v).apply()

    fun refreshSec(ctx: Context): Int = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getInt("refresh_sec", 5)
    fun setRefreshSec(ctx: Context, v: Int) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putInt("refresh_sec", v).apply()

    fun alertAbove(ctx: Context): String = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("alert_above", "") ?: ""
    fun setAlertAbove(ctx: Context, v: String) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString("alert_above", v).apply()

    fun alertBelow(ctx: Context): String = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("alert_below", "") ?: ""
    fun setAlertBelow(ctx: Context, v: String) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString("alert_below", v).apply()

    fun alertMode(ctx: Context): String = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("alert_mode", "cross") ?: "cross" // cross|state
    fun setAlertMode(ctx: Context, v: String) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString("alert_mode", v).apply()

    fun driftPx(ctx: Context): Int = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getInt("drift_px", 12)
    fun setDriftPx(ctx: Context, v: Int) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putInt("drift_px", v).apply()

    fun soundEnabled(ctx: Context): Boolean = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean("sound_enabled", true)
    fun setSoundEnabled(ctx: Context, v: Boolean) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean("sound_enabled", v).apply()

    fun showChart(ctx: Context): Boolean = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean("show_chart", true)
    fun setShowChart(ctx: Context, v: Boolean) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean("show_chart", v).apply()

    fun gradientBg(ctx: Context): Boolean = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean("gradient_bg", true)
    fun setGradientBg(ctx: Context, v: Boolean) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean("gradient_bg", v).apply()
}
