package com.example.mt5aiagent

object LocalDecisionGate {
    data class GateResult(
        val shouldCallGroq: Boolean,
        val localDecision: String,
        val reason: String,
        val estimatedTokenSaving: Int
    )

    fun evaluate(
        @Suppress("UNUSED_PARAMETER") patternReport: PatternAggregator.Report?,
        regime: MarketRegimeDetector.Regime,
        emotion: MarketEmotionDetector.Result?,
        @Suppress("UNUSED_PARAMETER") snapshots: Map<String, IndicatorReader.Snapshot>
    ): GateResult {

        // 1. Cek Emosi (Pakai '?.' agar aman jika null)
        if (emotion?.emotion == MarketEmotionDetector.Emotion.PANIC || 
            emotion?.emotion == MarketEmotionDetector.Emotion.EUPHORIA) {
            return GateResult(
                shouldCallGroq = false,
                localDecision = "WAIT",
                reason = "Emotion ${emotion?.emotion?.name} = falling knife/top",
                estimatedTokenSaving = 800
            )
        }

        // 2. Cek Ranging Market
        if (regime == MarketRegimeDetector.Regime.RANGING) {
            val hasStrongSignal = patternReport?.detections?.any { it.confidence >= 0.85f } == true
            if (!hasStrongSignal) {
                return GateResult(
                    shouldCallGroq = false,
                    localDecision = "WAIT",
                    reason = "Ranging market + no strong signal",
                    estimatedTokenSaving = 800
                )
            }
        }

        // 3. Cek Strong Pattern (Pastikan patternReport tidak null dengan '?.')
        if (patternReport != null && patternReport.isValid) {
            val strong = patternReport.detections.filter { it.confidence >= 0.90f }
            val bullCount = strong.count { it.direction == "BULLISH" }
            val bearCount = strong.count { it.direction == "BEARISH" }

            if (bullCount >= 2 && bearCount == 0 && regime == MarketRegimeDetector.Regime.TRENDING_UP) {
                return GateResult(
                    shouldCallGroq = true,
                    localDecision = "BUY",
                    reason = "Strong Bullish in Uptrend",
                    estimatedTokenSaving = 0
                )
            }
            if (bearCount >= 2 && bullCount == 0 && regime == MarketRegimeDetector.Regime.TRENDING_DOWN) {
                return GateResult(
                    shouldCallGroq = true,
                    localDecision = "SELL",
                    reason = "Strong Bearish in Downtrend",
                    estimatedTokenSaving = 0
                )
            }
        }

        // Default: Biarkan Groq yang menganalisis
        return GateResult(
            shouldCallGroq = true,
            localDecision = "WAIT",
            reason = "Setup kompleks — perlu Groq analysis",
            estimatedTokenSaving = 0
        )
    }
}