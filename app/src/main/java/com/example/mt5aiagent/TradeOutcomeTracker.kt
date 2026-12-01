package com.example.mt5aiagent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class TradeOutcomeTracker(
    private val service: MT5AccessibilityService,
    private val db: AppDatabase,
    @Suppress("UNUSED_PARAMETER") private val masterPackageName: String,
    private val onLog: (String) -> Unit
) {
    private var job: Job? = null
    @Volatile private var running = false

    fun start(scope: CoroutineScope) {
        if (running) return
        running = true
        job = scope.launch(Dispatchers.IO) {
            try {
                while (running && isActive) {
                    try {
                        val openTrades = db.masterDao().getUnclosedTrades()
                        if (openTrades.isNotEmpty()) {
                            val (bid, ask) = service.getQuickPrice()
                            val currentPrice = ask ?: bid
                            if (currentPrice != null && currentPrice > 0.0) {
                                val livePositions = service.readOpenPositions()
                                if (livePositions.isEmpty()) {
                                    for (trade in openTrades) {
                                        val isBuy = trade.decision.contains("BUY", ignoreCase = true)
                                        val rawPoints = (currentPrice - trade.entryPrice) / 0.01
                                        val pnlPoints = (if (isBuy) rawPoints else -rawPoints).toInt()
                                        val outcome = when {
                                            pnlPoints > 0 -> "WIN"
                                            pnlPoints < 0 -> "LOSS"
                                            else -> "BE"
                                        }
                                        db.masterDao().updateTradeOutcome(
                                            trade.id,
                                            outcome,
                                            pnlPoints,
                                            System.currentTimeMillis()
                                        )
                                        onLog("CLOSED: $outcome #${trade.id} ($pnlPoints pts)")
                                    }
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        onLog("TradeOutcomeTracker: ${e.message}")
                    }
                    delay(5_000L)
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                running = false
            }
        }
    }

    fun stop() {
        running = false
        job?.cancel()
        job = null
    }
}
