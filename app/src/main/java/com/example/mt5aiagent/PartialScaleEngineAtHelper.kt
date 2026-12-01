package com.example.mt5aiagent

import kotlin.math.abs

/**
 * V12.0: Helper untuk kalkulasi ATR di PartialScaleEngine
 */
object PartialScaleEngineAtHelper {
    fun calculateAtr(candles: List<Candle>, period: Int = 14): Double? {
        if (candles.size < period + 1) return null

        val trList = mutableListOf<Double>()
        for (i in 1 until candles.size) {
            val c = candles[i]
            val prevClose = candles[i - 1].close
            val tr = maxOf(
                c.high - c.low,
                abs(c.high - prevClose),
                abs(c.low - prevClose)
            )
            trList.add(tr)
        }

        return trList.takeLast(period).average()
    }
}
