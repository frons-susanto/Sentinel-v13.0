package com.example.mt5aiagent

import android.content.Context
import org.json.JSONObject

/**
 * V12.0: RL Policy Reader
 * ========================
 * Membaca rl_policy.json dari assets yang di-generate Python.
 * Format: { "0_LOW": {"BUY": 1.0, "SELL": -0.5, "WAIT": 0.2}, ... }
 *
 * Jika file tidak ada, fallback ke default policy.
 */
object RlPolicyReader {

    private var policyMap: Map<String, String>? = null
    private var fullPolicy: JSONObject? = null

    /**
     * Load policy dari assets.
     */
    fun loadPolicy(context: Context) {
        if (policyMap != null) return
        try {
            val jsonStr = context.assets.open("rl_policy.json").bufferedReader().use { it.readText() }
            val jsonObj = JSONObject(jsonStr)
            fullPolicy = jsonObj

            val map = mutableMapOf<String, String>()
            val keys = jsonObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val stateObj = jsonObj.optJSONObject(key) ?: continue

                // Cari action dengan Q-value tertinggi
                var bestAction = "WAIT"
                var maxQ = -999.0
                for (action in listOf("BUY", "SELL", "WAIT")) {
                    val qVal = stateObj.optDouble(action, 0.0)
                    if (qVal > maxQ) {
                        maxQ = qVal
                        bestAction = action
                    }
                }
                map[key] = bestAction
            }
            policyMap = map
        } catch (_: Exception) {
            // Fallback default policy
            policyMap = mapOf(
                "0_LOW" to "BUY",
                "0_MID" to "WAIT",
                "0_HIGH" to "SELL",
                "1_LOW" to "BUY",
                "1_MID" to "WAIT",
                "1_HIGH" to "SELL",
                "2_LOW" to "WAIT",
                "2_MID" to "WAIT",
                "2_HIGH" to "WAIT",
                "3_LOW" to "WAIT",
                "3_MID" to "WAIT",
                "3_HIGH" to "WAIT",
                "4_LOW" to "WAIT",
                "4_MID" to "WAIT",
                "4_HIGH" to "WAIT"
            )
            fullPolicy = null
        }
    }

    /**
     * Get action dari policy.
     */
    fun getAction(regime: String, rsi: Double): String {
        val policy = policyMap ?: return "WAIT"
        val stateKey = getStateKey(regime, rsi)
        return policy[stateKey] ?: "WAIT"
    }

    /**
     * Get Q-value untuk action tertentu (untuk detail analytics).
     */
    fun getQValue(regime: String, rsi: Double, action: String): Double {
        return try {
            val stateKey = getStateKey(regime, rsi)
            fullPolicy?.optJSONObject(stateKey)?.optDouble(action, 0.0) ?: 0.0
        } catch (_: Exception) { 0.0 }
    }

    /**
     * Get state key format: "{regimeIdx}_{rsiBin}"
     * regimeIdx: 0=TRENDING_UP, 1=TRENDING_DOWN, 2=RANGING, 3=VOLATILE, 4=UNKNOWN
     */
    private fun getStateKey(regime: String, rsi: Double): String {
        val rIdx = when {
            regime.contains("TRENDING_UP", true) -> 0
            regime.contains("TRENDING_DOWN", true) -> 1
            regime.contains("RANGING", true) -> 2
            regime.contains("VOLATILE", true) -> 3
            else -> 4
        }
        val rsiBin = when {
            rsi < 30.0 -> "LOW"
            rsi > 70.0 -> "HIGH"
            else -> "MID"
        }
        return "${rIdx}_$rsiBin"
    }

    /**
     * Check apakah policy loaded.
     */
    fun isLoaded(): Boolean = policyMap != null

    /**
     * Reset (untuk reload).
     */
    fun reset() {
        policyMap = null
        fullPolicy = null
    }
}
