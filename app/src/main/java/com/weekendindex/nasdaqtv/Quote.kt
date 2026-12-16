package com.weekendindex.nasdaqtv

data class Quote(
    val symbol: String,
    val name: String,
    val price: Double?,
    val prevClose: Double?,
    val changeAbs: Double?,
    val changePct: Double?,
    val sinceCloseAbs: Double?,
    val sinceClosePct: Double?,
    val high24h: Double?,
    val low24h: Double?,
    val asOf: Long?,
    val stocksOpen: Boolean?,
    val futuresOpen: Boolean?,
    val forexOpen: Boolean?,
)
