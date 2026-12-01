package com.example.mt5aiagent

object BotTradeTracker {
    private data class BotTrade(
        val price: Double,
        val isBuy: Boolean,
        val timestamp: Long
    )

    private val recentBotTrades = mutableListOf<BotTrade>()
    private const val MAX_AGE_MS = 5 * 60 * 1000L

    fun reset() {
        synchronized(recentBotTrades) { recentBotTrades.clear() }
    }

    fun recordBotExecution(price: Double, isBuy: Boolean) {
        synchronized(recentBotTrades) {
            recentBotTrades.add(BotTrade(price, isBuy, System.currentTimeMillis()))
            val cutoff = System.currentTimeMillis() - MAX_AGE_MS
            recentBotTrades.removeAll { it.timestamp < cutoff }
        }
    }

    fun wasBotTrade(price: Double, isBuy: Boolean): Boolean {
        synchronized(recentBotTrades) {
            val cutoff = System.currentTimeMillis() - MAX_AGE_MS
            recentBotTrades.removeAll { it.timestamp < cutoff }
            return recentBotTrades.any { trade ->
                trade.isBuy == isBuy && Math.abs(trade.price - price) < 0.5
            }
        }
    }

    fun getRecentCount(): Int = synchronized(recentBotTrades) { recentBotTrades.size }
}
