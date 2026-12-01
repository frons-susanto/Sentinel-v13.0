package com.example.mt5aiagent

import kotlin.math.abs

object PerformanceAnalyzer {
    data class Stats(val totalTrades: Int, val winRate: Double, val avgWin: Double, val avgLoss: Double, val expectancy: Double, val profitFactor: Double, val bestSetup: String, val worstSetup: String, val bestSession: String, val worstSession: String)

    fun analyze(closedTrades: List<TradeMemory>): Stats? {
        val valid = closedTrades.filter { it.outcome != null && it.pnlPoints != null }
        if (valid.size < 5) return null

        val total = valid.size
        val wins = valid.filter { it.outcome == "WIN" }
        val losses = valid.filter { it.outcome == "LOSS" }
        val winRate = (wins.size * 100.0) / total
        val avgWin = if (wins.isNotEmpty()) wins.map { it.pnlPoints!! }.average() else 0.0
        val avgLoss = if (losses.isNotEmpty()) losses.map { it.pnlPoints!! }.average() else 0.0
        val expectancy = (winRate / 100.0) * avgWin + ((100 - winRate) / 100.0) * avgLoss
        val grossWin = wins.sumOf { it.pnlPoints!!.toDouble() }
        val grossLoss = abs(losses.sumOf { it.pnlPoints!!.toDouble() })
        val pf = if (grossLoss > 0) grossWin / grossLoss else 0.0

        return Stats(total, winRate, avgWin, avgLoss, expectancy, pf, "N/A", "N/A", "N/A", "N/A")
    }
}
