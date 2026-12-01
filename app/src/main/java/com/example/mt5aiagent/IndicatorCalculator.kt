package com.example.mt5aiagent

import kotlin.math.abs
import kotlin.math.max

object IndicatorCalculator {
    fun ema(values: List<Double>, period: Int): List<Double?> {
        if (values.size < period) return List(values.size) { null }
        val result = MutableList<Double?>(values.size) { null }
        val k = 2.0 / (period + 1)
        var prev = values.take(period).average()
        result[period - 1] = prev
        for (i in period until values.size) {
            prev = (values[i] - prev) * k + prev
            result[i] = prev
        }
        return result
    }

    fun rsi(candles: List<Candle>, period: Int = 14): List<Double?> {
        if (candles.size < period + 1) return List(candles.size) { null }
        val result = MutableList<Double?>(candles.size) { null }
        var avgGain = 0.0; var avgLoss = 0.0
        for (i in 1..period) {
            val change = candles[i].close - candles[i - 1].close
            if (change > 0) avgGain += change else avgLoss += -change
        }
        avgGain /= period; avgLoss /= period
        result[period] = if (avgLoss == 0.0) 100.0 else 100.0 - 100.0 / (1.0 + avgGain / avgLoss)
        for (i in (period + 1) until candles.size) {
            val change = candles[i].close - candles[i - 1].close
            val gain = if (change > 0) change else 0.0
            val loss = if (change < 0) -change else 0.0
            avgGain = (avgGain * (period - 1) + gain) / period
            avgLoss = (avgLoss * (period - 1) + loss) / period
            result[i] = if (avgLoss == 0.0) 100.0 else 100.0 - 100.0 / (1.0 + avgGain / avgLoss)
        }
        return result
    }
}
