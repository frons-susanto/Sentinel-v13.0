package com.example.mt5aiagent

/**
 * V12.0: Hedge Recovery Engine
 * =============================
 * Strategi hedge cerdas saat trade loss untuk recovery:
 *
 * KONSEP:
 * 1. Deteksi trade yang loss melebihi threshold
 * 2. Buka hedge position (opposite direction) dengan lot lebih besar
 * 3. Tunggu pullback → close hedge dengan profit
 * 4. Close original loss position → net recovery
 *
 * CONTOH:
 * - Original: BUY 0.01 @ 2000, SL 1990 (-$10 loss)
 * - Harga turun ke 1995 (loss -$5)
 * - Buka SELL 0.03 @ 1995 (hedge)
 * - Harga naik ke 2000 (hedge loss -$15, original loss -$5)
 * - Total: -$20 ⚠️ SALAH
 *
 * CARA BENAR:
 * - Original: BUY 0.01 @ 2000
 * - Harga turun ke 1995 (-$5 loss)
 * - Buka SELL 0.03 @ 1995
 * - Harga turun ke 1990 (original -$10, hedge +$15) → NET +$5 ✅
 * - Close hedge @ 1990 (+$15), close original @ 1990 (-$10) → NET +$5
 */
object HedgeRecoveryEngine {

    data class RecoveryState(
        val originalTradeId: Long,
        val originalDecision: String,      // "BUY" atau "SELL"
        val originalEntryPrice: Double,
        val originalLot: Double,
        val originalSL: Double,
        val lossPoints: Int,
        val isHedgeActive: Boolean,
        val hedgeTradeId: Long?,
        val hedgeDecision: String,
        val hedgeEntryPrice: Double,
        val hedgeLot: Double,
        val hedgeTargetClose: Double,
        val hedgeStopLoss: Double,
        val createdAt: Long = System.currentTimeMillis()
    )

    data class RecoveryPlan(
        val originalTradeId: Long,
        val shouldHedge: Boolean,
        val hedgeDecision: String,
        val hedgeLot: String,
        val hedgeSLPoints: Int,
        val hedgeTPPoints: Int,
        val recoveryRatio: Float,
        val reasoning: String,
        val urgency: String,  // "LOW", "MEDIUM", "HIGH", "CRITICAL"
        val estimatedCloseTarget: Double
    )

    // ═══ THRESHOLDS ═══
    private const val MIN_LOSS_POINTS_FOR_HEDGE = 80     // Min 80 points loss
    private const val MAX_LOSS_POINTS_FOR_HEDGE = 400    // Max 400 points
    private const val HEDGE_LOT_MULTIPLIER_MIN = 1.5f    // Hedge min 1.5x original
    private const val HEDGE_LOT_MULTIPLIER_MAX = 3.0f    // Hedge max 3x original
    private const val MAX_HEDGE_AGE_MINUTES = 60         // Max 60 min hedge

    // ═══ ACTIVE RECOVERY STATES ═══
    private val activeRecoveries = mutableMapOf<Long, RecoveryState>()

    /**
     * Analisis apakah trade perlu di-hedge.
     */
    fun analyzeForHedge(
        trade: TradeMemory,
        currentPrice: Double,
        pipSize: Double = 0.01
    ): RecoveryPlan? {
        val isBuy = trade.decision.contains("BUY", true)
        val entryPrice = trade.entryPrice
        val lotSize = trade.lotSize.toDoubleOrNull() ?: 0.01

        // Hitung loss saat ini
        val currentLossPoints = if (isBuy) {
            ((entryPrice - currentPrice) / pipSize).toInt()
        } else {
            ((currentPrice - entryPrice) / pipSize).toInt()
        }

        // Skip jika profit atau loss kecil
        if (currentLossPoints < MIN_LOSS_POINTS_FOR_HEDGE) return null
        if (currentLossPoints > MAX_LOSS_POINTS_FOR_HEDGE) return null

        // Skip jika sudah ada hedge aktif untuk trade ini
        if (activeRecoveries.containsKey(trade.id)) return null

        // ═══ HITUNG HEDGE LOT ═══
        val lossRatio = currentLossPoints.toFloat() / MAX_LOSS_POINTS_FOR_HEDGE
        val lotMultiplier = HEDGE_LOT_MULTIPLIER_MIN +
                           (HEDGE_LOT_MULTIPLIER_MAX - HEDGE_LOT_MULTIPLIER_MIN) * lossRatio
        val hedgeLot = (lotSize * lotMultiplier).coerceAtLeast(0.01)
        val hedgeLotFormatted = String.format(java.util.Locale.US, "%.2f", hedgeLot)

        // ═══ TENTUKAN HEDGE DIRECTION ═══
        val hedgeDecision = if (isBuy) "SELL" else "BUY"

        // ═══ TENTUKAN HEDGE SL/TP ═══
        val hedgeSLPoints = (currentLossPoints * 0.6).toInt().coerceIn(30, 200)
        val hedgeTPPoints = (currentLossPoints * 1.2).toInt().coerceIn(60, 400)

        // ═══ URGENCY ═══
        val urgency = when {
            currentLossPoints > 300 -> "CRITICAL"
            currentLossPoints > 200 -> "HIGH"
            currentLossPoints > 150 -> "MEDIUM"
            else -> "LOW"
        }

        // ═══ ESTIMATED CLOSE TARGET ═══
        // Harga di mana hedge akan close untuk net recovery
        val estimatedTarget = if (isBuy) {
            // Original BUY loss, hedge SELL profit
            // Break even: loss_original + profit_hedge = 0
            // (currentPrice - target) * hedgeLot = (entryPrice - currentPrice) * originalLot
            currentPrice - (entryPrice - currentPrice) * (lotSize / hedgeLot)
        } else {
            currentPrice + (currentPrice - entryPrice) * (lotSize / hedgeLot)
        }

        // ═══ RECOVERY RATIO ═══
        val recoveryRatio = (lossRatio * 1.2f).coerceIn(0.5f, 1.5f)

        val reasoning = buildString {
            append("Loss: $currentLossPoints pts (${(lossRatio * 100).toInt()}% of max). ")
            append("Hedge: $hedgeDecision $hedgeLotFormatted lot. ")
            append("Target close @ ${String.format("%.2f", estimatedTarget)}. ")
            append("Risk: ${hedgeSLPoints} pts | Reward: ${hedgeTPPoints} pts")
        }

        return RecoveryPlan(
            originalTradeId = trade.id,
            shouldHedge = true,
            hedgeDecision = hedgeDecision,
            hedgeLot = hedgeLotFormatted,
            hedgeSLPoints = hedgeSLPoints,
            hedgeTPPoints = hedgeTPPoints,
            recoveryRatio = recoveryRatio,
            reasoning = reasoning,
            urgency = urgency,
            estimatedCloseTarget = estimatedTarget
        )
    }

    /**
     * Activate recovery (mark as hedged).
     */
    fun activateRecovery(
        plan: RecoveryPlan,
        originalTrade: TradeMemory,
        currentPrice: Double
    ): RecoveryState {
        val isBuy = originalTrade.decision.contains("BUY", true)

        val state = RecoveryState(
            originalTradeId = originalTrade.id,
            originalDecision = originalTrade.decision,
            originalEntryPrice = originalTrade.entryPrice,
            originalLot = originalTrade.lotSize.toDoubleOrNull() ?: 0.01,
            originalSL = originalTrade.slPrice,
            lossPoints = if (isBuy) {
                ((originalTrade.entryPrice - currentPrice) / 0.01).toInt()
            } else {
                ((currentPrice - originalTrade.entryPrice) / 0.01).toInt()
            },
            isHedgeActive = true,
            hedgeTradeId = null,
            hedgeDecision = plan.hedgeDecision,
            hedgeEntryPrice = currentPrice,
            hedgeLot = plan.hedgeLot.toDoubleOrNull() ?: 0.03,
            hedgeTargetClose = plan.estimatedCloseTarget,
            hedgeStopLoss = if (plan.hedgeDecision == "BUY") {
                currentPrice - plan.hedgeSLPoints * 0.01
            } else {
                currentPrice + plan.hedgeSLPoints * 0.01
            }
        )

        activeRecoveries[originalTrade.id] = state
        return state
    }

    /**
     * Check if recovery should be closed.
     */
    fun checkRecoveryClose(
        state: RecoveryState,
        currentPrice: Double
    ): RecoveryCloseSignal? {
        val ageMinutes = (System.currentTimeMillis() - state.createdAt) / 60_000L

        // ═══ TIMEOUT ═══
        if (ageMinutes > MAX_HEDGE_AGE_MINUTES) {
            return RecoveryCloseSignal(
                shouldClose = true,
                reason = "Timeout: hedge active for ${ageMinutes}min > ${MAX_HEDGE_AGE_MINUTES}min",
                urgency = "HIGH",
                closeBothPositions = true
            )
        }

        // ═══ TARGET REACHED ═══
        val hedgeProfit = if (state.hedgeDecision == "BUY") {
            ((currentPrice - state.hedgeEntryPrice) / 0.01).toInt()
        } else {
            ((state.hedgeEntryPrice - currentPrice) / 0.01).toInt()
        }

        // Hedge profit > original loss → NET POSITIVE
        if (hedgeProfit > state.lossPoints) {
            return RecoveryCloseSignal(
                shouldClose = true,
                reason = "Net positive: hedge +${hedgeProfit}pts > loss -${state.lossPoints}pts",
                urgency = "LOW",
                closeBothPositions = true
            )
        }

        // Hedge profit >= 80% recovery
        if (hedgeProfit >= (state.lossPoints * 0.8).toInt()) {
            return RecoveryCloseSignal(
                shouldClose = true,
                reason = "Near recovery: hedge +${hedgeProfit}pts vs loss -${state.lossPoints}pts (80%+)",
                urgency = "MEDIUM",
                closeBothPositions = true
            )
        }

        // ═══ STOP LOSS HIT ═══
        val slHit = if (state.hedgeDecision == "BUY") {
            currentPrice <= state.hedgeStopLoss
        } else {
            currentPrice >= state.hedgeStopLoss
        }

        if (slHit) {
            return RecoveryCloseSignal(
                shouldClose = true,
                reason = "Hedge SL hit @ ${String.format("%.2f", currentPrice)}",
                urgency = "CRITICAL",
                closeBothPositions = true
            )
        }

        return null
    }

    data class RecoveryCloseSignal(
        val shouldClose: Boolean,
        val reason: String,
        val urgency: String,
        val closeBothPositions: Boolean
    )

    /**
     * Deactivate recovery.
     */
    fun deactivateRecovery(originalTradeId: Long) {
        activeRecoveries.remove(originalTradeId)
    }

    /**
     * Get active recovery.
     */
    fun getActiveRecovery(originalTradeId: Long): RecoveryState? {
        return activeRecoveries[originalTradeId]
    }

    /**
     * Get all active recoveries.
     */
    fun getAllActiveRecoveries(): List<RecoveryState> {
        return activeRecoveries.values.toList()
    }

    /**
     * Clear all recoveries (on stop).
     */
    fun clearAll() {
        activeRecoveries.clear()
    }

    /**
     * Format recovery plan for prompt.
     */
    fun formatPlanForPrompt(plan: RecoveryPlan): String {
        return buildString {
            appendLine("🔄 HEDGE RECOVERY PLAN:")
            appendLine("  Original Trade: #${plan.originalTradeId}")
            appendLine("  Hedge Action: ${plan.hedgeDecision} ${plan.hedgeLot} lot")
            appendLine("  Urgency: ${plan.urgency}")
            appendLine("  Target Close: ${String.format("%.2f", plan.estimatedCloseTarget)}")
            appendLine("  Risk/Reward: ${plan.hedgeSLPoints}/${plan.hedgeTPPoints} pts")
            appendLine("  Reasoning: ${plan.reasoning}")
        }.trim()
    }

    /**
     * Format recovery state for prompt.
     */
    fun formatStateForPrompt(state: RecoveryState): String {
        return buildString {
            appendLine("🔄 ACTIVE RECOVERY:")
            appendLine("  Original: ${state.originalDecision} ${state.originalLot} @ ${String.format("%.2f", state.originalEntryPrice)}")
            appendLine("  Hedge: ${state.hedgeDecision} ${state.hedgeLot} @ ${String.format("%.2f", state.hedgeEntryPrice)}")
            appendLine("  Loss: ${state.lossPoints} pts")
            appendLine("  Target: ${String.format("%.2f", state.hedgeTargetClose)}")
            appendLine("  SL: ${String.format("%.2f", state.hedgeStopLoss)}")
            val age = (System.currentTimeMillis() - state.createdAt) / 60_000L
            appendLine("  Age: ${age} min")
        }.trim()
    }
}
