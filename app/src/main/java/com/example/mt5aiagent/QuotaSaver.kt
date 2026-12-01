package com.example.mt5aiagent

import android.content.Context

class QuotaSaver(context: Context) {
    private val prefs = context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)
    private val KEY_COUNT = "quota_count_${System.currentTimeMillis() / 86400000}"

    data class QuotaDecision(
        val shouldCall: Boolean,
        val reason: String,
        val suggestedDelayMs: Long,
        val remainingToday: Int
    )

    fun getTodayCount(): Int = prefs.getInt(KEY_COUNT, 0)
    fun getRemainingToday(): Int = 1000 - getTodayCount()

    fun shouldCallGroq(
        hasValidIndicator: Boolean,
        localSignal: String,
        localConfidence: Double,
        currentEquity: Double,
        dailyLossPct: Double,
        dailyLossLimit: Double
    ): QuotaDecision {
        return when {
            !hasValidIndicator -> QuotaDecision(false, "No valid indicator", 30_000L, getRemainingToday())
            getRemainingToday() <= 0 -> QuotaDecision(false, "Quota habis", 3_600_000L, 0)
            dailyLossPct >= dailyLossLimit -> QuotaDecision(false, "Daily loss limit", 60_000L, getRemainingToday())
            else -> QuotaDecision(true, "OK", 0L, getRemainingToday())
        }
    }

    fun localPreFilter(
        snapshots: Map<String, IndicatorReader.Snapshot>,
        confluence: String,
        strategy: StrategyConfig
    ): Pair<String, Double> {
        val h1 = snapshots["H1"]
        val rsi = h1?.rsi ?: 50.0
        return when {
            rsi < 30.0 -> Pair("BUY", 0.6)
            rsi > 70.0 -> Pair("SELL", 0.6)
            else -> Pair("WAIT", 0.3)
        }
    }

    fun recordSuccess(withSignal: Boolean) {
        prefs.edit().putInt(KEY_COUNT, getTodayCount() + 1).apply()
    }

    fun recordError() { /* Stub */ }
}
