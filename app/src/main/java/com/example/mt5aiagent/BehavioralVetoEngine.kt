package com.example.mt5aiagent

object BehavioralVetoEngine {
    data class VetoResult(val isBlocked: Boolean, val reason: String, val severity: String)

    fun validateEntry(decision: String, currentRsiH1: Double?, currentRegime: String, historicalRules: List<BehavioralRule>): VetoResult {
        if (decision == "BUY" && (currentRsiH1 ?: 50.0) > 80.0) return VetoResult(true, "⛔ VETO: Dilarang BUY saat RSI H1 > 80 (Euphoria)!", "BLOCK")
        if (decision == "SELL" && (currentRsiH1 ?: 50.0) < 20.0) return VetoResult(true, "⛔ VETO: Dilarang SELL saat RSI H1 < 20 (Panic)!", "BLOCK")

        val badRule = historicalRules.find { 
            it.ruleType == "ENTRY_$decision" && it.winRate < 0.3f && it.sampleCount >= 5 && it.conditionsJson.contains(currentRegime)
        }
        if (badRule != null) return VetoResult(true, "⚠️ WARNING: Pengalaman Anda menunjukkan WR hanya ${(badRule.winRate*100).toInt()}% untuk setup ini.", "WARN")

        return VetoResult(false, "OK", "NONE")
    }
}
