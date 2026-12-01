package com.example.mt5aiagent

data class Candle(
    val timestamp: Long = 0L,
    val open: Double = 0.0,
    val high: Double = 0.0,
    val low: Double = 0.0,
    val close: Double = 0.0,
    val volume: Double = 0.0
) {
    // ═══ EXTENSION PROPERTIES ═══
    val bodySize: Double get() = Math.abs(close - open)
    val range: Double get() = high - low
    val upperWick: Double get() = high - Math.max(open, close)
    val lowerWick: Double get() = Math.min(open, close) - low
    val isBullish: Boolean get() = close > open
    val isBearish: Boolean get() = close < open
    val isDoji: Boolean get() = bodySize < range * 0.1
    val midpoint: Double get() = (high + low) / 2.0
    val bodyRatio: Double get() = if (range > 0) bodySize / range else 0.0
    
    fun isValid(): Boolean = high >= low && range >= 0.0
    fun getDirection(): String = when {
        isBullish -> "BULLISH"
        isBearish -> "BEARISH"
        else -> "NEUTRAL"
    }
}
