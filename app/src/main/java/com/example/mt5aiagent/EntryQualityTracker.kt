package com.example.mt5aiagent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * V12.0 FINAL — Entry Quality Tracker
 * Sinkron dengan MainActivity:
 *  - EntryQualityTracker(db) { msg -> ... }
 *  - onPriceUpdate(price)
 *  - registerOpenTrade(trade)
 *  - shutdown()
 * DAO: updateTradeQuality(id: Long, quality: String) — quality SELALU String.
 */
class EntryQualityTracker(
    private val db: AppDatabase,
    private val onLog: (String) -> Unit
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val openTrades = ConcurrentHashMap<Long, TradeMemory>()

    @Volatile private var lastPrice: Double = 0.0

    /**
     * Dipanggil dari FastPriceMonitor — simpan harga terakhir untuk referensi.
     */
    fun onPriceUpdate(price: Double) {
        lastPrice = price
    }

    /**
     * Daftarkan trade terbuka → langsung hitung & simpan kualitas entry.
     */
    fun registerOpenTrade(trade: TradeMemory) {
        openTrades[trade.id] = trade
        scope.launch {
            try {
                val label = qualityFromConsensus(trade.consensusScore)
                db.masterDao().updateTradeQuality(trade.id, label)
                onLog("🎯 Trade #${trade.id} Quality: $label (consensus ${(trade.consensusScore * 100).toInt()}%)")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { onLog("⚠️ Quality track #${trade.id}: ${e.message}") }
        }
    }

    /**
     * API tambahan: catat kualitas dari skor konfluensi 0–100.
     * ✅ FINAL: Int dikonversi ke String label sebelum masuk DAO.
     */
    fun recordQuality(tradeId: Long, confluenceScore: Int) {
        scope.launch {
            try {
                val label = when {
                    confluenceScore >= 80 -> "EXCELLENT"
                    confluenceScore >= 60 -> "GOOD"
                    confluenceScore >= 40 -> "FAIR"
                    else -> "POOR"
                }
                db.masterDao().updateTradeQuality(tradeId, label)
                onLog("🎯 Trade #$tradeId Quality: $label (score $confluenceScore)")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { onLog("⚠️ Quality record #$tradeId: ${e.message}") }
        }
    }

    fun getOpenCount(): Int = openTrades.size

    fun getLastPrice(): Double = lastPrice

    private fun qualityFromConsensus(consensus: Float): String = when {
        consensus >= 0.80f -> "EXCELLENT"
        consensus >= 0.60f -> "GOOD"
        consensus >= 0.40f -> "FAIR"
        else -> "POOR"
    }

    /**
     * Hentikan semua pekerjaan & bersihkan state. Dipanggil dari MainActivity.
     */
    fun shutdown() {
        openTrades.clear()
        try { scope.cancel() } catch (_: Exception) { }
    }
}
