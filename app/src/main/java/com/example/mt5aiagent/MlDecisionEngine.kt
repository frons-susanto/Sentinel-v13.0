package com.example.mt5aiagent

/**
 * V12.0: ML Decision Engine (Rule-Based Fallback)
 * =================================================
 * Digunakan ketika model TFLite ML belum tersedia.
 * Fallback ke rule-based yang sudah proven.
 */
object MlDecisionEngine {

    fun predict(
        rsiH1: Double,
        stochM15: Double,
        adxH1: Double,
        macdHist: Double
    ): String {
        return when {
            // STRONG BUY: RSI oversold + Stoch oversold + MACD bullish
            rsiH1 < 25.0 && stochM15 < 20.0 && macdHist > 0.0 -> "BUY"

            // STRONG SELL: RSI overbought + Stoch overbought + MACD bearish
            rsiH1 > 75.0 && stochM15 > 80.0 && macdHist < 0.0 -> "SELL"

            // WEAK BUY: RSI oversold + Stoch oversold
            rsiH1 < 30.0 && stochM15 < 20.0 -> "BUY"

            // WEAK SELL: RSI overbought + Stoch overbought
            rsiH1 > 70.0 && stochM15 > 80.0 -> "SELL"

            // STRONG TREND BUY: ADX strong + RSI bullish
            adxH1 > 30.0 && rsiH1 > 55.0 && rsiH1 < 70.0 -> "BUY"

            // STRONG TREND SELL: ADX strong + RSI bearish
            adxH1 > 30.0 && rsiH1 < 45.0 && rsiH1 > 30.0 -> "SELL"

            // DEFAULT: WAIT
            else -> "WAIT"
        }
    }

    /**
     * Get confidence score (0.0 - 1.0) dari rule-based prediction.
     */
    fun getConfidence(
        rsiH1: Double,
        stochM15: Double,
        adxH1: Double,
        macdHist: Double
    ): Float {
        return when {
            rsiH1 < 25.0 && stochM15 < 20.0 && macdHist > 0.0 -> 0.85f
            rsiH1 > 75.0 && stochM15 > 80.0 && macdHist < 0.0 -> 0.85f
            rsiH1 < 30.0 && stochM15 < 20.0 -> 0.70f
            rsiH1 > 70.0 && stochM15 > 80.0 -> 0.70f
            adxH1 > 30.0 && rsiH1 > 55.0 && rsiH1 < 70.0 -> 0.65f
            adxH1 > 30.0 && rsiH1 < 45.0 && rsiH1 > 30.0 -> 0.65f
            else -> 0.30f
        }
    }
}
