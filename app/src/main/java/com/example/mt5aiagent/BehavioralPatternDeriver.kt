package com.example.mt5aiagent

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

object BehavioralPatternDeriver {
    private const val MIN_SAMPLES_FOR_RULE = 5

    suspend fun deriveRules(context: Context, db: AppDatabase, onLog: (String) -> Unit): Int = withContext(Dispatchers.IO) {
        try {
            val observations = db.masterDao().getClosedManualObservations(200)
            if (observations.size < 10) {
                withContext(Dispatchers.Main) { onLog("🧠 Deriver: Butuh min 10 closed trades") }
                return@withContext 0
            }
            val newRules = mutableListOf<BehavioralRule>()

            val buyObs = observations.filter { it.decision == "BUY" }
            if (buyObs.size >= MIN_SAMPLES_FOR_RULE) analyzeGroup(buyObs, "ENTRY_BUY")?.let { newRules.add(it) }

            val sellObs = observations.filter { it.decision == "SELL" }
            if (sellObs.size >= MIN_SAMPLES_FOR_RULE) analyzeGroup(sellObs, "ENTRY_SELL")?.let { newRules.add(it) }

            for (rule in newRules) {
                db.masterDao().insertBehavioralRule(rule)
                withContext(Dispatchers.Main) {
                    onLog("🧠 Rule Derived: [${rule.ruleType}] WR ${(rule.winRate * 100).toInt()}% (${rule.sampleCount} samples)")
                }
            }
            return@withContext newRules.size
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            withContext(Dispatchers.Main) { onLog("⚠️ Deriver error: ${e.message}") }
            return@withContext 0
        }
    }

    private fun analyzeGroup(obs: List<ManualTradeObservation>, type: String): BehavioralRule? {
        if (obs.isEmpty()) return null
        val total = obs.size
        val wins = obs.count { it.outcome == "WIN" }
        val winRate = wins.toFloat() / total
        val avgPnl = obs.mapNotNull { it.pnlPoints }.average().toFloat()

        val avgRsiH1 = obs.mapNotNull { it.rsiH1 }.average().takeIf { !it.isNaN() } ?: 50.0
        val avgStochK = obs.mapNotNull { it.stochK }.average().takeIf { !it.isNaN() } ?: 50.0
        val avgAdxH1 = obs.mapNotNull { it.adxH1 }.average().takeIf { !it.isNaN() } ?: 20.0

        val domRegime = obs.groupingBy { it.regime }.eachCount().maxByOrNull { it.value }?.key ?: "UNKNOWN"
        val domEmotion = obs.groupingBy { it.emotion }.eachCount().maxByOrNull { it.value }?.key ?: "NEUTRAL"

        val conds = JSONObject().apply {
            put("rsiH1Target", String.format(Locale.US, "%.1f", avgRsiH1))
            put("stochKTarget", String.format(Locale.US, "%.1f", avgStochK))
            put("adxH1Min", String.format(Locale.US, "%.1f", avgAdxH1 * 0.8))
            put("regime", domRegime)
            put("emotion", domEmotion)
            // ✅ avgPnl disimpan di JSON (entity tidak punya kolom avgPnl — tanpa perubahan skema)
            put("avgPnl", String.format(Locale.US, "%.1f", avgPnl))
        }

        val confidence = if (winRate >= 0.5f) winRate else (1.0f - winRate)
        val desc = "$type saat RSI H1 ~${String.format(Locale.US, "%.0f", avgRsiH1)} & Stoch M5 ~${String.format(Locale.US, "%.0f", avgStochK)} di regime $domRegime"

        // ✅ FIX UTAMA: hapus parameter 'avgPnl' (tidak ada di entity),
        //    ganti 'isActive' → 'enabled' (sesuai kolom DAO: WHERE enabled = 1)
        return BehavioralRule(
            ruleType = type,
            conditionsJson = conds.toString(),
            sampleCount = total,
            winRate = winRate,
            description = desc,
            confidence = confidence,
            enabled = true
        )
    }
}
