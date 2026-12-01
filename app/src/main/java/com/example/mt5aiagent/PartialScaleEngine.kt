package com.example.mt5aiagent

/**
 * V12.0: Partial Scale-In / Scale-Out Engine
 * ===========================================
 * Strategi entry/exit bertahap untuk maximize profit dan minimize risk.
 *
 * SCALE-IN (Pyramiding):
 * - Open posisi bertahap saat trend confirmed
 * - Contoh: 50% di awal, 30% di konfirmasi, 20% di pullback
 *
 * SCALE-OUT (Take Profit Bertahap):
 * - Close posisi bertahap saat profit
 * - Contoh: 30% di TP1, 30% di TP2, 40% di TP3
 */
object PartialScaleEngine {

    data class ScaleInPlan(
        val totalLot: Double,
        val entries: List<EntryStep>,
        val reasoning: String
    )

    data class EntryStep(
        val stepNumber: Int,
        val lotPercent: Float,
        val triggerCondition: String,
        val triggerPriceOffset: Double,
        val executed: Boolean = false
    )

    data class ScaleOutPlan(
        val totalLot: Double,
        val exits: List<ExitStep>,
        val reasoning: String
    )

    data class ExitStep(
        val stepNumber: Int,
        val lotPercent: Float,
        val profitTargetPoints: Int,
        val triggerCondition: String,
        val executed: Boolean = false
    )

    data class ScaleState(
        val tradeId: Long,
        val totalLotOpened: Double,
        val totalLotClosed: Double,
        val currentLot: Double,
        val entriesExecuted: Int,
        val exitsExecuted: Int,
        val nextEntryTrigger: Double?,
        val nextExitTrigger: Int?,
        val isFullyOpen: Boolean,
        val isFullyClosed: Boolean
    )

    // ═══════════════════════════════════════════════════════════
    // SCALE-IN PLAN GENERATION
    // ═══════════════════════════════════════════════════════════
    /**
     * Generate scale-in plan berdasarkan confidence & market condition.
     */
    fun generateScaleInPlan(
        totalLot: Double,
        confidence: Float,
        entryPrice: Double,
        isBuy: Boolean,
        atr: Double? = null
    ): ScaleInPlan {
        val steps = mutableListOf<EntryStep>()

        // ═══ TENTUKAN STEP CONFIGURATION ═══
        val stepConfig = when {
            confidence >= 0.85f -> Triple(60f, 25f, 15f)   // High confidence: 60/25/15
            confidence >= 0.70f -> Triple(50f, 30f, 20f)   // Medium: 50/30/20
            confidence >= 0.55f -> Triple(40f, 35f, 25f)   // Lower: 40/35/25
            else -> Triple(100f, 0f, 0f)                   // Very low: single entry
        }

        // ═══ STEP 1: Initial Entry ═══
        steps.add(EntryStep(
            stepNumber = 1,
            lotPercent = stepConfig.first,
            triggerCondition = "IMMEDIATE",
            triggerPriceOffset = 0.0,
            executed = true  // Akan dieksekusi langsung
        ))

        // ═══ STEP 2: Confirmation Entry ═══
        if (stepConfig.second > 0f) {
            val pullbackOffset = if (atr != null) atr * 0.3 else entryPrice * 0.001
            steps.add(EntryStep(
                stepNumber = 2,
                lotPercent = stepConfig.second,
                triggerCondition = "PULLBACK_CONFIRMED",
                triggerPriceOffset = if (isBuy) pullbackOffset else -pullbackOffset,
                executed = false
            ))
        }

        // ═══ STEP 3: Trend Continuation ═══
        if (stepConfig.third > 0f) {
            val breakoutOffset = if (atr != null) atr * 0.5 else entryPrice * 0.002
            steps.add(EntryStep(
                stepNumber = 3,
                lotPercent = stepConfig.third,
                triggerCondition = "BREAKOUT_CONFIRMED",
                triggerPriceOffset = if (isBuy) breakoutOffset else -breakoutOffset,
                executed = false
            ))
        }

        val reasoning = buildString {
            append("Scale-IN for ${String.format("%.2f", totalLot)} lot: ")
            steps.forEachIndexed { i, step ->
                if (i > 0) append(", ")
                append("${step.lotPercent.toInt()}% @ ${step.triggerCondition}")
            }
            append(" (conf=${(confidence * 100).toInt()}%)")
        }

        return ScaleInPlan(
            totalLot = totalLot,
            entries = steps,
            reasoning = reasoning
        )
    }

    // ═══════════════════════════════════════════════════════════
    // SCALE-OUT PLAN GENERATION
    // ═══════════════════════════════════════════════════════════
    /**
     * Generate scale-out plan berdasarkan SL/TP.
     */
    fun generateScaleOutPlan(
        totalLot: Double,
        slPoints: Int,
        tpPoints: Int,
        isBuy: Boolean
    ): ScaleOutPlan {
        val steps = mutableListOf<ExitStep>()

        // TP1: 1x SL (partial 30%)
        val tp1 = slPoints
        steps.add(ExitStep(
            stepNumber = 1,
            lotPercent = 30f,
            profitTargetPoints = tp1,
            triggerCondition = "TP1_1x_SL",
            executed = false
        ))

        // TP2: 2x SL (partial 30%)
        val tp2 = slPoints * 2
        if (tp2 <= tpPoints) {
            steps.add(ExitStep(
                stepNumber = 2,
                lotPercent = 30f,
                profitTargetPoints = tp2,
                triggerCondition = "TP2_2x_SL",
                executed = false
            ))
        }

        // TP3: Full TP (partial 40%)
        steps.add(ExitStep(
            stepNumber = 3,
            lotPercent = 40f,
            profitTargetPoints = tpPoints,
            triggerCondition = "TP3_FULL_TP",
            executed = false
        ))

        val reasoning = buildString {
            append("Scale-OUT for ${String.format("%.2f", totalLot)} lot: ")
            steps.forEachIndexed { i, step ->
                if (i > 0) append(", ")
                append("${step.lotPercent.toInt()}% @ ${step.profitTargetPoints}pts (${step.triggerCondition})")
            }
        }

        return ScaleOutPlan(
            totalLot = totalLot,
            exits = steps,
            reasoning = reasoning
        )
    }

    // ═══════════════════════════════════════════════════════════
    // CHECK TRIGGERS
    // ═══════════════════════════════════════════════════════════
    /**
     * Cek apakah step berikutnya harus dieksekusi.
     */
    fun checkNextStep(
        plan: ScaleInPlan,
        state: ScaleState,
        currentPrice: Double,
        currentEntryPrice: Double
    ): EntryStep? {
        if (state.isFullyOpen) return null

        val nextStep = plan.entries.firstOrNull { !it.executed } ?: return null

        return when (nextStep.triggerCondition) {
            "IMMEDIATE" -> nextStep
            "PULLBACK_CONFIRMED" -> {
                val triggerPrice = currentEntryPrice + nextStep.triggerPriceOffset
                val triggered = currentPrice <= triggerPrice
                if (triggered) nextStep else null
            }
            "BREAKOUT_CONFIRMED" -> {
                val triggerPrice = currentEntryPrice + nextStep.triggerPriceOffset
                val triggered = currentPrice >= triggerPrice
                if (triggered) nextStep else null
            }
            else -> null
        }
    }

    /**
     * Cek apakah exit berikutnya harus dieksekusi.
     */
    fun checkNextExit(
        plan: ScaleOutPlan,
        state: ScaleState,
        currentPrice: Double,
        entryPrice: Double,
        isBuy: Boolean
    ): ExitStep? {
        if (state.isFullyClosed) return null

        val nextExit = plan.exits.firstOrNull { !it.executed } ?: return null

        val profitPoints = if (isBuy) {
            ((currentPrice - entryPrice) / 0.01).toInt()
        } else {
            ((entryPrice - currentPrice) / 0.01).toInt()
        }

        return if (profitPoints >= nextExit.profitTargetPoints) nextExit else null
    }

    // ═══════════════════════════════════════════════════════════
    // STATE MANAGEMENT
    // ═══════════════════════════════════════════════════════════
    fun createInitialState(tradeId: Long, totalLot: Double): ScaleState {
        return ScaleState(
            tradeId = tradeId,
            totalLotOpened = 0.0,
            totalLotClosed = 0.0,
            currentLot = 0.0,
            entriesExecuted = 0,
            exitsExecuted = 0,
            nextEntryTrigger = null,
            nextExitTrigger = null,
            isFullyOpen = false,
            isFullyClosed = false
        )
    }

    fun updateStateAfterEntry(
        state: ScaleState,
        step: EntryStep,
        totalLot: Double
    ): ScaleState {
        val addedLot = totalLot * (step.lotPercent / 100.0)
        val newOpened = state.totalLotOpened + addedLot
        val newCurrent = newOpened - state.totalLotClosed

        return state.copy(
            totalLotOpened = newOpened,
            currentLot = newCurrent,
            entriesExecuted = state.entriesExecuted + 1,
            isFullyOpen = state.entriesExecuted + 1 >= 3 || 
                          state.totalLotOpened >= totalLot * 0.95
        )
    }

    fun updateStateAfterExit(
        state: ScaleState,
        step: ExitStep,
        totalLot: Double
    ): ScaleState {
        val closedLot = totalLot * (step.lotPercent / 100.0)
        val newClosed = state.totalLotClosed + closedLot
        val newCurrent = state.totalLotOpened - newClosed

        return state.copy(
            totalLotClosed = newClosed,
            currentLot = newCurrent.coerceAtLeast(0.0),
            exitsExecuted = state.exitsExecuted + 1,
            isFullyClosed = newCurrent <= 0.01
        )
    }

    // ═══════════════════════════════════════════════════════════
    // FORMAT FOR PROMPT
    // ═══════════════════════════════════════════════════════════
    fun formatScaleInForPrompt(plan: ScaleInPlan): String {
        val sb = StringBuilder("SCALE-IN PLAN:\n")
        sb.appendLine("  Total Lot: ${String.format("%.2f", plan.totalLot)}")
        plan.entries.forEach { step ->
            sb.appendLine("  Step ${step.stepNumber}: ${step.lotPercent.toInt()}% @ ${step.triggerCondition}")
        }
        return sb.toString().trim()
    }

    fun formatScaleOutForPrompt(plan: ScaleOutPlan): String {
        val sb = StringBuilder("SCALE-OUT PLAN:\n")
        sb.appendLine("  Total Lot: ${String.format("%.2f", plan.totalLot)}")
        plan.exits.forEach { step ->
            sb.appendLine("  Exit ${step.stepNumber}: ${step.lotPercent.toInt()}% @ ${step.profitTargetPoints}pts")
        }
        return sb.toString().trim()
    }
}
