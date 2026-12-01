package com.example.mt5aiagent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * V12.0 FINAL v2 — Trade Outcome Tracker
 * FIX CRITICAL: tracker kini mengambil harga sendiri via service.getQuickPrice()
 * (API terverifikasi dari ManualTradeMonitor), tidak bergantung pada
 * onPriceUpdate() yang tidak pernah dipanggil MainActivity.
 */
class TradeOutcomeTracker(
    private val service: MT5AccessibilityService,
    private val db: AppDatabase,
    private val masterPackageName: String,
    private val onLog: (String) -> Unit
) {

    private var job: Job? = null

    @Volatile private var lastPrice: Double = 0.0

    companion object {
        private const val POINT_SIZE = 0.01
        private const val POLL_INTERVAL_MS = 15_000L
    }

    fun onPriceUpdate(price: Double) {
        if (price > 0.0) lastPrice = price
    }

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    checkOutcomes()
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { onLog("⚠️ Outcome check: ${e.message}") }
                delay(POLL_INTERVAL_MS)
            }
        }
        onLog("📒 Outcome Tracker started")
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun checkOutcomes() {
        // ✅ FIX: ambil harga segar dari service; fallback ke lastPrice
        val quick = try { service.getQuickPrice()?.second } catch (_: Exception) { null }
        val price = quick ?: lastPrice
        if (price <= 0.0) return
        lastPrice = price

        val openTrades = db.masterDao().getUnclosedTrades()
        for (trade in openTrades) {
            val isBuy = trade.decision.contains("BUY", true)
            val sl = trade.slPrice ?: 0.0
            val tp = trade.tpPrice ?: 0.0
            if (sl <= 0.0 && tp <= 0.0) continue

            val hitSl = if (isBuy) (sl > 0.0 && price <= sl) else (sl > 0.0 && price >= sl)
            val hitTp = if (isBuy) (tp > 0.0 && price >= tp) else (tp > 0.0 && price <= tp)
            if (!hitSl && !hitTp) continue

            val exitPrice = if (hitTp) tp else sl
            val rawPoints = (exitPrice - trade.entryPrice) / POINT_SIZE
            val pnlPoints = (if (isBuy) rawPoints else -rawPoints).toInt()
            val outcome = when {
                pnlPoints > 0 -> "WIN"
                pnlPoints < 0 -> "LOSS"
                else -> "BE"
            }

            // Best-effort: perintahkan MT5 menutup (abaikan jika sudah closed oleh server)
            try { service.closePositionAt(masterPackageName, trade.entryPrice, isBuy) }
            catch (_: Exception) { }

            recordOutcome(trade.id, outcome, pnlPoints)
        }
    }

    suspend fun recordOutcome(tradeId: Long, outcome: String, pnlPoints: Int) {
        try {
            db.masterDao().updateTradeOutcome(
                id = tradeId,
                outcome = outcome,
                pnl = pnlPoints,
                closeTime = System.currentTimeMillis()
            )
            val emoji = when (outcome.uppercase()) {
                "WIN" -> "🟢"
                "LOSS" -> "🔴"
                else -> "⚪"
            }
            onLog("$emoji CLOSED: $outcome #$tradeId (${pnlPoints} pts)")
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { onLog("⚠️ Outcome record #$tradeId: ${e.message}") }
    }
}
