package com.weekendindex.nasdaqtv

import android.content.Context
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Общая логика уведомлений. Используется и экраном (MainActivity), и фоновым сервисом.
 * Работает в главном потоке процесса.
 */
object AlertEngine {
    enum class Kind {
        LEVEL_ABOVE,   // пробой установленной цены вверх
        LEVEL_BELOW,   // пробой установленной цены вниз
        DAY_HIGH,      // пробой максимума цены за день
        DAY_LOW,       // пробой минимума цены за день
        IMPULSE        // импульс: изменение цены на X% за N минут
    }

    /**
     * @param up направление события (рост — зелёный, падение — красный)
     * @param text короткий заголовок события
     * @param price текущая цена в момент события
     * @param level пробитый уровень (установленная цена, предыдущий максимум/минимум)
     */
    data class Event(
        val up: Boolean,
        val text: String,
        val kind: Kind = Kind.IMPULSE,
        val price: Double? = null,
        val level: Double? = null,
    )

    private var lastPrice: Double? = null
    private var aboveState = false
    private var belowState = false
    private var prevHigh24: Double? = null
    private var prevLow24: Double? = null
    private var lastBreakoutUp = 0L
    private var lastBreakoutDown = 0L
    private var lastAboveFire = 0L
    private var lastBelowFire = 0L
    private var lastImpulseUp = 0L
    private var lastImpulseDown = 0L
    private val samples = ArrayDeque<Pair<Long, Double>>()
    private val history = ArrayDeque<String>()

    fun resetForNewSymbol() {
        lastPrice = null
        aboveState = false
        belowState = false
        prevHigh24 = null
        prevLow24 = null
        samples.clear()
    }

    fun historyLines(): List<String> = history.toList()

    fun check(ctx: Context, q: Quote): List<Event> {
        val p = q.price ?: return emptyList()
        val now = System.currentTimeMillis()
        val prev = lastPrice
        lastPrice = p

        samples.addLast(now to p)
        while (samples.isNotEmpty() && now - samples.first().first > 2 * 3_600_000L) {
            samples.removeFirst()
        }

        val events = mutableListOf<Event>()
        val mode = Prefs.alertMode(ctx)

        // Установленная цена: уровень "выше"
        val above = Prefs.alertAbove(ctx).trim().replace(',', '.').toDoubleOrNull()
        if (above != null) {
            val isAbove = p >= above
            val hit = if (mode == "cross") (prev != null && prev < above && p >= above)
            else (isAbove && !aboveState)
            if (hit && now - lastAboveFire > 60_000L) {
                lastAboveFire = now
                events.add(
                    Event(
                        up = true,
                        text = "Пробитие установленной цены ${fmt(above)}",
                        kind = Kind.LEVEL_ABOVE,
                        price = p,
                        level = above
                    )
                )
            }
            aboveState = isAbove
        } else aboveState = false

        // Установленная цена: уровень "ниже"
        val below = Prefs.alertBelow(ctx).trim().replace(',', '.').toDoubleOrNull()
        if (below != null) {
            val isBelow = p <= below
            val hit = if (mode == "cross") (prev != null && prev > below && p <= below)
            else (isBelow && !belowState)
            if (hit && now - lastBelowFire > 60_000L) {
                lastBelowFire = now
                events.add(
                    Event(
                        up = false,
                        text = "Пробитие установленной цены ${fmt(below)}",
                        kind = Kind.LEVEL_BELOW,
                        price = p,
                        level = below
                    )
                )
            }
            belowState = isBelow
        } else belowState = false

        // Пробой максимума/минимума цены за день (24ч)
        if (Prefs.breakoutAlert(ctx)) {
            val ph = prevHigh24
            val pl = prevLow24
            if (ph != null && p > ph && now - lastBreakoutUp > 300_000L) {
                lastBreakoutUp = now
                events.add(
                    Event(
                        up = true,
                        text = "Пробитие максимума цены за день",
                        kind = Kind.DAY_HIGH,
                        price = p,
                        level = ph
                    )
                )
            }
            if (pl != null && p < pl && now - lastBreakoutDown > 300_000L) {
                lastBreakoutDown = now
                events.add(
                    Event(
                        up = false,
                        text = "Пробитие минимума цены за день",
                        kind = Kind.DAY_LOW,
                        price = p,
                        level = pl
                    )
                )
            }
        }
        q.high24h?.let { prevHigh24 = it }
        q.low24h?.let { prevLow24 = it }

        // Импульс: изменение цены на X% за N минут
        val impulsePct = Prefs.impulsePct(ctx)
        val impulseMin = Prefs.impulseMin(ctx).coerceIn(1, 240)
        if (impulsePct > 0.0) {
            val windowMs = impulseMin * 60_000L
            val targetTs = now - windowMs
            var base: Double? = null
            for ((ts, price) in samples) {
                if (ts <= targetTs + 30_000L) base = price else break
            }
            if (base == null) {
                val first = samples.peekFirst()
                if (first != null && now - first.first >= windowMs / 2) base = first.second
            }
            if (base != null && base > 0.0) {
                val delta = (p - base) / base * 100.0
                if (delta >= impulsePct && now - lastImpulseUp > 300_000L) {
                    lastImpulseUp = now
                    events.add(
                        Event(
                            up = true,
                            text = "Импульс: +${fmt2(delta)}% за $impulseMin мин",
                            kind = Kind.IMPULSE,
                            price = p,
                            level = base
                        )
                    )
                } else if (delta <= -impulsePct && now - lastImpulseDown > 300_000L) {
                    lastImpulseDown = now
                    events.add(
                        Event(
                            up = false,
                            text = "Импульс: ${fmt2(delta)}% за $impulseMin мин",
                            kind = Kind.IMPULSE,
                            price = p,
                            level = base
                        )
                    )
                }
            }
        }

        if (events.isNotEmpty()) {
            val t = SimpleDateFormat("HH:mm:ss", Locale("ru")).format(Date())
            events.forEach { e ->
                history.addLast("$t  ${e.text}")
                while (history.size > 4) history.removeFirst()
            }
        }
        return events
    }

    /** Вторая строка для всплывающей плашки: название инструмента, текущая цена и пробитый уровень. */
    fun detail(e: Event, title: String): String {
        val price = e.price?.let { fmt(it) } ?: "—"
        return when (e.kind) {
            Kind.DAY_HIGH, Kind.DAY_LOW -> {
                val lvl = e.level?.let { fmt(it) }
                if (lvl != null) "$title • $price  (было $lvl)" else "$title • $price"
            }
            Kind.LEVEL_ABOVE, Kind.LEVEL_BELOW -> "$title • текущая цена $price"
            Kind.IMPULSE -> "$title • $price"
        }
    }

    fun fmt(v: Double): String {
        val absV = abs(v)
        val dp = when {
            absV >= 1 -> 2
            absV >= 0.01 -> 4
            else -> 6
        }
        val nf = NumberFormat.getNumberInstance(Locale("ru"))
        nf.minimumFractionDigits = dp
        nf.maximumFractionDigits = dp
        return nf.format(v).replace('-', '\u2212')
    }

    private fun fmt2(v: Double): String = String.format(Locale("ru"), "%.2f", v).replace('-', '\u2212')
}
