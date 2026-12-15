package com.weekendindex.nasdaqtv

import android.content.Context

object Prefs {
    private const val FILE = "nasdaq_tv_prefs"

    fun symbols(ctx: Context): MutableList<String> {
        val raw = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getString("symbols", "nasdaq,sp500,gold,bitcoin") ?: "nasdaq"
        val list = raw.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toMutableList()
        return if (list.isEmpty()) mutableListOf("nasdaq") else list
    }

    fun setSymbols(ctx: Context, value: String) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString("symbols", value).apply()
    }

    fun rotateSec(ctx: Context): Int = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getInt("rotate_sec", 20)
    fun setRotateSec(ctx: Context, v: Int) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putInt("rotate_sec", v).apply()

    fun refreshSec(ctx: Context): Int = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getInt("refresh_sec", 5)
    fun setRefreshSec(ctx: Context, v: Int) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putInt("refresh_sec", v).apply()

    fun alertAbove(ctx: Context): String = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("alert_above", "") ?: ""
    fun setAlertAbove(ctx: Context, v: String) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString("alert_above", v).apply()

    fun alertBelow(ctx: Context): String = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("alert_below", "") ?: ""
    fun setAlertBelow(ctx: Context, v: String) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString("alert_below", v).apply()

    fun alertMode(ctx: Context): String = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("alert_mode", "cross") ?: "cross" // cross|state
    fun setAlertMode(ctx: Context, v: String) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString("alert_mode", v).apply()

    fun driftPx(ctx: Context): Int = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getInt("drift_px", 18)
    fun setDriftPx(ctx: Context, v: Int) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putInt("drift_px", v).apply()

    fun soundEnabled(ctx: Context): Boolean = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean("sound_enabled", true)
    fun setSoundEnabled(ctx: Context, v: Boolean) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean("sound_enabled", v).apply()
}
