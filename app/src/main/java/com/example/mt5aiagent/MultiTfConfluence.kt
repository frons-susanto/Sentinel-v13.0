package com.example.mt5aiagent

/**
 * V12.0: Multi-Timeframe Confluence Engine
 * =========================================
 * Menggabungkan analisis dari 3+ timeframe untuk keputusan yang lebih akurat.
 * 
 * Konsep:
 * - H4: Trend utama (bias)
 * - H1: Trend menengah (konfirmasi)
 * - M15: Entry timing (trigger)
 * - M5: Precision (opsional)
 */
object MultiTfConfluence {

    data class TimeframeAnalysis(
        val timeframe: String,
        val rsi: Double?,
        val adx: Double?,
        val stochK: Double?,
        val trendDirection: String,  // "BULLISH", "BEARISH", "NEUTRAL"
        val strength: Float,          // 0.0 - 1.0
        val isOverbought: Boolean,
        val isOversold: Boolean
    )

    data class ConfluenceResult(
        val overallBias: String,           // "STRONG_BUY", "BUY", "WAIT", "SELL", "STRONG_SELL"
        val confidence: Float,             // 0.0 - 1.0
        val biasAlignment: Float,          // Berapa banyak TF yang align
        val entryTiming: String,           // "OPTIMAL", "EARLY", "LATE", "WAIT"
        val reasoning: String,
        val timeframes: Map<String, TimeframeAnalysis>
    ) {
        fun isTradeable(): Boolean {
            return confidence >= 0.6f &&
                   (overallBias == "BUY" || overallBias == "SELL" || 
                    overallBias == "STRONG_BUY" || overallBias == "STRONG_SELL")
        }

        fun formatForPrompt(): String {
            val sb = StringBuilder("MULTI-TF CONFLUENCE:\n")
            sb.appendLine("  Bias: $overallBias (conf=${(confidence * 100).toInt()}%)")
            sb.appendLine("  Alignment: ${(biasAlignment * 100).toInt()}%")
            sb.appendLine("  Entry: $entryTiming")
            sb.appendLine("  $reasoning")
            timeframes.forEach { (tf, analysis) ->
                sb.appendLine("  [$tf] ${analysis.trendDirection} (strength=${(analysis.strength * 100).toInt()}%, RSI=${analysis.rsi?.let { String.format("%.1f", it) } ?: "?"})")
            }
            return sb.toString().trim()
        }
    }

    /**
     * Analisis confluence dari multiple timeframe.
     */
    fun analyze(snapshots: Map<String, IndicatorReader.Snapshot>): ConfluenceResult {
        val timeframes = mutableMapOf<String, TimeframeAnalysis>()

        // ═══ ANALISIS PER TIMEFRAME ═══
        snapshots.forEach { (tf, snapshot) ->
            timeframes[tf] = analyzeSingleTimeframe(tf, snapshot)
        }

        if (timeframes.isEmpty()) {
            return ConfluenceResult(
                "WAIT", 0f, 0f, "WAIT", "No data", emptyMap()
            )
        }

        // ═══ HITUNG BIAS ALIGNMENT ═══
        val bullishCount = timeframes.values.count { it.trendDirection == "BULLISH" }
        val bearishCount = timeframes.values.count { it.trendDirection == "BEARISH" }
        val totalCount = timeframes.size

        // Bobot per timeframe (H4 > H1 > M15 > M5)
        val weightedBullish = calculateWeightedScore(timeframes, "BULLISH")
        val weightedBearish = calculateWeightedScore(timeframes, "BEARISH")
        val totalWeight = weightedBullish + weightedBearish

        // ═══ TENTUKAN BIAS OVERALL ═══
        val overallBias = when {
            weightedBullish > weightedBearish * 2 -> "STRONG_BUY"
            weightedBullish > weightedBearish -> "BUY"
            weightedBearish > weightedBullish * 2 -> "STRONG_SELL"
            weightedBearish > weightedBullish -> "SELL"
            else -> "WAIT"
        }

        // ═══ CONFIDENCE ═══
        val maxWeight = maxOf(weightedBullish, weightedBearish)
        val confidence = if (totalWeight > 0) (maxWeight / totalWeight).coerceIn(0f, 1f) else 0f

        // ═══ BIAS ALIGNMENT (untuk deteksi konflik) ═══
        val biasAlignment = if (overallBias.contains("BUY")) {
            if (totalCount > 0) bullishCount.toFloat() / totalCount else 0f
        } else if (overallBias.contains("SELL")) {
            if (totalCount > 0) bearishCount.toFloat() / totalCount else 0f
        } else 0f

        // ═══ ENTRY TIMING (M15 + M5 alignment) ═══
        val entryTiming = calculateEntryTiming(timeframes)

        // ═══ REASONING ═══
        val reasoning = buildReasoning(overallBias, timeframes, confidence)

        return ConfluenceResult(
            overallBias = overallBias,
            confidence = confidence,
            biasAlignment = biasAlignment,
            entryTiming = entryTiming,
            reasoning = reasoning,
            timeframes = timeframes
        )
    }

    private fun analyzeSingleTimeframe(tf: String, snapshot: IndicatorReader.Snapshot): TimeframeAnalysis {
        val rsi = snapshot.rsi
        val adx = snapshot.adx
        val stochK = snapshot.stochK

        // ═══ TENTUKAN TREND DIRECTION ═══
        val trendDirection = when {
            rsi == null -> "NEUTRAL"
            rsi > 55 && (adx ?: 0.0) > 20 -> "BULLISH"
            rsi < 45 && (adx ?: 0.0) > 20 -> "BEARISH"
            rsi > 60 -> "BULLISH"
            rsi < 40 -> "BEARISH"
            else -> "NEUTRAL"
        }

        // ═══ STRENGTH (0.0 - 1.0) ═══
        val strength = calculateStrength(rsi, adx, stochK)

        return TimeframeAnalysis(
            timeframe = tf,
            rsi = rsi,
            adx = adx,
            stochK = stochK,
            trendDirection = trendDirection,
            strength = strength,
            isOverbought = (rsi ?: 50.0) > 70,
            isOversold = (rsi ?: 50.0) < 30
        )
    }

    private fun calculateStrength(rsi: Double?, adx: Double?, stochK: Double?): Float {
        var score = 0f
        if (adx != null) {
            score += when {
                adx > 40 -> 0.4f
                adx > 25 -> 0.3f
                adx > 20 -> 0.15f
                else -> 0f
            }
        }
        if (rsi != null) {
            val distanceFrom50 = Math.abs(rsi - 50.0) / 50.0
            score += (distanceFrom50 * 0.4).toFloat()
        }
        if (stochK != null) {
            val distanceFrom50 = Math.abs(stochK - 50.0) / 50.0
            score += (distanceFrom50 * 0.2).toFloat()
        }
        return score.coerceIn(0f, 1f)
    }

    private fun calculateWeightedScore(timeframes: Map<String, TimeframeAnalysis>, direction: String): Float {
        var total = 0f
        timeframes.forEach { (tf, analysis) ->
            if (analysis.trendDirection == direction) {
                val weight = getTimeframeWeight(tf)
                total += weight * analysis.strength
            }
        }
        return total
    }

    private fun getTimeframeWeight(tf: String): Float {
        return when (tf.uppercase()) {
            "H4", "D1" -> 1.0f
            "H1" -> 0.8f
            "M30" -> 0.6f
            "M15" -> 0.5f
            "M5" -> 0.3f
            "M1" -> 0.2f
            else -> 0.4f
        }
    }

    private fun calculateEntryTiming(timeframes: Map<String, TimeframeAnalysis>): String {
        val m15 = timeframes["M15"]
        val m5 = timeframes["M5"]

        if (m15 == null) return "UNKNOWN"

        val m15Oversold = m15.isOversold
        val m15Overbought = m15.isOverbought
        val m5Oversold = m5?.isOversold ?: false
        val m5Overbought = m5?.isOverbought ?: false

        return when {
            m15Oversold && m5Oversold -> "OPTIMAL_BUY"
            m15Overbought && m5Overbought -> "OPTIMAL_SELL"
            m15Oversold -> "EARLY_BUY"
            m15Overbought -> "EARLY_SELL"
            m15.trendDirection == "NEUTRAL" -> "WAIT"
            else -> "LATE"
        }
    }

    private fun buildReasoning(
        overallBias: String,
        timeframes: Map<String, TimeframeAnalysis>,
        confidence: Float
    ): String {
        val sb = StringBuilder()
        when (overallBias) {
            "STRONG_BUY" -> sb.append("Strong bullish alignment across timeframes. ")
            "BUY" -> sb.append("Bullish bias with moderate confidence. ")
            "STRONG_SELL" -> sb.append("Strong bearish alignment across timeframes. ")
            "SELL" -> sb.append("Bearish bias with moderate confidence. ")
            else -> sb.append("No clear directional bias. ")
        }

        // Check for conflict
        val bullishCount = timeframes.values.count { it.trendDirection == "BULLISH" }
        val bearishCount = timeframes.values.count { it.trendDirection == "BEARISH" }
        if (bullishCount > 0 && bearishCount > 0) {
            sb.append("⚠️ Mixed signals ($bullishCount bullish, $bearishCount bearish). ")
        }

        sb.append("Confidence: ${(confidence * 100).toInt()}%")
        return sb.toString().trim()
    }
}
