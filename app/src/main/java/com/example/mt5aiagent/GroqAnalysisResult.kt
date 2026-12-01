package com.example.mt5aiagent

data class GroqAnalysisResult(
    val decision: String = "WAIT",
    val reasoning: String = "",
    val isRisky: Boolean = true,
    val lotSize: String = "MT5",
    val slPoints: Int = 0,
    val tpPoints: Int = 0,
    val modelUsed: String = "",
    val latencyMs: Long = 0L,
    val retried: Boolean = false,
    val circuitBroken: Boolean = false,
    val confidence: Float = 0.5f
) {
    fun isValidSignal(): Boolean =
        (decision == "BUY" || decision == "SELL") && slPoints > 0 && tpPoints > 0

    fun getRiskRewardRatio(): Double =
        if (slPoints > 0) tpPoints.toDouble() / slPoints else 0.0
}
