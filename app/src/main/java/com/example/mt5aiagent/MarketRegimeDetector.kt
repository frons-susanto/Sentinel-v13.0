package com.example.mt5aiagent

object MarketRegimeDetector {
    enum class Regime {
        TRENDING_UP, TRENDING_DOWN, RANGING, VOLATILE, UNKNOWN
    }

    fun detect(adxH1: Double?, rsiH1: Double?, confluence: String = ""): Regime {
        if (adxH1 == null && rsiH1 == null) return Regime.UNKNOWN
        val adx = adxH1 ?: 20.0
        val rsi = rsiH1 ?: 50.0

        if (adx > 25.0) {
            return when {
                rsi > 55.0 -> Regime.TRENDING_UP
                rsi < 45.0 -> Regime.TRENDING_DOWN
                else -> Regime.TRENDING_UP
            }
        }
        if (adx < 20.0) return Regime.RANGING

        return when {
            rsi > 75.0 || rsi < 25.0 -> Regime.VOLATILE
            rsi > 60.0 -> Regime.TRENDING_UP
            rsi < 40.0 -> Regime.TRENDING_DOWN
            else -> Regime.RANGING
        }
    }

    fun formatForPrompt(regime: Regime): String = when (regime) {
        Regime.TRENDING_UP -> "TRENDING_UP"
        Regime.TRENDING_DOWN -> "TRENDING_DOWN"
        Regime.RANGING -> "RANGING"
        Regime.VOLATILE -> "VOLATILE"
        Regime.UNKNOWN -> "UNKNOWN"
    }
}
