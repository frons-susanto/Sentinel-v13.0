package com.example.mt5aiagent

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

object MimicTradingEngine {

    private const val TAG = "SentinelX_Mimic"
    private const val PREFS_NAME = "MimicEnginePrefs"
    private const val KEY_OBS = "obs_"
    private const val KEY_RULE = "rule_"
    private const val MIN_SAMPLE_SIZE = 5
    private const val MIN_RSI_BAND = 5f
    private const val MAX_OBS = 500
    private const val MONITOR_INTERVAL_MS = 5_000L
    private const val BOT_WINDOW_MS = 20_000L
    private const val EXEC_COOLDOWN_MS = 60_000L
    private const val RULE_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L
    private const val DEDUP_WINDOW_MS = 10L * 60L * 1000L
    const val DEFAULT_MIN_CONFIDENCE = 0.75f

    data class MimicObservation(
        val id: Long, val timestamp: Long, val symbol: String, val action: String,
        val lotSize: Double, val entryPrice: Double, val regime: String,
        val timeframe: String, val rsi: Float, val outcome: String = "PENDING", val pnlPoints: Int = 0
    ) {
        fun toJson(): String = JSONObject().apply {
            put("id", id); put("timestamp", timestamp); put("symbol", symbol); put("action", action)
            put("lotSize", lotSize); put("entryPrice", entryPrice); put("regime", regime)
            put("timeframe", timeframe); put("rsi", rsi.toDouble()); put("outcome", outcome); put("pnlPoints", pnlPoints)
        }.toString()

        companion object {
            fun fromJson(raw: String): MimicObservation? = try {
                val j = JSONObject(raw)
                MimicObservation(
                    j.optLong("id", System.currentTimeMillis()), j.optLong("timestamp", System.currentTimeMillis()),
                    j.optString("symbol", "UNKNOWN"), j.optString("action", "BUY"),
                    j.optDouble("lotSize", 0.01), j.optDouble("entryPrice", 0.0),
                    j.optString("regime", "UNKNOWN"), j.optString("timeframe", "H1"),
                    j.optDouble("rsi", 50.0).toFloat(), j.optString("outcome", "PENDING"), j.optInt("pnlPoints", 0)
                )
            } catch (_: Exception) { null }
        }
    }

    data class MimicRule(
        val id: Long, val symbol: String, val action: String, val regime: String,
        val rsiMin: Float, val rsiMax: Float, val timeframe: String, val winRate: Float,
        val sampleSize: Int, val resolvedCount: Int, val avgProfit: Double, val lastUsed: Long, val isActive: Boolean = true
    ) {
        val confidence: Float get() {
            if (resolvedCount <= 0) return 0f
            val w = (sampleSize.toFloat() / 20f).coerceIn(0f, 1f)
            return ((winRate * 0.7f) + (w * 0.3f)).coerceIn(0f, 1f)
        }
        val isExpired: Boolean get() = (System.currentTimeMillis() - lastUsed) > RULE_MAX_AGE_MS

        fun toJson(): String = JSONObject().apply {
            put("id", id); put("symbol", symbol); put("action", action); put("regime", regime)
            put("rsiMin", rsiMin.toDouble()); put("rsiMax", rsiMax.toDouble()); put("timeframe", timeframe)
            put("winRate", winRate.toDouble()); put("sampleSize", sampleSize); put("resolvedCount", resolvedCount)
            put("avgProfit", avgProfit); put("lastUsed", lastUsed); put("isActive", isActive)
        }.toString()

        companion object {
            fun fromJson(raw: String): MimicRule? = try {
                val j = JSONObject(raw)
                MimicRule(
                    j.optLong("id", System.currentTimeMillis()), j.optString("symbol", "UNKNOWN"),
                    j.optString("action", "BUY"), j.optString("regime", "UNKNOWN"),
                    j.optDouble("rsiMin", 0.0).toFloat(), j.optDouble("rsiMax", 100.0).toFloat(),
                    j.optString("timeframe", "H1"), j.optDouble("winRate", 0.0).toFloat(),
                    j.optInt("sampleSize", 0), j.optInt("resolvedCount", 0), j.optDouble("avgProfit", 0.0),
                    j.optLong("lastUsed", System.currentTimeMillis()), j.optBoolean("isActive", true)
                )
            } catch (_: Exception) { null }
        }
    }

    data class MarketSnapshot(val regime: String = "UNKNOWN", val rsi: Float = 50f, val timeframe: String = "H1")
    data class GuardianVerdict(val allowed: Boolean, val reason: String = "")

    sealed class ExecutionDecision {
        object NoMatch : ExecutionDecision()
        data class Blocked(val reason: String) : ExecutionDecision()
        data class Execute(val rule: MimicRule) : ExecutionDecision()
    }

    data class MimicStats(
        val totalObservations: Int = 0, val pendingObservations: Int = 0, val totalRules: Int = 0,
        val activeRules: Int = 0, val avgWinRate: Float = 0f, val avgConfidence: Float = 0f
    )

    private val lock = Any()
    private val observations = LinkedHashMap<Long, MimicObservation>()
    private val rules = LinkedHashMap<Long, MimicRule>()
    private val knownPositions = HashMap<String, Long>()
    private val botExecutions = ArrayList<Pair<Long, Boolean>>()
    private var prefs: SharedPreferences? = null
    private var monitoringJob: Job? = null
    @Volatile private var initialized = false
    @Volatile var isMonitoring: Boolean = false; private set
    @Volatile var autoExecuteEnabled: Boolean = false
    @Volatile var minConfidence: Float = DEFAULT_MIN_CONFIDENCE
    @Volatile private var lastAutoExecuteMs: Long = 0L
    @Volatile var contextProvider: (() -> MarketSnapshot)? = null
    @Volatile var guardianCheck: ((String, Double) -> GuardianVerdict)? = null

    fun init(context: Context) {
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            loadFromPrefs(); initialized = true
        }
        Log.d(TAG, "Init: ${observations.size} obs, ${rules.size} rules")
    }

    private fun loadFromPrefs() {
        val p = prefs ?: return
        observations.clear(); rules.clear()
        try {
            HashMap(p.all).forEach { (k, v) ->
                if (v !is String) return@forEach
                when {
                    k.startsWith(KEY_OBS) -> MimicObservation.fromJson(v)?.let { observations[it.id] = it }
                    k.startsWith(KEY_RULE) -> MimicRule.fromJson(v)?.let { rules[it.id] = it }
                }
            }
        } catch (e: Exception) { Log.e(TAG, "load: ${e.message}") }
    }

    fun startMonitoring(scope: CoroutineScope) {
        if (!initialized || isMonitoring) return
        isMonitoring = true; knownPositions.clear()
        monitoringJob = scope.launch(Dispatchers.IO) {
            while (isMonitoring && isActive) {
                try { pollOnce() } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.e(TAG, "poll: ${e.message}") }
                delay(MONITOR_INTERVAL_MS)
            }
        }
    }

    fun stopMonitoring() {
        isMonitoring = false; monitoringJob?.cancel(); monitoringJob = null; knownPositions.clear()
    }

    private fun pollOnce() {
        val service = MT5AccessibilityService.instance ?: return
        val positions: List<OpenPosition> = try { service.readOpenPositions() } catch (_: Exception) { emptyList() }
        val now = System.currentTimeMillis()
        val seen = HashSet<String>()
        for (pos in positions) {
            val key = positionKey(pos); seen.add(key)
            if (knownPositions.containsKey(key)) continue
            knownPositions[key] = now
            val isBuy = pos.side.equals("BUY", ignoreCase = true)
            if (isBotOriginated(isBuy, now)) continue
            val snap = currentSnapshot()
            recordManualTrade(pos.symbol, if (isBuy) "BUY" else "SELL", pos.volume, pos.entryPrice, snap.regime, snap.timeframe, snap.rsi)
        }
        knownPositions.keys.filter { it !in seen }.forEach { knownPositions.remove(it) }
        synchronized(lock) { val c = now - BOT_WINDOW_MS; botExecutions.removeAll { it.first < c } }
    }

    private fun positionKey(pos: OpenPosition): String {
        val t = pos.ticketOrId.trim()
        if (t.isNotEmpty() && !t.startsWith("POS_") && !t.startsWith("ROW_")) return "T:$t"
        return "P:${pos.symbol}|${pos.side.uppercase(Locale.ROOT)}|${String.format(Locale.US, "%.2f", pos.entryPrice)}"
    }

    private fun currentSnapshot(): MarketSnapshot =
        try { contextProvider?.invoke() ?: MarketSnapshot() } catch (_: Exception) { MarketSnapshot() }

    fun markBotExecution(isBuy: Boolean) {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            botExecutions.add(Pair(now, isBuy)); botExecutions.removeAll { it.first < now - BOT_WINDOW_MS }
        }
    }

    private fun isBotOriginated(isBuy: Boolean, now: Long): Boolean = synchronized(lock) {
        botExecutions.any { (ts, buy) -> buy == isBuy && (now - ts) <= BOT_WINDOW_MS }
    }

    fun recordManualTrade(
        symbol: String, action: String, lotSize: Double, entryPrice: Double,
        regime: String = "UNKNOWN", timeframe: String = "H1", rsi: Float = 50f
    ): Long? {
        if (!initialized) return null
        val sym = symbol.trim().uppercase(Locale.ROOT).ifBlank { "UNKNOWN" }
        val act = action.trim().uppercase(Locale.ROOT)
        if (act != "BUY" && act != "SELL") return null
        if (entryPrice <= 0.0) return null
        val now = System.currentTimeMillis(); val newId: Long
        synchronized(lock) {
            val dup = observations.values.any {
                it.symbol == sym && it.action == act && abs(it.entryPrice - entryPrice) < 0.005 && (now - it.timestamp) <= DEDUP_WINDOW_MS
            }
            if (dup) return null
            newId = now + (observations.size % 1000)
            observations[newId] = MimicObservation(newId, now, sym, act, lotSize.coerceAtLeast(0.01), entryPrice, regime.ifBlank { "UNKNOWN" }, timeframe.ifBlank { "H1" }, rsi.coerceIn(0f, 100f))
            pruneObs(); persistObs()
        }
        deriveRules(); return newId
    }

    fun updateObservationOutcome(observationId: Long, outcome: String, pnlPoints: Int): Boolean {
        val norm = outcome.trim().uppercase(Locale.ROOT)
        if (norm !in listOf("WIN", "LOSS", "BE", "PENDING")) return false
        synchronized(lock) {
            val o = observations[observationId] ?: return false
            observations[observationId] = o.copy(outcome = norm, pnlPoints = pnlPoints); persistObs()
        }
        deriveRules(); return true
    }

    fun deriveRules(): Int {
        if (!initialized) return 0
        val groups = synchronized(lock) { observations.values.groupBy { "${it.symbol}|${it.action}|${it.regime}" } }
        val now = System.currentTimeMillis(); var count = 0
        synchronized(lock) {
            groups.forEach { (key, list) ->
                if (list.size < MIN_SAMPLE_SIZE) return@forEach
                val parts = key.split("|"); if (parts.size < 3) return@forEach
                val resolved = list.filter { it.outcome in listOf("WIN", "LOSS", "BE") }
                val wins = resolved.count { it.outcome == "WIN" }
                val winRate = if (resolved.isNotEmpty()) wins.toFloat() / resolved.size else 0f
                val avgProfit = if (resolved.isNotEmpty()) resolved.map { it.pnlPoints.toDouble() }.average() else 0.0
                val rawMin = list.map { it.rsi }.minOrNull() ?: 0f
                val rawMax = list.map { it.rsi }.maxOrNull() ?: 100f
                val center = (rawMin + rawMax) / 2f; val half = maxOf((rawMax - rawMin) / 2f, MIN_RSI_BAND)
                val existing = rules.values.firstOrNull { it.symbol == parts[0] && it.action == parts[1] && it.regime == parts[2] }
                val id = existing?.id ?: (now + count)
                rules[id] = MimicRule(id, parts[0], parts[1], parts[2], (center - half).coerceIn(0f, 100f), (center + half).coerceIn(0f, 100f), list.last().timeframe, winRate, list.size, resolved.size, avgProfit, now, existing?.isActive ?: true)
                count++
            }
            persistRules()
        }
        return count
    }

    private fun pruneObs() {
        if (observations.size <= MAX_OBS) return
        val removeCount = observations.size - MAX_OBS
        observations.values.sortedBy { it.timestamp }.take(removeCount).forEach { observations.remove(it.id) }
    }

    fun evaluate(symbol: String, regime: String, rsi: Float, currentPrice: Double): ExecutionDecision {
        if (!initialized) return ExecutionDecision.NoMatch
        val sym = symbol.trim().uppercase(Locale.ROOT); val now = System.currentTimeMillis()
        val candidate = synchronized(lock) {
            rules.values.filter { it.isActive && !it.isExpired && it.symbol == sym }
                .filter { it.regime == "UNKNOWN" || regime == "UNKNOWN" || it.regime == regime }
                .filter { rsi >= it.rsiMin && rsi <= it.rsiMax }
                .filter { it.confidence >= minConfidence }.maxByOrNull { it.confidence }
        } ?: return ExecutionDecision.NoMatch
        if (autoExecuteEnabled && (now - lastAutoExecuteMs) < EXEC_COOLDOWN_MS) return ExecutionDecision.Blocked("Cooldown eksekusi mimic aktif")
        val verdict = try { guardianCheck?.invoke(candidate.action, currentPrice) ?: GuardianVerdict(true) } catch (_: Exception) { GuardianVerdict(true) }
        if (!verdict.allowed) return ExecutionDecision.Blocked(verdict.reason.ifBlank { "Ditolak Guardian" })
        synchronized(lock) { rules[candidate.id] = candidate.copy(lastUsed = now); persistRules() }
        lastAutoExecuteMs = now
        return ExecutionDecision.Execute(candidate)
    }

    fun getAllRules(): List<MimicRule> = synchronized(lock) { rules.values.sortedByDescending { it.confidence } }
    fun getActiveRules(): List<MimicRule> = synchronized(lock) { rules.values.filter { it.isActive && !it.isExpired }.sortedByDescending { it.confidence } }
    fun getAllObservations(): List<MimicObservation> = synchronized(lock) { observations.values.sortedByDescending { it.timestamp } }
    fun getUniqueSymbols(): List<String> = synchronized(lock) { rules.values.map { it.symbol }.distinct().sorted() }
    fun getUniqueRegimes(): List<String> = synchronized(lock) { rules.values.map { it.regime }.distinct().sorted() }

    fun getStats(): MimicStats = synchronized(lock) {
        val all = rules.values.toList()
        MimicStats(observations.size, observations.values.count { it.outcome == "PENDING" }, all.size,
            all.count { it.isActive && !it.isExpired },
            if (all.isNotEmpty()) all.map { it.winRate }.average().toFloat() else 0f,
            if (all.isNotEmpty()) all.map { it.confidence }.average().toFloat() else 0f)
    }

    fun toggleRule(ruleId: Long): Boolean = synchronized(lock) { val r = rules[ruleId] ?: return false; rules[ruleId] = r.copy(isActive = !r.isActive); persistRules(); true }
    fun setRuleActive(ruleId: Long, active: Boolean): Boolean = synchronized(lock) { val r = rules[ruleId] ?: return false; rules[ruleId] = r.copy(isActive = active); persistRules(); true }
    fun deleteRule(ruleId: Long): Boolean = synchronized(lock) { if (rules.remove(ruleId) == null) return false; persistRules(); true }
    fun clearAllRules() = synchronized(lock) { rules.clear(); persistRules() }
    fun clearAllObservations() = synchronized(lock) { observations.clear(); persistObs() }

    fun pruneExpiredRules(): Int = synchronized(lock) {
        val ids = rules.values.filter { it.isExpired }.map { it.id }; ids.forEach { rules.remove(it) }
        if (ids.isNotEmpty()) persistRules(); ids.size
    }

    private fun persistObs() {
        val p = prefs ?: return
        try {
            val ed = p.edit(); p.all.keys.filter { it.startsWith(KEY_OBS) }.forEach { ed.remove(it) }
            observations.values.forEach { ed.putString("$KEY_OBS${it.id}", it.toJson()) }; ed.apply()
        } catch (e: Exception) { Log.e(TAG, "persistObs: ${e.message}") }
    }

    private fun persistRules() {
        val p = prefs ?: return
        try {
            val ed = p.edit(); p.all.keys.filter { it.startsWith(KEY_RULE) }.forEach { ed.remove(it) }
            rules.values.forEach { ed.putString("$KEY_RULE${it.id}", it.toJson()) }; ed.apply()
        } catch (e: Exception) { Log.e(TAG, "persistRules: ${e.message}") }
    }
}
