package com.example.mt5aiagent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

object PatternMemoryTracker {
    data class PatternStat(val name: String, val direction: String, val total: Int, val wins: Int, val losses: Int, val winRate: Float)
    data class ContextStat(val name: String, val direction: String, val regime: String, val emotion: String, val total: Int, val wins: Int, val losses: Int, val winRate: Float)
    private data class PendingTrade(val patterns: List<String>, val patternDirection: String, val tradeDecision: String, val regime: String, val emotion: String, val timestamp: Long)

    private val pendingTrades = mutableMapOf<Long, PendingTrade>()
    private val lock = Any()
    private val statsMutex = Mutex()
    private const val PREFS_STATS = "PatternStatsV2"
    private const val PREFS_PENDING = "PatternPendingV2"

    fun registerTradeOpen(context: Context, tradeId: Long, patternReport: PatternAggregator.Report?, tradeDecision: String, regime: String = "", emotion: String = "") {
        if (patternReport == null || !patternReport.isValid || patternReport.dominantDirection == "NEUTRAL") return
        val relevant = patternReport.detections.filter { it.direction == patternReport.dominantDirection && it.confidence > 0.8f }.map { it.name }.distinct()
        if (relevant.isEmpty()) return

        synchronized(lock) {
            pendingTrades[tradeId] = PendingTrade(relevant, patternReport.dominantDirection, tradeDecision, regime.ifBlank { "UNKNOWN" }, emotion.ifBlank { "UNKNOWN" }, System.currentTimeMillis())
        }
        persistPending(context)
    }

    suspend fun registerTradeClose(context: Context, tradeId: Long, outcome: String, regime: String = "", emotion: String = "") = withContext(Dispatchers.IO) {
        val pending = synchronized(lock) { pendingTrades.remove(tradeId) } ?: run { restorePending(context); synchronized(lock) { pendingTrades.remove(tradeId) } } ?: return@withContext
        val ctxRegime = pending.regime.ifBlank { if (regime.isNotBlank()) regime else "UNKNOWN" }
        val ctxEmotion = pending.emotion.ifBlank { if (emotion.isNotBlank()) emotion else "UNKNOWN" }

        val patternCorrect = when {
            pending.patternDirection == "BULLISH" && pending.tradeDecision == "BUY" -> outcome == "WIN"
            pending.patternDirection == "BEARISH" && pending.tradeDecision == "SELL" -> outcome == "WIN"
            else -> return@withContext
        }

        statsMutex.withLock {
            val prefs = context.getSharedPreferences(PREFS_STATS, Context.MODE_PRIVATE)
            val stats = try { JSONObject(prefs.getString("stats", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
            for (patternName in pending.patterns) {
                val key = "${patternName}|${pending.patternDirection}|${ctxRegime}|${ctxEmotion}"
                val existing = stats.optJSONObject(key) ?: JSONObject().apply {
                    put("name", patternName); put("direction", pending.patternDirection); put("regime", ctxRegime); put("emotion", ctxEmotion); put("total", 0); put("wins", 0); put("losses", 0)
                }
                val total = existing.optInt("total", 0) + 1
                existing.put("total", total); existing.put("wins", existing.optInt("wins", 0) + if (patternCorrect) 1 else 0)
                existing.put("losses", existing.optInt("losses", 0) + if (patternCorrect) 0 else 1); existing.put("lastUpdated", System.currentTimeMillis())
                stats.put(key, existing)
            }
            prefs.edit().putString("stats", stats.toString()).apply()
        }
        persistPending(context)
    }

    suspend fun getAllStats(context: Context): List<PatternStat> = withContext(Dispatchers.IO) {
        getAllContextStats(context).groupBy { "${it.name}|${it.direction}" }.map { (_, list) ->
            val t = list.sumOf { it.total }; val w = list.sumOf { it.wins }
            PatternStat(list.first().name, list.first().direction, t, w, list.sumOf { it.losses }, if (t > 0) w.toFloat() / t else 0f)
        }.sortedByDescending { it.winRate }
    }

    suspend fun getAllContextStats(context: Context): List<ContextStat> = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS_STATS, Context.MODE_PRIVATE)
        val raw = try {
            val stats = JSONObject(prefs.getString("stats", "{}") ?: "{}"); val list = mutableListOf<ContextStat>()
            val keys = stats.keys()
            while (keys.hasNext()) {
                val key = keys.next(); val obj = stats.optJSONObject(key) ?: continue
                val t = obj.optInt("total", 0); val w = obj.optInt("wins", 0)
                list.add(ContextStat(obj.optString("name", key.substringBefore("|")), obj.optString("direction", "NEUTRAL"), obj.optString("regime", "UNKNOWN"), obj.optString("emotion", "UNKNOWN"), t, w, obj.optInt("losses", 0), if (t > 0) w.toFloat() / t else 0f))
            }
            list
        } catch (_: Exception) { emptyList() }
        raw.sortedByDescending { it.winRate }
    }

    fun resetAllStats(context: Context) {
        context.getSharedPreferences(PREFS_STATS, Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences(PREFS_PENDING, Context.MODE_PRIVATE).edit().clear().apply()
        synchronized(lock) { pendingTrades.clear() }
    }

    private fun persistPending(context: Context) {
        try {
            val json = JSONObject()
            synchronized(lock) {
                for ((id, p) in pendingTrades) json.put(id.toString(), JSONObject().apply {
                    put("patterns", JSONArray(p.patterns)); put("direction", p.patternDirection); put("decision", p.tradeDecision); put("regime", p.regime); put("emotion", p.emotion); put("timestamp", p.timestamp)
                })
            }
            context.getSharedPreferences(PREFS_PENDING, Context.MODE_PRIVATE).edit().putString("pending", json.toString()).apply()
        } catch (_: Exception) { }
    }

    private fun restorePending(context: Context) {
        try {
            val json = JSONObject(context.getSharedPreferences(PREFS_PENDING, Context.MODE_PRIVATE).getString("pending", "{}") ?: "{}")
            synchronized(lock) {
                val keys = json.keys()
                while (keys.hasNext()) {
                    val idStr = keys.next(); val id = idStr.toLongOrNull() ?: continue
                    if (pendingTrades.containsKey(id)) continue
                    val obj = json.optJSONObject(idStr) ?: continue
                    if (System.currentTimeMillis() - obj.optLong("timestamp", 0) > 24 * 60 * 60 * 1000L) continue
                    val arr = obj.optJSONArray("patterns") ?: continue; val patterns = mutableListOf<String>()
                    for (i in 0 until arr.length()) patterns.add(arr.getString(i))
                    pendingTrades[id] = PendingTrade(patterns, obj.optString("direction", "NEUTRAL"), obj.optString("decision", "BUY"), obj.optString("regime", "UNKNOWN"), obj.optString("emotion", "UNKNOWN"), obj.optLong("timestamp", 0))
                }
            }
        } catch (_: Exception) { }
    }
}
