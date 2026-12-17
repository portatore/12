package com.weekendindex.nasdaqtv

import org.json.JSONObject

object QuoteParser {

    fun parse(body: String): Quote {
        val o = JSONObject(body)
        if (o.has("error")) throw IllegalStateException(o.optString("error"))
        val markets = o.optJSONObject("markets")
        val next = o.optJSONObject("next")
        val quality = o.optJSONObject("quality")
        return Quote(
            symbol = o.optString("symbol"),
            name = o.optString("name"),
            price = o.optDoubleNullable("price"),
            prevClose = o.optDoubleNullable("prevClose"),
            mark = o.optDoubleNullable("mark"),
            changeAbs = o.optDoubleNullable("changeAbs"),
            changePct = o.optDoubleNullable("changePct"),
            sinceCloseAbs = o.optDoubleNullable("sinceCloseAbs"),
            sinceClosePct = o.optDoubleNullable("sinceClosePct"),
            high24h = o.optDoubleNullable("high24h"),
            low24h = o.optDoubleNullable("low24h"),
            asOf = o.optLongOrNull("asOf"),
            stocksOpen = markets?.optBooleanOrNull("stocks"),
            futuresOpen = markets?.optBooleanOrNull("futures"),
            forexOpen = markets?.optBooleanOrNull("forex"),
            nextStocks = next?.optLongOrNull("stocks"),
            nextFutures = next?.optLongOrNull("futures"),
            nextForex = next?.optLongOrNull("forex"),
            weekend = o.optBooleanOrNull("weekend"),
            degraded = quality?.optBooleanOrNull("degraded"),
            venues = quality?.optIntOrNull("venues"),
            expectedVenues = quality?.optIntOrNull("expected"),
        )
    }

    private fun JSONObject.optDoubleNullable(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        val v = optDouble(key, Double.NaN)
        return if (v.isNaN()) null else v
    }

    private fun JSONObject.optLongOrNull(key: String): Long? {
        if (!has(key) || isNull(key)) return null
        val v = optLong(key, Long.MIN_VALUE)
        return if (v == Long.MIN_VALUE) null else v
    }

    private fun JSONObject.optIntOrNull(key: String): Int? {
        if (!has(key) || isNull(key)) return null
        val v = optInt(key, Int.MIN_VALUE)
        return if (v == Int.MIN_VALUE) null else v
    }

    private fun JSONObject.optBooleanOrNull(key: String): Boolean? {
        if (!has(key) || isNull(key)) return null
        return optBoolean(key)
    }
}
