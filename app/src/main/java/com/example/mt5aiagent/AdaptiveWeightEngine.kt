package com.example.mt5aiagent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * V12.0 FINAL — Adaptive Weight Engine
 * Sinkron dengan:
 *  - MainActivity.showPendingApprovals() → getPendingApprovals(), clearPendingApprovals()
 *  - HybridOrchestrator.approveAndApply(update) → update.strategyId, update.newWeight
 *  - MasterDao.updateStrategyWeight(strategyId: Int, newWeight: Float) → 2 argumen
 */
class AdaptiveWeightEngine(
    private val db: AppDatabase,
    private val onLog: (String) -> Unit
) {

    data class WeightUpdate(
        val strategyId: Int,
        val strategyName: String,
        val oldWeight: Float,
        val newWeight: Float,
        val reason: String
    )

    companion object {
        private val pendingApprovals = mutableListOf<WeightUpdate>()

        fun getPendingApprovals(): List<WeightUpdate> =
            synchronized(pendingApprovals) { pendingApprovals.toList() }

        fun clearPendingApprovals() {
            synchronized(pendingApprovals) { pendingApprovals.clear() }
        }

        fun addPendingApproval(update: WeightUpdate) {
            synchronized(pendingApprovals) {
                // Hindari duplikat untuk strategy yang sama
                pendingApprovals.removeAll { it.strategyId == update.strategyId }
                pendingApprovals.add(update)
            }
        }
    }

    /**
     * Evaluasi performa strategi → usulkan perubahan weight (masuk antrean approval).
     */
    suspend fun proposeUpdates(
        strategies: List<StrategyConfig>,
        trades: List<TradeMemory>
    ) = withContext(Dispatchers.IO) {
        try {
            if (trades.size < 10) return@withContext

            for (strategy in strategies) {
                if (!strategy.enabled) continue

                val strategyTrades = trades.filter {
                    it.strategyName == strategy.strategyName && it.outcome != null
                }
                val total = strategyTrades.size
                if (total < 5) continue

                val wins = strategyTrades.count { it.outcome == "WIN" }
                val winRate = wins.toFloat() / total

                val targetWeight = when {
                    winRate > 0.60f -> strategy.currentWeight * 1.15f
                    winRate > 0.55f -> strategy.currentWeight * 1.05f
                    winRate < 0.40f -> strategy.currentWeight * 0.85f
                    else -> strategy.currentWeight
                }
                val newWeight = targetWeight.coerceIn(0.05f, 0.80f)

                if (abs(newWeight - strategy.currentWeight) > 0.02f) {
                    addPendingApproval(
                        WeightUpdate(
                            strategyId = strategy.id,
                            strategyName = strategy.strategyName,
                            oldWeight = strategy.currentWeight,
                            newWeight = newWeight,
                            reason = "WR ${(winRate * 100).toInt()}% dari $total trades"
                        )
                    )
                    onLog("⚖️ [${strategy.strategyName}] Usulan: ${(strategy.currentWeight * 100).toInt()}% → ${(newWeight * 100).toInt()}%")
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { onLog("⚠️ Propose error: ${e.message}") }
    }

    /**
     * Terapkan langsung satu update ke DB.
     * ✅ FINAL: tepat 2 argumen sesuai signature MasterDao (fix error baris 84 lama).
     */
    suspend fun applyUpdate(update: WeightUpdate) = withContext(Dispatchers.IO) {
        try {
            db.masterDao().updateStrategyWeight(update.strategyId, update.newWeight)
            onLog("✅ Weight applied: ${update.strategyName} → ${(update.newWeight * 100).toInt()}%")
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { onLog("⚠️ Apply error: ${e.message}") }
    }
}
