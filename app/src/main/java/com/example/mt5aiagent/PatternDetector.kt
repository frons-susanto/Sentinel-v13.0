package com.example.mt5aiagent

import kotlin.math.abs

object PatternDetector {
    data class PatternDetection(val name: String, val direction: String, val confidence: Float, val candleIndex: Int, val source: String = "RULE", val detail: String)
    data class DetectorResult(val detections: List<PatternDetection>, val bullishCount: Int, val bearishCount: Int, val neutralCount: Int)

    fun detect(candles: List<Candle>, lookback: Int = 5): DetectorResult {
        if (candles.size < 5) return DetectorResult(emptyList(), 0, 0, 0)
        val detections = mutableListOf<PatternDetection>()
        val startIdx = maxOf(2, candles.size - lookback - 1)

        for (i in startIdx until candles.size) {
            val candle = candles[i]; val prev = candles[i - 1]; val prev2 = if (i >= 2) candles[i - 2] else null
            val candleAge = candles.size - 1 - i
            if (candle.range <= 0.0) continue

            if (prev.isBearish && candle.isBullish && prev.bodySize > 0.0 && candle.open <= prev.close && candle.close >= prev.open && candle.bodySize > prev.bodySize * 1.2)
                detections.add(PatternDetection("Bullish Engulfing", "BULLISH", 0.95f, candleAge, "RULE", "Body ratio"))
            if (prev.isBullish && candle.isBearish && prev.bodySize > 0.0 && candle.open >= prev.close && candle.close <= prev.open && candle.bodySize > prev.bodySize * 1.2)
                detections.add(PatternDetection("Bearish Engulfing", "BEARISH", 0.95f, candleAge, "RULE", "Body ratio"))
            
            val bodyRatio = candle.bodySize / candle.range
            if (bodyRatio < 0.1) {
                val upperWick = candle.high - maxOf(candle.open, candle.close); val lowerWick = minOf(candle.open, candle.close) - candle.low
                val type = when { lowerWick > candle.bodySize * 3 && upperWick < candle.bodySize * 0.5 + 0.001 -> "Dragonfly Doji"; upperWick > candle.bodySize * 3 && lowerWick < candle.bodySize * 0.5 + 0.001 -> "Gravestone Doji"; else -> "Standard Doji" }
                val dir = when (type) { "Dragonfly Doji" -> "BULLISH"; "Gravestone Doji" -> "BEARISH"; else -> "NEUTRAL" }
                detections.add(PatternDetection(type, dir, 0.90f, candleAge, "RULE", "Body/range"))
            }
            if (candle.bodySize > 0.0) {
                val upperWick = candle.high - maxOf(candle.open, candle.close); val lowerWick = minOf(candle.open, candle.close) - candle.low
                val closePosition = (candle.close - candle.low) / candle.range
                if (lowerWick > candle.bodySize * 2 && upperWick < candle.bodySize * 0.5 && closePosition > 0.6)
                    detections.add(PatternDetection("Hammer", "BULLISH", 0.85f, candleAge, "RULE", "Lower wick"))
                if (upperWick > candle.bodySize * 2 && lowerWick < candle.bodySize * 0.5 && closePosition < 0.4)
                    detections.add(PatternDetection("Shooting Star", "BEARISH", 0.85f, candleAge, "RULE", "Upper wick"))
            }
        }
        val unique = detections.distinctBy { "${it.name}@${it.candleIndex}" }
        return DetectorResult(unique, unique.count { it.direction == "BULLISH" }, unique.count { it.direction == "BEARISH" }, unique.count { it.direction == "NEUTRAL" })
    }
}
