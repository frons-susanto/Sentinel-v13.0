package com.example.mt5aiagent

import java.util.Locale

object WickAnalyzer {
    data class WickInfo(val upperWickRatio: Float, val lowerWickRatio: Float, val isUpperSpike: Boolean, val isLowerSpike: Boolean, val avgBodySize: Float)
    
    @Volatile private var cachedInfo: WickInfo? = null
    @Volatile private var lastAnalyzeTime: Long = 0L
    private const val CACHE_TTL_MS = 60_000L

    fun analyze(candles: List<Candle>): WickInfo {
        val now = System.currentTimeMillis()
        val cached = cachedInfo
        if (cached != null && now - lastAnalyzeTime < CACHE_TTL_MS) return cached

        if (candles.isEmpty()) return WickInfo(0f, 0f, false, false, 0f)
        val last = candles.last()
        val avgBody = candles.takeLast(10).map { it.bodySize }.average().toFloat()
        
        val upperWick = last.high - maxOf(last.open, last.close)
        val lowerWick = minOf(last.open, last.close) - last.low
        
        val info = WickInfo(
            upperWickRatio = if (last.bodySize > 0) (upperWick / last.bodySize).toFloat() else 0f,
            lowerWickRatio = if (last.bodySize > 0) (lowerWick / last.bodySize).toFloat() else 0f,
            isUpperSpike = upperWick > (avgBody * 3) && upperWick > 1.0,
            isLowerSpike = lowerWick > (avgBody * 3) && lowerWick > 1.0,
            avgBodySize = avgBody
        )
        cachedInfo = info; lastAnalyzeTime = now
        return info
    }

    fun formatForPrompt(info: WickInfo): String {
        return "Wick: Upper=${String.format(Locale.US, "%.1f", info.upperWickRatio)}x, Lower=${String.format(Locale.US, "%.1f", info.lowerWickRatio)}x" +
               if (info.isUpperSpike) " [UPPER SPIKE]" else if (info.isLowerSpike) " [LOWER SPIKE]" else ""
    }

    fun invalidateCache() { cachedInfo = null; lastAnalyzeTime = 0L }
}
