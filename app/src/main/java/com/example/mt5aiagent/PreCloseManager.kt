package com.example.mt5aiagent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object PreCloseManager {
    private const val RETRY_INTERVAL_MS = 30_000L
    @Volatile private var lastAttemptTime = 0L
    @Volatile private var sleepReason: String = "NONE"

    data class Status(val action: String, val marketState: MarketScheduleManager.State, val isHardCloseTime: Boolean, val timeUntilClose: String, val timeUntilHardClose: String, val timeUntilOpen: String, val openTrades: Int, val profitCount: Int, val lossCount: Int, val totalPnl: Int, val reason: String, val sleepReason: String)

    fun estimateTradePnl(trade: TradeMemory, currentPrice: Double?): Int {
        if (currentPrice == null || currentPrice <= 0.0) return 0
        val isBuy = trade.decision.contains("BUY", true)
        val diff = if (isBuy) currentPrice - trade.entryPrice else trade.entryPrice - currentPrice
        return (diff / 0.01).toInt()
    }

    suspend fun checkAndAct(context: Context, db: AppDatabase, currentPrice: Double?, onLog: (String) -> Unit, onCloseAll: suspend (String) -> Boolean): Status = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean("MARKET_SLEEP_ENABLED", false)
        val config = MarketScheduleManager.Config(enabled = enabled)
        val marketState = MarketScheduleManager.getState(config)
        val timeUntilClose = MarketScheduleManager.getTimeUntilCloseFormatted(config)
        val timeUntilHardClose = MarketScheduleManager.getTimeUntilHardCloseFormatted(config)
        val timeUntilOpen = MarketScheduleManager.getTimeUntilOpenFormatted(config)
        val isHardCloseTime = MarketScheduleManager.isHardCloseTime(config)
        val openTrades = try { db.masterDao().getUnclosedTrades() } catch (e: Exception) { emptyList() }

        if (!enabled) return@withContext Status("IDLE", marketState, false, timeUntilClose, timeUntilHardClose, timeUntilOpen, 0, 0, 0, 0, "Disabled", "NONE")

        when (marketState) {
            MarketScheduleManager.State.OPEN -> {
                if (sleepReason != "NONE") { onLog("☀️ Market OPEN — Sentinel WAKING UP"); sleepReason = "NONE" }
                return@withContext Status("IDLE", marketState, false, timeUntilClose, timeUntilHardClose, timeUntilOpen, openTrades.size, 0, 0, 0, "Market open", "NONE")
            }
            MarketScheduleManager.State.PRE_CLOSE -> {
                if (openTrades.isEmpty()) {
                    if (sleepReason != "READY_SLEEP") { onLog("🌙 Pre-close — no open trades. ✅ Clean sleep ready."); sleepReason = "READY_SLEEP" }
                    return@withContext Status("READY_SLEEP", marketState, isHardCloseTime, timeUntilClose, timeUntilHardClose, timeUntilOpen, 0, 0, 0, 0, "No trades", sleepReason)
                }
                val pnls = openTrades.map { estimateTradePnl(it, currentPrice) }
                val profitCount = pnls.count { it >= 0 }; val lossCount = pnls.count { it < 0 }; val totalPnl = pnls.sum(); val allProfit = lossCount == 0

                if (isHardCloseTime) {
                    val now = System.currentTimeMillis()
                    if (now - lastAttemptTime > RETRY_INTERVAL_MS) {
                        lastAttemptTime = now
                        onLog("🚨 HARD DEADLINE — FORCE CLOSING ALL (prevent gap)")
                        val ok = try { onCloseAll("HARD_CLOSE_FORCE") } catch (e: Exception) { false }
                        if (ok) { sleepReason = "HARD_CLOSED"; onLog("✅ FORCE CLOSE success"); return@withContext Status("HARD_CLOSED_SLEEPING", marketState, true, timeUntilClose, timeUntilHardClose, timeUntilOpen, openTrades.size, profitCount, lossCount, totalPnl, "Force closed", "HARD_CLOSED") }
                        else { onLog("⚠️ FORCE CLOSE failed — retry in 30s"); return@withContext Status("HARD_CLOSE_FAILED", marketState, true, timeUntilClose, timeUntilHardClose, timeUntilOpen, openTrades.size, profitCount, lossCount, totalPnl, "Retry", sleepReason) }
                    }
                }
                if (allProfit) {
                    val now = System.currentTimeMillis()
                    if (now - lastAttemptTime > RETRY_INTERVAL_MS) {
                        lastAttemptTime = now; onLog("🌙 ALL PROFIT — closing early")
                        val ok = try { onCloseAll("ALL_PROFIT") } catch (e: Exception) { false }
                        if (ok) { sleepReason = "ALL_PROFIT_CLOSED"; onLog("✅ Closed at profit"); return@withContext Status("CLOSED_SLEEPING", marketState, false, timeUntilClose, timeUntilHardClose, timeUntilOpen, openTrades.size, profitCount, lossCount, totalPnl, "Closed at profit", "ALL_PROFIT_CLOSED") }
                        else { onLog("⚠️ Close failed — retry in 30s"); return@withContext Status("CLOSE_FAILED", marketState, false, timeUntilClose, timeUntilHardClose, timeUntilOpen, openTrades.size, profitCount, lossCount, totalPnl, "Retry", sleepReason) }
                    }
                }
                if (sleepReason != "WAITING") { onLog("🌙 PRE-CLOSE — blocking new entry. Waiting for profit..."); sleepReason = "WAITING" }
                return@withContext Status("WAITING_PROFIT", marketState, false, timeUntilClose, timeUntilHardClose, timeUntilOpen, openTrades.size, profitCount, lossCount, totalPnl, "Waiting", sleepReason)
            }
            // ✅ FIX UTAMA: cabang HARD_CLOSE ditambahkan → 'when' menjadi exhaustive
            MarketScheduleManager.State.HARD_CLOSE -> {
                val pnls = openTrades.map { estimateTradePnl(it, currentPrice) }
                val profitCount = pnls.count { it >= 0 }
                val lossCount = pnls.count { it < 0 }
                val totalPnl = pnls.sum()

                if (openTrades.isNotEmpty()) {
                    val now = System.currentTimeMillis()
                    if (now - lastAttemptTime > RETRY_INTERVAL_MS) {
                        lastAttemptTime = now
                        onLog("🚨 HARD CLOSE window — FORCE CLOSING ALL (prevent gap)")
                        val ok = try { onCloseAll("HARD_CLOSE_FORCE") } catch (e: Exception) { false }
                        if (ok) {
                            sleepReason = "HARD_CLOSED"
                            onLog("✅ FORCE CLOSE success")
                            return@withContext Status("HARD_CLOSED_SLEEPING", marketState, true, timeUntilClose, timeUntilHardClose, timeUntilOpen, openTrades.size, profitCount, lossCount, totalPnl, "Force closed", "HARD_CLOSED")
                        } else {
                            onLog("⚠️ FORCE CLOSE failed — retry in 30s")
                            return@withContext Status("HARD_CLOSE_FAILED", marketState, true, timeUntilClose, timeUntilHardClose, timeUntilOpen, openTrades.size, profitCount, lossCount, totalPnl, "Retry", sleepReason)
                        }
                    }
                    return@withContext Status("WAITING_HARD_CLOSE", marketState, true, timeUntilClose, timeUntilHardClose, timeUntilOpen, openTrades.size, profitCount, lossCount, totalPnl, "Waiting retry window", sleepReason)
                }

                if (sleepReason != "HARD_CLOSED") { onLog("🌙 HARD CLOSE — no open trades. Sleeping."); sleepReason = "HARD_CLOSED" }
                return@withContext Status("SLEEPING", marketState, true, timeUntilClose, timeUntilHardClose, timeUntilOpen, 0, 0, 0, 0, "Hard close flat", sleepReason)
            }
            MarketScheduleManager.State.SLEEPING -> {
                val newReason = when { openTrades.isNotEmpty() -> "SLEEPING_WITH_POSITIONS"; sleepReason in listOf("ALL_PROFIT_CLOSED", "HARD_CLOSED") -> sleepReason; else -> "SLEEPING_CLEAN" }
                if (sleepReason != newReason) { onLog("😴 Market CLOSED — SLEEPING. Wake up in: $timeUntilOpen"); sleepReason = newReason }
                val pnls = openTrades.map { estimateTradePnl(it, currentPrice) }
                return@withContext Status("SLEEPING", marketState, false, timeUntilClose, timeUntilHardClose, timeUntilOpen, openTrades.size, pnls.count { it >= 0 }, pnls.count { it < 0 }, pnls.sum(), "Market closed", newReason)
            }
        }
    }

    fun resetState() { lastAttemptTime = 0L; sleepReason = "NONE" }
    fun getSleepReason(): String = sleepReason
}
