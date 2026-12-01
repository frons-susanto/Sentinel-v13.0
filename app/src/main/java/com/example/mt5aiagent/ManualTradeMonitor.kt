package com.example.mt5aiagent

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.package com.example.mt5aiagent

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

class ManualTradeMonitor(
    private val context: Context,
    private val db: AppDatabase,
    private val brokerPackage: String,
    private val onLog: (String) -> Unit
) {
    companion object {
        private const val POLL_INTERVAL_MS = 5_000L
        private const val INITIAL_DELAY_MS = 5_000L
        private const val BOT_WINDOW_MS = 25_000L

        private val botLedger = mutableListOf<Pair<Long, Boolean>>()
        private val ledgerLock = Any()

        /** Dipanggil MainActivity setiap kali bot mengeksekusi order. */
        fun markBotTrade(isBuy: Boolean) {
            synchronized(ledgerLock) {
                val now = System.currentTimeMillis()
                botLedger.add(Pair(now, isBuy))
                botLedger.removeAll { it.first < now - BOT_WINDOW_MS }
            }
        }

        private fun wasBotTrade(isBuy: Boolean): Boolean = synchronized(ledgerLock) {
            val now = System.currentTimeMillis()
            botLedger.any { (ts, buy) -> buy == isBuy && (now - ts) <= BOT_WINDOW_MS }
        }

        /** Dipanggil MainActivity saat layanan dihentikan. */
        fun resetLedger() { synchronized(ledgerLock) { botLedger.clear() } }
    }

    @Volatile private var isRunning = false
    private var job: Job? = null

    private val lastPositions = mutableMapOf<String, MT5AccessibilityService.OpenPosition>()
    private val posLock = Any()

    fun start(scope: CoroutineScope) {
        if (isRunning) return
        isRunning = true
        job = scope.launch(Dispatchers.IO) {
            try {
                onLog("ManualTradeMonitor started")
                delay(INITIAL_DELAY_MS)
                while (isRunning && isActive) {
                    try { scanCycle() }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { onLog("Monitor cycle: ${e.message}") }
                    delay(POLL_INTERVAL_MS)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { onLog("Monitor fatal: ${e.message}") }
            finally { isRunning = false }
        }
    }

    fun stop() {
        isRunning = false
        job?.cancel(); job = null
        synchronized(posLock) { lastPositions.clear() }
        onLog("ManualTradeMonitor stopped")
    }

    suspend fun triggerManualRecord() {
        try { scanCycle(forceRecordAll = true) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { onLog("Manual record: ${e.message}") }
    }

    private suspend fun scanCycle(forceRecordAll: Boolean = false) {
        val service = MT5AccessibilityService.instance ?: return
        val currentPositions: List<MT5AccessibilityService.OpenPosition> = try {
            service.readOpenPositions()
        } catch (e: CancellationException) { throw e } catch (_: Exception) { return }

        val currentKeys: Set<String> = currentPositions.map { posKey(it) }.toSet()
        val lastKeys: Set<String> = synchronized(posLock) { lastPositions.keys.toSet() }

        val newKeys: Set<String> = currentKeys.subtract(lastKeys)
        val newPositions = currentPositions.filter { posKey(it) in newKeys }
        for (pos in newPositions) processNewPosition(pos, forceRecordAll)

        val closedKeys: Set<String> = lastKeys.subtract(currentKeys)
        if (closedKeys.isNotEmpty()) processClosedPositions(closedKeys)

        synchronized(posLock) {
            lastPositions.clear()
            currentPositions.forEach { lastPositions[posKey(it)] = it }
        }
    }

    private suspend fun processNewPosition(pos: MT5AccessibilityService.OpenPosition, forceRecord: Boolean) {
        if (!forceRecord && (wasBotTrade(pos.isBuy) || ExternalActivityTracker.isBotPerformingAction)) {
            onLog("Bot trade detected - skip")
            return
        }

        onLog("MANUAL TRADE DETECTED: ${if (pos.isBuy) "BUY" else "SELL"} @${fmt(pos.price)}")
        if (pos.symbol.isNotBlank()) onLog("Symbol terdeteksi: ${pos.symbol}")

        try {
            val rules = db.masterDao().getAllTrainingExamples().filter { it.isActive }
            val recentEvents = EventBus.getRecentEvents(5 * 60_000L)
            val currentEquity = try {
                context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)
                    .getFloat("ACCOUNT_EQUITY", 1000f).toDouble()
            } catch (_: Exception) { 1000.0 }

            val safety = GuardianSafetyEngine.validateAction(
                context = context,
                requestedAction = if (pos.isBuy) "BUY" else "SELL",
                currentPrice = pos.price,
                trapEvents = recentEvents.filter { it.type.startsWith("TRAP_") },
                newsData = "",
                openTradesCount = db.masterDao().getUnclosedTrades().size,
                equity = currentEquity,
                userDirectives = rules,
                currentRegime = "UNKNOWN",
                currentRsiH1 = 50.0
            )
            if (safety.isBlocked) onLog("[GUARDIAN WARNING] ${safety.reason}")
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { onLog("Guardian check: ${e.message}") }

        try {
            val obs = ManualTradeObservation(
                timestamp = System.currentTimeMillis(),
                decision = if (pos.isBuy) "BUY" else "SELL",
                entryPrice = pos.price,
                lotSize = pos.lotSize,
                symbol = pos.symbol,
                brokerPackage = brokerPackage,
                detectedBy = if (forceRecord) "MANUAL_BUTTON" else "AUTO_SCAN",
                regime = "UNKNOWN",
                rsiH1 = 50.0,
                stochK = 50.0,
                adxH1 = 20.0,
                emotion = "NEUTRAL",
                currentPrice = if (pos.currentPrice > 0.0) pos.currentPrice else pos.price
            )
            val id = db.masterDao().insertManualObservation(obs)
            onLog("Observation #$id saved (${pos.symbol})")
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { onLog("Save observation: ${e.message}") }
    }

    private suspend fun processClosedPositions(closedKeys: Set<String>) {
        try {
            val openObservations = db.masterDao().getOpenManualObservations()
            val livePrice = try { MT5AccessibilityService.instance?.getQuickPrice()?.second } catch (_: Exception) { null }

            for (obs in openObservations) {
                val key = posKeyFromObservation(obs)
                if (key !in closedKeys) continue

                val closePrice = livePrice ?: obs.currentPrice
                if (closePrice <= 0.0) {
                    onLog("Observation #${obs.id}: harga tutup tidak terbaca, tunda penutupan")
                    continue
                }

                val upper = obs.symbol.uppercase(Locale.ROOT)
                val isGold = upper.contains("XAU") || upper.contains("GOLD")
                val multiplier = if (isGold) 0.01 else 0.0001
                val priceDiff = if (obs.decision == "BUY") closePrice - obs.entryPrice else obs.entryPrice - closePrice
                val pnl = (priceDiff / multiplier).toInt()
                val outcome = when { pnl > 20 -> "WIN"; pnl < -20 -> "LOSS"; else -> "BE" }
                val durationMinutes = ((System.currentTimeMillis() - obs.timestamp) / 60_000L).toInt()

                db.masterDao().updateManualObservationOutcome(
                    obs.id, outcome, pnl, closePrice, System.currentTimeMillis(), durationMinutes
                )
                onLog("Observation #${obs.id} CLOSED: $outcome (${pnl}pts)")

                try { TrainingDataManager.recordExampleOutcome(obs.id, outcome) } catch (_: Exception) { }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { onLog("Process closed: ${e.message}") }
    }

    private fun posKey(pos: MT5AccessibilityService.OpenPosition): String =
        "${String.format(Locale.US, "%.2f", pos.price)}_${pos.isBuy}"

    private fun posKeyFromObservation(obs: ManualTradeObservation): String =
        "${String.format(Locale.US, "%.2f", obs.entryPrice)}_${obs.decision == "BUY"}"

    private fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v)
}.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

class ManualTradeMonitor(
    private val context: Context,
    private val db: AppDatabase,
    private val brokerPackage: String,
    private val onLog: (String) -> Unit
) {
    companion object {
        private const val POLL_INTERVAL_MS = 5_000L
        private const val INITIAL_DELAY_MS = 5_000L
        private const val BOT_WINDOW_MS = 25_000L

        private val botLedger = mutableListOf<Pair<Long, Boolean>>()
        private val ledgerLock = Any()

        /** Dipanggil MainActivity setiap kali bot mengeksekusi order. */
        fun markBotTrade(isBuy: Boolean) {
            synchronized(ledgerLock) {
                val now = System.currentTimeMillis()
                botLedger.add(Pair(now, isBuy))
                botLedger.removeAll { it.first < now - BOT_WINDOW_MS }
            }
        }

        private fun wasBotTrade(isBuy: Boolean): Boolean = synchronized(ledgerLock) {
            val now = System.currentTimeMillis()
            botLedger.any { (ts, buy) -> buy == isBuy && (now - ts) <= BOT_WINDOW_MS }
        }

        /** Dipanggil MainActivity saat layanan dihentikan. */
        fun resetLedger() { synchronized(ledgerLock) { botLedger.clear() } }
    }

    @Volatile private var isRunning = false
    private var job: Job? = null

    private val lastPositions = mutableMapOf<String, MT5AccessibilityService.OpenPosition>()
    private val posLock = Any()

    fun start(scope: CoroutineScope) {
        if (isRunning) return
        isRunning = true
        job = scope.launch(Dispatchers.IO) {
            try {
                onLog("ManualTradeMonitor started")
                delay(INITIAL_DELAY_MS)
                while (isRunning && isActive) {
                    try { scanCycle() }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { onLog("Monitor cycle: ${e.message}") }
                    delay(POLL_INTERVAL_MS)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { onLog("Monitor fatal: ${e.message}") }
            finally { isRunning = false }
        }
    }

    fun stop() {
        isRunning = false
        job?.cancel(); job = null
        synchronized(posLock) { lastPositions.clear() }
        onLog("ManualTradeMonitor stopped")
    }

    suspend fun triggerManualRecord() {
        try { scanCycle(forceRecordAll = true) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { onLog("Manual record: ${e.message}") }
    }

    private suspend fun scanCycle(forceRecordAll: Boolean = false) {
        val service = MT5AccessibilityService.instance ?: return
        val currentPositions: List<MT5AccessibilityService.OpenPosition> = try {
            service.readOpenPositions()
        } catch (e: CancellationException) { throw e } catch (_: Exception) { return }

        val currentKeys: Set<String> = currentPositions.map { posKey(it) }.toSet()
        val lastKeys: Set<String> = synchronized(posLock) { lastPositions.keys.toSet() }

        val newKeys: Set<String> = currentKeys.subtract(lastKeys)
        val newPositions = currentPositions.filter { posKey(it) in newKeys }
        for (pos in newPositions) processNewPosition(pos, forceRecordAll)

        val closedKeys: Set<String> = lastKeys.subtract(currentKeys)
        if (closedKeys.isNotEmpty()) processClosedPositions(closedKeys)

        synchronized(posLock) {
            lastPositions.clear()
            currentPositions.forEach { lastPositions[posKey(it)] = it }
        }
    }

    private suspend fun processNewPosition(pos: MT5AccessibilityService.OpenPosition, forceRecord: Boolean) {
        if (!forceRecord && (wasBotTrade(pos.isBuy) || ExternalActivityTracker.isBotPerformingAction)) {
            onLog("Bot trade detected - skip")
            return
        }

        onLog("MANUAL TRADE DETECTED: ${if (pos.isBuy) "BUY" else "SELL"} @${fmt(pos.price)}")
        if (pos.symbol.isNotBlank()) onLog("Symbol terdeteksi: ${pos.symbol}")

        try {
            val rules = db.masterDao().getAllTrainingExamples().filter { it.isActive }
            val recentEvents = EventBus.getRecentEvents(5 * 60_000L)
            val currentEquity = try {
                context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)
                    .getFloat("ACCOUNT_EQUITY", 1000f).toDouble()
            } catch (_: Exception) { 1000.0 }

            val safety = GuardianSafetyEngine.validateAction(
                context = context,
                requestedAction = if (pos.isBuy) "BUY" else "SELL",
                currentPrice = pos.price,
                trapEvents = recentEvents.filter { it.type.startsWith("TRAP_") },
                newsData = "",
                openTradesCount = db.masterDao().getUnclosedTrades().size,
                equity = currentEquity,
                userDirectives = rules,
                currentRegime = "UNKNOWN",
                currentRsiH1 = 50.0
            )
            if (safety.isBlocked) onLog("[GUARDIAN WARNING] ${safety.reason}")
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { onLog("Guardian check: ${e.message}") }

        try {
            val obs = ManualTradeObservation(
                timestamp = System.currentTimeMillis(),
                decision = if (pos.isBuy) "BUY" else "SELL",
                entryPrice = pos.price,
                lotSize = pos.lotSize,
                symbol = pos.symbol,
                brokerPackage = brokerPackage,
                detectedBy = if (forceRecord) "MANUAL_BUTTON" else "AUTO_SCAN",
                regime = "UNKNOWN",
                rsiH1 = 50.0,
                stochK = 50.0,
                adxH1 = 20.0,
                emotion = "NEUTRAL",
                currentPrice = if (pos.currentPrice > 0.0) pos.currentPrice else pos.price
            )
            val id = db.masterDao().insertManualObservation(obs)
            onLog("Observation #$id saved (${pos.symbol})")
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { onLog("Save observation: ${e.message}") }
    }

    private suspend fun processClosedPositions(closedKeys: Set<String>) {
        try {
            val openObservations = db.masterDao().getOpenManualObservations()
            val livePrice = try { MT5AccessibilityService.instance?.getQuickPrice()?.second } catch (_: Exception) { null }

            for (obs in openObservations) {
                val key = posKeyFromObservation(obs)
                if (key !in closedKeys) continue

                val closePrice = livePrice ?: obs.currentPrice
                if (closePrice <= 0.0) {
                    onLog("Observation #${obs.id}: harga tutup tidak terbaca, tunda penutupan")
                    continue
                }

                val upper = obs.symbol.uppercase(Locale.ROOT)
                val isGold = upper.contains("XAU") || upper.contains("GOLD")
                val multiplier = if (isGold) 0.01 else 0.0001
                val priceDiff = if (obs.decision == "BUY") closePrice - obs.entryPrice else obs.entryPrice - closePrice
                val pnl = (priceDiff / multiplier).toInt()
                val outcome = when { pnl > 20 -> "WIN"; pnl < -20 -> "LOSS"; else -> "BE" }
                val durationMinutes = ((System.currentTimeMillis() - obs.timestamp) / 60_000L).toInt()

                db.masterDao().updateManualObservationOutcome(
                    obs.id, outcome, pnl, closePrice, System.currentTimeMillis(), durationMinutes
                )
                onLog("Observation #${obs.id} CLOSED: $outcome (${pnl}pts)")

                try { TrainingDataManager.recordExampleOutcome(obs.id, outcome) } catch (_: Exception) { }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { onLog("Process closed: ${e.message}") }
    }

    private fun posKey(pos: MT5AccessibilityService.OpenPosition): String =
        "${String.format(Locale.US, "%.2f", pos.price)}_${pos.isBuy}"

    private fun posKeyFromObservation(obs: ManualTradeObservation): String =
        "${String.format(Locale.US, "%.2f", obs.entryPrice)}_${obs.decision == "BUY"}"

    private fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v)
}
