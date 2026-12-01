package com.example.mt5aiagent

import kotlin.math.abs

/**
 * V12.0: Dynamic Position Sizer
 * ==============================
 * Menghitung lot size optimal berdasarkan:
 * - Equity & risk tolerance
 * - Win rate historis
 * - Volatility (ATR)
 * - Confidence level
 * - Current drawdown
 */
object PositionSizer {

    data class SizingResult(
        val lotSize: String,
        val baseLot: Double,
        val riskPercent: Double,
        val confidenceMultiplier: Float,
        val volatilityMultiplier: Float,
        val drawdownMultiplier: Float,
        val reasoning: String
    )

    // ═══ CONFIG ═══
    private const val MAX_RISK_PERCENT = 2.0     // Max 2% equity per trade
    private const val MIN_RISK_PERCENT = 0.5     // Min 0.5%
    private const val MAX_LOT = 1.0
    private const val MIN_LOT = 0.01

    /**
     * Hitung lot size berdasarkan konteks.
     */
    fun calculate(
        equity: Double,
        winRate: Double,        // 0.0 - 1.0
        confidence: Float,       // 0.0 - 1.0
        atr: Double?,           // Volatility indicator
        currentDrawdown: Double, // 0.0 - 1.0
        maxConcurrentTrades: Int = 3,
        openTrades: Int = 0
    ): SizingResult {
        // ═══ BASE RISK ═══
        // Formula: risk = max_risk * win_rate * confidence
        val baseRisk = (MAX_RISK_PERCENT * winRate * confidence).coerceIn(MIN_RISK_PERCENT, MAX_RISK_PERCENT)

        // ═══ CONFIDENCE MULTIPLIER ═══
        val confidenceMult = when {
            confidence >= 0.85f -> 1.2f
            confidence >= 0.70f -> 1.0f
            confidence >= 0.55f -> 0.8f
            else -> 0.6f
        }

        // ═══ VOLATILITY MULTIPLIER ═══
        // High volatility = smaller position
        val volatilityMult = if (atr != null && atr > 0) {
            when {
                atr > 3.0 -> 0.6f     // Very high volatility
                atr > 2.0 -> 0.8f     // High
                atr > 1.0 -> 1.0f     // Normal
                else -> 1.1f           // Low volatility = slightly bigger
            }
        } else 1.0f

        // ═══ DRAWDOWN MULTIPLIER ═══
        // Reduce position size when in drawdown
        val drawdownMult = when {
            currentDrawdown >= 0.20 -> 0.3f     // 20%+ DD = very conservative
            currentDrawdown >= 0.10 -> 0.6f     // 10%+ DD
            currentDrawdown >= 0.05 -> 0.8f     // 5%+ DD
            else -> 1.0f
        }

        // ═══ EXPOSURE MULTIPLIER ═══
        // Reduce size when many open trades
        val exposureMult = if (maxConcurrentTrades > 0) {
            val remainingSlots = maxConcurrentTrades - openTrades
            when {
                remainingSlots <= 0 -> 0f
                remainingSlots == 1 -> 0.5f
                remainingSlots == 2 -> 0.8f
                else -> 1.0f
            }
        } else 1.0f

        // ═══ FINAL RISK ═══
        val adjustedRisk = baseRisk * confidenceMult * volatilityMult * drawdownMult * exposureMult

        // ═══ CALCULATE LOT ═══
        // Asumsi: 1 lot = $100 per pip move (rough estimate for XAUUSD)
        // Untuk XAUUSD: 1 point = $1 per 0.01 lot (0.01 lot = $0.01/point)
        val riskAmount = equity * (adjustedRisk / 100.0)
        val lotSize = if (riskAmount > 0) {
            // Asumsi pip value: XAUUSD 0.01 lot = ~$0.01/point
            // Jadi risk $10 = 0.01 lot * 1000 points = 0.01 lot untuk $10 risiko
            val estimatedLot = riskAmount / 100.0
            estimatedLot.coerceIn(MIN_LOT, MAX_LOT)
        } else MIN_LOT

        val formattedLot = String.format(java.util.Locale.US, "%.2f", lotSize)

        val reasoning = buildString {
            append("Risk: ${String.format("%.2f", adjustedRisk)}% (base ${String.format("%.2f", baseRisk)}%)")
            append(" | Conf: ${(confidence * 100).toInt()}%")
            if (atr != null) append(" | ATR: ${String.format("%.2f", atr)}")
            if (currentDrawdown > 0) append(" | DD: ${(currentDrawdown * 100).toInt()}%")
            if (openTrades > 0) append(" | Open: $openTrades")
        }

        return SizingResult(
            lotSize = formattedLot,
            baseLot = lotSize,
            riskPercent = adjustedRisk,
            confidenceMultiplier = confidenceMult,
            volatilityMultiplier = volatilityMult,
            drawdownMultiplier = drawdownMult,
            reasoning = reasoning
        )
    }

    /**
     * Kalkulasi ATR dari candles.
     */
    fun calculateAtr(candles: List<Candle>, period: Int = 14): Double? {
        if (candles.size < period + 1) return null

        val trList = mutableListOf<Double>()
        for (i in 1 until candles.size) {
            val c = candles[i]
            val prevClose = candles[i - 1].close
            val tr = maxOf(
                c.high - c.low,
                abs(c.high - prevClose),
                abs(c.low - prevClose)
            )
            trList.add(tr)
        }

        return trList.takeLast(period).average()
    }
}
