package com.example.mt5aiagent

import org.json.JSONObject

object SimilarityEngine {
    fun buildContextSnapshot(
        rsiM5: Double?, rsiM15: Double?, rsiH1: Double?,
        adxH1: Double?, stochM15: Double?, stochK: Double?,
        macdM5Bias: String, confluence: String, hour: Int
    ): String {
        return JSONObject().apply {
            put("rsiM5", rsiM5); put("rsiM15", rsiM15); put("rsiH1", rsiH1)
            put("adxH1", adxH1); put("stochM15", stochM15); put("stochK", stochK)
            put("macdM5Bias", macdM5Bias); put("confluence", confluence); put("hour", hour)
        }.toString()
    }

    fun findSimilar(closedTrades: List<TradeMemory>, contextJson: String, confluence: String, limit: Int = 5): List<TradeMemory> {
        if (closedTrades.isEmpty()) return emptyList()
        return try {
            val cur = JSONObject(contextJson)
            val curRsiH1 = cur.optDouble("rsiH1", 50.0)
            val curConfluence = cur.optString("confluence", confluence)
            
            closedTrades.filter { it.setupContext.isNotBlank() }.sortedByDescending { trade ->
                try {
                    val t = JSONObject(trade.setupContext)
                    var score = 0.0
                    score += 1.0 - (Math.abs(t.optDouble("rsiH1", 50.0) - curRsiH1) / 100.0)
                    if (t.optString("confluence") == curConfluence) score += 0.5
                    score
                } catch (_: Exception) { 0.0 }
            }.take(limit)
        } catch (_: Exception) { emptyList() }
    }

    fun formatForPrompt(similar: List<TradeMemory>): String {
        if (similar.isEmpty()) return "(Tidak ada setup historis yang mirip)"
        val sb = StringBuilder("SETUP MIRIP ($similar trade):\n")
        similar.forEachIndexed { i, t ->
            sb.appendLine("${i+1}. ${t.decision} → ${t.outcome ?: "OPEN"} (${t.pnlPoints ?: 0}pts)")
        }
        return sb.toString().trim()
    }
}
