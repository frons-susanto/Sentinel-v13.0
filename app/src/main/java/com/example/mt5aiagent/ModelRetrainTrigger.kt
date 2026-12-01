package com.example.mt5aiagent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * V12.0: Model Retrain Trigger
 * =============================
 * Deteksi kapan model perlu di-retrain berdasarkan:
 * - Model drift (accuracy menurun)
 * - Data drift (market regime berubah)
 * - Time-based (retrain setiap 30 hari)
 * - Volume-based (setiap 500 trades)
 */
object ModelRetrainTrigger {

    data class RetrainStatus(
        val shouldRetrain: Boolean,
        val reasons: List<String>,
        val currentAccuracy: Float,
        val daysSinceLastTraining: Int,
        val tradesSinceLastTraining: Int,
        val driftScore: Float,
        val priority: String  // "LOW", "MEDIUM", "HIGH", "CRITICAL"
    ) {
        fun formatForPrompt(): String {
            val sb = StringBuilder()
            sb.appendLine("RETRAIN STATUS: ${if (shouldRetrain) "YES" else "NO"}")
            sb.appendLine("Priority: $priority")
            sb.appendLine("Current accuracy: ${(currentAccuracy * 100).toInt()}%")
            sb.appendLine("Days since training: $daysSinceLastTraining")
            sb.appendLine("Trades since training: $tradesSinceLastTraining")
            sb.appendLine("Drift score: ${(driftScore * 100).toInt()}%")
            if (reasons.isNotEmpty()) {
                sb.appendLine("Reasons:")
                reasons.forEach { sb.appendLine("  • $it") }
            }
            return sb.toString().trim()
        }
    }

    // ═══ THRESHOLDS ═══
    private const val MIN_ACCURACY = 0.55f           // Retrain jika accuracy < 55%
    private const val RETRAIN_INTERVAL_DAYS = 30     // Retrain setiap 30 hari
    private const val RETRAIN_INTERVAL_TRADES = 500  // Atau setiap 500 trades
    private const val DRIFT_THRESHOLD = 0.20f        // 20% drift = retrain

    /**
     * Cek apakah model perlu retrain.
     */
    suspend fun checkRetrainStatus(
        context: Context,
        db: AppDatabase
    ): RetrainStatus = withContext(Dispatchers.IO) {
        try {
            val prefs = context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)
            val lastTrainingTime = prefs.getLong("LAST_MODEL_TRAINING", 0L)
            val lastTrainingTrades = prefs.getInt("LAST_TRAINING_TRADE_COUNT", 0)

            val now = System.currentTimeMillis()
            val daysSinceTraining = if (lastTrainingTime > 0) {
                ((now - lastTrainingTime) / (24L * 60L * 60L * 1000L)).toInt()
            } else 999

            // Get current trades count
            val closedTrades = db.masterDao().getClosedTrades(1000)
            val currentTradeCount = closedTrades.size
            val tradesSinceTraining = (currentTradeCount - lastTrainingTrades).coerceAtLeast(0)

            // Calculate current accuracy
            val currentAccuracy = calculateRecentAccuracy(closedTrades)

            // Calculate drift score
            val driftScore = calculateDriftScore(currentAccuracy)

            // ═══ EVALUATE REASONS ═══
            val reasons = mutableListOf<String>()

            if (currentAccuracy < MIN_ACCURACY && closedTrades.size >= 20) {
                reasons.add("Low accuracy (${(currentAccuracy * 100).toInt()}% < ${(MIN_ACCURACY * 100).toInt()}%)")
            }

            if (daysSinceTraining >= RETRAIN_INTERVAL_DAYS) {
                reasons.add("Time-based ($daysSinceTraining days > $RETRAIN_INTERVAL_DAYS)")
            }

            if (tradesSinceTraining >= RETRAIN_INTERVAL_TRADES) {
                reasons.add("Volume-based ($tradesSinceTraining trades > $RETRAIN_INTERVAL_TRADES)")
            }

            if (driftScore >= DRIFT_THRESHOLD) {
                reasons.add("Model drift detected (${(driftScore * 100).toInt()}%)")
            }

            // ═══ PRIORITY ═══
            val priority = when {
                reasons.size >= 3 -> "CRITICAL"
                reasons.size == 2 -> "HIGH"
                reasons.size == 1 -> "MEDIUM"
                else -> "LOW"
            }

            return@withContext RetrainStatus(
                shouldRetrain = reasons.isNotEmpty(),
                reasons = reasons,
                currentAccuracy = currentAccuracy,
                daysSinceLastTraining = daysSinceTraining,
                tradesSinceLastTraining = tradesSinceTraining,
                driftScore = driftScore,
                priority = priority
            )
        } catch (e: Exception) {
            return@withContext RetrainStatus(
                false, emptyList(), 0f, 0, 0, 0f, "UNKNOWN"
            )
        }
    }

    /**
     * Mark model as retrained.
     */
    fun markRetrained(context: Context) {
        try {
            val prefs = context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)
            prefs.edit()
                .putLong("LAST_MODEL_TRAINING", System.currentTimeMillis())
                .apply()
        } catch (_: Exception) { }
    }

    /**
     * Mark with current trade count.
     */
    suspend fun markRetrainedWithTradeCount(context: Context, db: AppDatabase) {
        try {
            val count = db.masterDao().getClosedTrades(1000).size
            val prefs = context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)
            prefs.edit()
                .putLong("LAST_MODEL_TRAINING", System.currentTimeMillis())
                .putInt("LAST_TRAINING_TRADE_COUNT", count)
                .apply()
        } catch (_: Exception) { }
    }

    private fun calculateRecentAccuracy(trades: List<TradeMemory>): Float {
        val recent = trades.take(50)  // Last 50 trades
        if (recent.isEmpty()) return 0f
        val wins = recent.count { it.outcome == "WIN" }
        return wins.toFloat() / recent.size
    }

    private fun calculateDriftScore(currentAccuracy: Float): Float {
        // Baseline accuracy expected: 0.60
        val baseline = 0.60f
        val drift = Math.abs(currentAccuracy - baseline) / baseline
        return drift.coerceIn(0f, 1f)
    }

    /**
     * Get formatted status for UI.
     */
    suspend fun getStatusForUI(context: Context, db: AppDatabase): String {
        val status = checkRetrainStatus(context, db)
        return status.formatForPrompt()
    }
}
