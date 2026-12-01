package com.example.mt5aiagent

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * V12.0 FINAL v2 — Trailing Stop Tracker
 * FIX HIGH: flag BE & PartialClose dipersist ke kolom notes (format TRAIL|BE=x|PC=x)
 * dan dipulihkan saat registerFromDb/registerTrade → tidak ada partial close
 * ganda setelah service restart. Tanpa perubahan skema Room.
 * Catatan: notes trade dipakai untuk state trailing (menimpa notes manual).
 */
class TrailingStopTracker(
    private val context: Context,
    private val db: AppDatabase,
    private val onLog: (String) -> Unit
) {
    sealed class Action {
        data class MoveSL(
            val tradeId: Long,
            val entryPrice: Double,
            val newSL: Double,
            val isBuy: Boolean,
            val reason: String
        ) : Action()

        data class PartialClose(
            val tradeId: Long,
            val entryPrice: Double,
            val closePercent: Int,
            val isBuy: Boolean,
            val reason: String
        ) : Action()
    }

    companion object {
        private const val NOTE_PREFIX = "TRAIL|"
        private const val FLAG_BE = "BE=1"
        private const val FLAG_PC = "PC=1"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeTrades = mutableMapOf<Long, TradeMemory>()
    private val partialClosedIds = mutableSetOf<Long>()
    private val movedToBeIds = mutableSetOf<Long>()

    fun registerFromDb() {
        scope.launch {
            try {
                val openTrades = db.masterDao().getUnclosedTrades()
                synchronized(activeTrades) {
                    openTrades.forEach { t ->
                        activeTrades[t.id] = t
                        restoreFlags(t)
                    }
                }
                onLog("📈 [Trailing] Registered ${openTrades.size} trades (flags restored)")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                onLog("⚠️ [Trailing] registerFromDb: ${e.message}")
            }
        }
    }

    fun registerTrade(trade: TradeMemory) {
        synchronized(activeTrades) { activeTrades[trade.id] = trade }
        restoreFlags(trade)
    }

    /** Pulihkan guard dari notes yang dipersist sesi sebelumnya. */
    private fun restoreFlags(trade: TradeMemory) {
        val n = trade.notes.orEmpty()
        if (!n.startsWith(NOTE_PREFIX)) return
        if (n.contains(FLAG_BE)) synchronized(movedToBeIds) { movedToBeIds.add(trade.id) }
        if (n.contains(FLAG_PC)) synchronized(partialClosedIds) { partialClosedIds.add(trade.id) }
    }

    fun persistState(tradeId: Long) {
        scope.launch {
            try {
                synchronized(activeTrades) { activeTrades[tradeId] } ?: return@launch
                val be = if (synchronized(movedToBeIds) { movedToBeIds.contains(tradeId) }) 1 else 0
                val pc = if (synchronized(partialClosedIds) { partialClosedIds.contains(tradeId) }) 1 else 0
                // ✅ FIX: state trailing dipersist agar selamat dari restart
                db.masterDao().updateTradeMemory(
                    tradeId,
                    "${NOTE_PREFIX}BE=$be|PC=$pc|ts=${System.currentTimeMillis()}"
                )
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { }
        }
    }

    fun getActiveCount(): Int = synchronized(activeTrades) { activeTrades.size }

    fun onPriceUpdate(currentPrice: Double): List<Action> {
        val actions = mutableListOf<Action>()
        val snapshot = synchronized(activeTrades) { activeTrades.values.toList() }

        for (trade in snapshot) {
            val isBuy = trade.decision.contains("BUY", true)

            if (isBuy) {
                val profitPoints = ((currentPrice - trade.entryPrice) / 0.01).toInt()

                if (profitPoints > 100 && trade.slPrice < trade.entryPrice &&
                    !movedToBeIds.contains(trade.id)
                ) {
                    val newSL = trade.entryPrice + 10 * 0.01
                    actions.add(Action.MoveSL(
                        trade.id, trade.entryPrice, newSL, true,
                        "Trailing SL ke BE (profit ${profitPoints}pts)"
                    ))
                    movedToBeIds.add(trade.id)
                }

                if (profitPoints > 200 && !partialClosedIds.contains(trade.id)) {
                    actions.add(Action.PartialClose(
                        trade.id, trade.entryPrice, 50, true,
                        "Partial close 50% at +${profitPoints}pts"
                    ))
                    partialClosedIds.add(trade.id)
                }
            } else {
                val profitPoints = ((trade.entryPrice - currentPrice) / 0.01).toInt()

                if (profitPoints > 100 && trade.slPrice > trade.entryPrice &&
                    !movedToBeIds.contains(trade.id)
                ) {
                    val newSL = trade.entryPrice - 10 * 0.01
                    actions.add(Action.MoveSL(
                        trade.id, trade.entryPrice, newSL, false,
                        "Trailing SL ke BE (profit ${profitPoints}pts)"
                    ))
                    movedToBeIds.add(trade.id)
                }

                if (profitPoints > 200 && !partialClosedIds.contains(trade.id)) {
                    actions.add(Action.PartialClose(
                        trade.id, trade.entryPrice, 50, false,
                        "Partial close 50% at +${profitPoints}pts"
                    ))
                    partialClosedIds.add(trade.id)
                }
            }
        }
        return actions
    }

    fun clearPartialFlag(tradeId: Long) {
        synchronized(partialClosedIds) { partialClosedIds.remove(tradeId) }
    }

    fun unregister(tradeId: Long) {
        synchronized(activeTrades) { activeTrades.remove(tradeId) }
        synchronized(partialClosedIds) { partialClosedIds.remove(tradeId) }
        synchronized(movedToBeIds) { movedToBeIds.remove(tradeId) }
    }
}
