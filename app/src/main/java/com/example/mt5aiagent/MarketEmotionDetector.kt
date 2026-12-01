package com.example.mt5aiagent

object MarketEmotionDetector {
    enum class Emotion {
        PANIC, CAPITULATION, FEAR, NEUTRAL, GREED, EUPHORIA, FOMO, EXHAUSTION, UNCERTAIN
    }

    data class Result(
        val emotion: Emotion,
        val intensity: Float,
        val confidence: Float,
        val reasoning: String,
        val recommendation: String,
        val tradingMultiplier: Float
    )

    fun detect(snapshots: Map<String, IndicatorReader.Snapshot>, priceBuffer: List<Double>, currentPrice: Double): Result {
        if (snapshots.isEmpty()) {
            return Result(Emotion.UNCERTAIN, 0.2f, 0.3f, "Data tidak cukup", "Tunggu", 0.8f)
        }

        val h1 = snapshots["H1"]
        val m15 = snapshots["M15"]
        val rsiH1 = h1?.rsi ?: 50.0
        val adxH1 = h1?.adx ?: 20.0
        val stochK = m15?.stochK ?: 50.0

        if (rsiH1 < 15.0 && adxH1 > 30.0) {
            return Result(Emotion.PANIC, 0.95f, 0.85f, "RSI ${rsiH1.toInt()} + ADX ${adxH1.toInt()} = panic selling", "JANGAN BUY", 0.0f)
        }
        if (rsiH1 > 85.0 && adxH1 > 40.0) {
            return Result(Emotion.EUPHORIA, 0.95f, 0.85f, "RSI ${rsiH1.toInt()} + ADX ${adxH1.toInt()} = euphoria buying", "JANGAN BUY", 0.3f)
        }
        if (rsiH1 < 30.0 && adxH1 > 20.0) {
            return Result(Emotion.FEAR, 0.7f, 0.75f, "RSI ${rsiH1.toInt()} = fear zone", "Hati-hati BUY", 0.6f)
        }
        if (rsiH1 > 70.0) {
            return Result(Emotion.GREED, 0.7f, 0.7f, "RSI ${rsiH1.toInt()} = greed zone", "Hati-hati BUY", 0.6f)
        }
        if ((rsiH1 > 75.0 || rsiH1 < 25.0) && adxH1 < 20.0) {
            return Result(Emotion.EXHAUSTION, 0.6f, 0.65f, "RSI ekstrem + ADX rendah = exhaustion", "Potensi reversal", 0.7f)
        }
        if (stochK > 85.0 && rsiH1 in 50.0..70.0) {
            return Result(Emotion.FOMO, 0.6f, 0.6f, "Stoch ${stochK.toInt()} = FOMO", "Hindari entry telat", 0.5f)
        }
        if (rsiH1 in 40.0..60.0 && adxH1 < 25.0) {
            return Result(Emotion.NEUTRAL, 0.3f, 0.8f, "RSI ${rsiH1.toInt()} + ADX ${adxH1.toInt()} = netral", "Normal", 1.0f)
        }

        return Result(Emotion.UNCERTAIN, 0.4f, 0.3f, "Campuran sinyal", "Kurangi size", 0.6f)
    }

    fun isDecisionAllowed(emotion: Result, decision: String): Pair<Boolean, String> {
        return when (emotion.emotion) {
            Emotion.PANIC -> when {
                decision == "BUY" -> Pair(false, "❌ PANIC: Jangan BUY saat panic")
                decision == "SELL" -> Pair(true, "⚠️ SELL mungkin")
                else -> Pair(true, "OK")
            }
            Emotion.EUPHORIA -> when {
                decision == "BUY" -> Pair(false, "❌ EUPHORIA: Jangan BUY")
                decision == "SELL" -> Pair(true, "⚠️ SELL mungkin")
                else -> Pair(true, "OK")
            }
            Emotion.CAPITULATION -> when {
                decision == "SELL" -> Pair(false, "❌ CAPITULATION: Jangan SELL")
                else -> Pair(true, "OK")
            }
            else -> Pair(true, "OK")
        }
    }
}
