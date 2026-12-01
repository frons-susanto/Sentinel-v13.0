package com.example.mt5aiagent

import java.util.Locale

object TrapDetector {

    data class TrapResult(
        val trapType: String,
        val direction: String,
        val confidence: Float,
        val severity: Int,
        val candleAge: Int,
        val detail: String
    )

    private const val MIN_CANDLES = 8
    private const val TREND_LOOKBACK = 8
    private const val SWEEP_LOOKBACK = 20

    fun detect(candles: List<Candle>): List<TrapResult> {
        if (candles.size < MIN_CANDLES) return emptyList()
        val results = mutableListOf<TrapResult>()
        val startIdx = maxOf(3, candles.size - 3)
        for (i in startIdx until candles.size) {
            val candle = candles[i]
            if (candle.range <= 0.0) continue
            detectBullTrap(candles, i)?.let { results.add(it) }
            detectBearTrap(candles, i)?.let { results.add(it) }
            detectStopHunt(candles, i)?.let { results.add(it) }
            detectLiquiditySweep(candles, i)?.let { results.add(it) }
            detectFakeBreakout(candles, i)?.let { results.add(it) }
        }
        return results.distinctBy { "${it.trapType}@${it.candleAge}" }
    }

    private fun detectBullTrap(candles: List<Candle>, idx: Int): TrapResult? {
        if (idx < 2) return null
        val c = candles[idx]
        val prev = candles[idx - 1]
        val prev2 = candles[idx - 2]
        if (prev.range <= 0.0 || c.range <= 0.0 || prev2.range <= 0.0) return null
        if (prev.bodySize < prev.range * 0.3) return null
        val age = candles.size - 1 - idx
        val histHigh = if (idx >= 2 + TREND_LOOKBACK) {
            candles.subList(idx - 2 - TREND_LOOKBACK, idx - 2).maxOfOrNull { it.high }
        } else null
        val prev2Breakout = prev2.isBullish && histHigh != null && histHigh > 0.0 && prev2.high > histHigh
        val prev2StrongBull = prev2.isBullish && prev2.bodySize > prev2.range * 0.6
        val prevUpperWick = prev.high - maxOf(prev.open, prev.close)
        val prevRejection = prev.isBullish && prevUpperWick > prev.bodySize * 1.5
        val cConfirmsBearish = c.isBearish && c.close < prev.low
        if ((prev2Breakout || prev2StrongBull) && prevRejection && cConfirmsBearish) {
            return TrapResult("BULL_TRAP", "BEARISH", 0.85f, 2, age,
                "Bull trap: breakout @${fmt(prev2.high)}, reject wick ${fmt(prevUpperWick)}")
        }
        val histHigh2 = if (idx >= TREND_LOOKBACK) {
            candles.subList(idx - TREND_LOOKBACK, idx).maxOfOrNull { it.high }
        } else null
        if (histHigh2 != null && histHigh2 > 0.0 && c.high > histHigh2 * 1.001 && c.close < histHigh2) {
            return TrapResult("BULL_TRAP", "BEARISH", 0.72f, 2, age,
                "Bull trap: wick pierced high ${fmt(histHigh2)}")
        }
        return null
    }

    private fun detectBearTrap(candles: List<Candle>, idx: Int): TrapResult? {
        if (idx < 2) return null
        val c = candles[idx]
        val prev = candles[idx - 1]
        val prev2 = candles[idx - 2]
        if (prev.range <= 0.0 || c.range <= 0.0 || prev2.range <= 0.0) return null
        if (prev.bodySize < prev.range * 0.3) return null
        val age = candles.size - 1 - idx
        val histLow = if (idx >= 2 + TREND_LOOKBACK) {
            candles.subList(idx - 2 - TREND_LOOKBACK, idx - 2).minOfOrNull { it.low }
        } else null
        val prev2Breakdown = prev2.isBearish && histLow != null && histLow > 0.0 && prev2.low < histLow
        val prev2StrongBear = prev2.isBearish && prev2.bodySize > prev2.range * 0.6
        val prevLowerWick = minOf(prev.open, prev.close) - prev.low
        val prevRejection = prev.isBearish && prevLowerWick > prev.bodySize * 1.5
        val cConfirmsBullish = c.isBullish && c.close > prev.high
        if ((prev2Breakdown || prev2StrongBear) && prevRejection && cConfirmsBullish) {
            return TrapResult("BEAR_TRAP", "BULLISH", 0.85f, 2, age,
                "Bear trap: breakdown @${fmt(prev2.low)}, reject wick ${fmt(prevLowerWick)}")
        }
        val histLow2 = if (idx >= TREND_LOOKBACK) {
            candles.subList(idx - TREND_LOOKBACK, idx).minOfOrNull { it.low }
        } else null
        if (histLow2 != null && histLow2 > 0.0 && c.low < histLow2 * 0.999 && c.close > histLow2) {
            return TrapResult("BEAR_TRAP", "BULLISH", 0.72f, 2, age,
                "Bear trap: wick pierced low ${fmt(histLow2)}")
        }
        return null
    }

    private fun detectStopHunt(candles: List<Candle>, idx: Int): TrapResult? {
        if (idx < 3) return null
        val c = candles[idx]
        if (c.range <= 0.0 || c.bodySize <= 0.0) return null
        val age = candles.size - 1 - idx
        val upperWick = c.high - maxOf(c.open, c.close)
        val lowerWick = minOf(c.open, c.close) - c.low
        val histHigh = if (idx >= TREND_LOOKBACK) candles.subList(idx - TREND_LOOKBACK, idx).maxOfOrNull { it.high } else null
        val histLow = if (idx >= TREND_LOOKBACK) candles.subList(idx - TREND_LOOKBACK, idx).minOfOrNull { it.low } else null
        if (histHigh != null && histHigh > 0.0 && upperWick > c.bodySize * 2.5 && c.high > histHigh && c.close < c.high * 0.998) {
            return TrapResult("STOP_HUNT_UP", "BEARISH", 0.78f, 1, age, "Stop hunt up")
        }
        if (histLow != null && histLow > 0.0 && lowerWick > c.bodySize * 2.5 && c.low < histLow && c.close > c.low * 1.002) {
            return TrapResult("STOP_HUNT_DOWN", "BULLISH", 0.78f, 1, age, "Stop hunt down")
        }
        return null
    }

    private fun detectLiquiditySweep(candles: List<Candle>, idx: Int): TrapResult? {
        if (idx < 5) return null
        val c = candles[idx]
        val prev = candles[idx - 1]
        if (c.range <= 0.0 || prev.range <= 0.0) return null
        val age = candles.size - 1 - idx
        val histHigh = if (idx >= SWEEP_LOOKBACK) {
            candles.subList(idx - SWEEP_LOOKBACK, idx).maxOfOrNull { it.high }
        } else if (idx >= 5) candles.subList(0, idx).maxOfOrNull { it.high } else null
        if (histHigh != null && histHigh > 0.0 && prev.high > histHigh && prev.close < histHigh && c.isBearish) {
            return TrapResult("LIQUIDITY_SWEEP_UP", "BEARISH", 0.70f, 1, age, "Liquidity sweep up")
        }
        val histLow = if (idx >= SWEEP_LOOKBACK) {
            candles.subList(idx - SWEEP_LOOKBACK, idx).minOfOrNull { it.low }
        } else if (idx >= 5) candles.subList(0, idx).minOfOrNull { it.low } else null
        if (histLow != null && histLow > 0.0 && prev.low < histLow && prev.close > histLow && c.isBullish) {
            return TrapResult("LIQUIDITY_SWEEP_DOWN", "BULLISH", 0.70f, 1, age, "Liquidity sweep down")
        }
        return null
    }

    private fun detectFakeBreakout(candles: List<Candle>, idx: Int): TrapResult? {
        if (idx < 5) return null
        val c = candles[idx]
        if (c.range <= 0.0) return null
        val age = candles.size - 1 - idx
        val histHigh = if (idx >= SWEEP_LOOKBACK) {
            candles.subList(idx - SWEEP_LOOKBACK, idx).maxOfOrNull { it.high }
        } else if (idx >= 5) candles.subList(0, idx).maxOfOrNull { it.high } else null
        val histLow = if (idx >= SWEEP_LOOKBACK) {
            candles.subList(idx - SWEEP_LOOKBACK, idx).minOfOrNull { it.low }
        } else if (idx >= 5) candles.subList(0, idx).minOfOrNull { it.low } else null
        if (histHigh != null && histHigh > 0.0 && c.high > histHigh * 1.001 && c.close < histHigh) {
            return TrapResult("FAKE_BREAKOUT_UP", "BEARISH", 0.75f, 2, age, "Fake breakout up")
        }
        if (histLow != null && histLow > 0.0 && c.low < histLow * 0.999 && c.close > histLow) {
            return TrapResult("FAKE_BREAKOUT_DOWN", "BULLISH", 0.75f, 2, age, "Fake breakout down")
        }
        return null
    }

    private fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v)
}
