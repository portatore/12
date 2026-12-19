package com.weekendindex.nasdaqtv

import android.content.Context

object Prefs {
    private const val FILE = "nasdaq_tv_prefs"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun symbol(ctx: Context): String {
        val raw = sp(ctx).getString("symbol", "nasdaq") ?: "nasdaq"
        val s = raw.trim().lowercase()
        return if (s.isEmpty()) "nasdaq" else s
    }
    fun setSymbol(ctx: Context, value: String) {
        sp(ctx).edit().putString("symbol", value.trim().lowercase()).apply()
    }

    // Интервал смены фоновых картинок (сек). 0 = выкл.
    fun slideSec(ctx: Context): Int = sp(ctx).getInt("slide_sec", 15)
    fun setSlideSec(ctx: Context, v: Int) = sp(ctx).edit().putInt("slide_sec", v).apply()

    fun refreshSec(ctx: Context): Int = sp(ctx).getInt("refresh_sec", 5)
    fun setRefreshSec(ctx: Context, v: Int) = sp(ctx).edit().putInt("refresh_sec", v).apply()

    fun alertAbove(ctx: Context): String = sp(ctx).getString("alert_above", "") ?: ""
    fun setAlertAbove(ctx: Context, v: String) = sp(ctx).edit().putString("alert_above", v).apply()

    fun alertBelow(ctx: Context): String = sp(ctx).getString("alert_below", "") ?: ""
    fun setAlertBelow(ctx: Context, v: String) = sp(ctx).edit().putString("alert_below", v).apply()

    fun alertMode(ctx: Context): String = sp(ctx).getString("alert_mode", "cross") ?: "cross" // cross|state
    fun setAlertMode(ctx: Context, v: String) = sp(ctx).edit().putString("alert_mode", v).apply()

    fun driftPx(ctx: Context): Int = sp(ctx).getInt("drift_px", 12)
    fun setDriftPx(ctx: Context, v: Int) = sp(ctx).edit().putInt("drift_px", v).apply()

    fun soundEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("sound_enabled", true)
    fun setSoundEnabled(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("sound_enabled", v).apply()

    fun gradientBg(ctx: Context): Boolean = sp(ctx).getBoolean("gradient_bg", true)
    fun setGradientBg(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("gradient_bg", v).apply()

    // Режим «только цена»: крупная цена и часы, остальные данные скрыты.
    fun priceOnly(ctx: Context): Boolean = sp(ctx).getBoolean("price_only", false)
    fun setPriceOnly(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("price_only", v).apply()

    // Диапазон графика на главном экране: 24, 12, 6 или 3 часа.
    fun chartHours(ctx: Context): Int {
        val v = sp(ctx).getInt("chart_hours", 24)
        return if (v == 3 || v == 6 || v == 12) v else 24
    }
    fun setChartHours(ctx: Context, v: Int) {
        val h = if (v == 3 || v == 6 || v == 12) v else 24
        sp(ctx).edit().putInt("chart_hours", h).apply()
    }

    // Живое звёздное небо на фоне (реальное положение звёзд по времени и часовому поясу).
    fun skyBg(ctx: Context): Boolean = sp(ctx).getBoolean("sky_bg", true)
    fun setSkyBg(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("sky_bg", v).apply()

    // Ночное приглушение экрана (23:00-07:00 МСК).
    fun nightDim(ctx: Context): Boolean = sp(ctx).getBoolean("night_dim", false)
    fun setNightDim(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("night_dim", v).apply()

    // Уведомление о пробое 24ч максимума/минимума.
    fun breakoutAlert(ctx: Context): Boolean = sp(ctx).getBoolean("breakout_alert", false)
    fun setBreakoutAlert(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("breakout_alert", v).apply()

    // Импульс: изменение цены на X% за N минут (X = 0 -> выкл).
    fun impulsePct(ctx: Context): Double {
        val raw = sp(ctx).getString("impulse_pct", "0") ?: "0"
        return raw.replace(',', '.').toDoubleOrNull()?.coerceIn(0.0, 100.0) ?: 0.0
    }
    fun setImpulsePct(ctx: Context, v: Double) = sp(ctx).edit().putString("impulse_pct", v.toString()).apply()

    fun impulseMin(ctx: Context): Int = sp(ctx).getInt("impulse_min", 15).coerceIn(1, 240)
    fun setImpulseMin(ctx: Context, v: Int) = sp(ctx).edit().putInt("impulse_min", v).apply()

    // Кэш последней котировки (JSON ответа API) для оффлайн-режима.
    fun lastQuote(ctx: Context): String = sp(ctx).getString("last_quote", "") ?: ""
    fun setLastQuote(ctx: Context, v: String) = sp(ctx).edit().putString("last_quote", v).apply()

    // Подсказка о разрешении «Поверх других приложений» уже показывалась.
    fun overlayAsked(ctx: Context): Boolean = sp(ctx).getBoolean("overlay_asked", false)
    fun setOverlayAsked(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("overlay_asked", v).apply()

    // Фоновый режим (только оповещения): когда панель не на экране, приложение следит за ценой
    // в фоне и присылает только оповещения (звук, уведомление, плашку). Если выключен — при уходе
    // с панели фоновый сервис останавливается, оповещения работают только при открытой панели.
    fun bgMode(ctx: Context): Boolean = sp(ctx).getBoolean("bg_mode", true)
    fun setBgMode(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("bg_mode", v).apply()

    // Приложение включено на телевизоре. Выключение останавливает сервис, уведомления и автозапуск;
    // повторный запуск приложения с ТВ снова включает его.
    fun appEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("app_enabled", true)
    fun setAppEnabled(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("app_enabled", v).apply()
}
