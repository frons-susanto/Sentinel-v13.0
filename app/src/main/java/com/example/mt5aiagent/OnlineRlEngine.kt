package com.example.mt5aiagent

import android.content.Context
import org.json.JSONObject

/**
 * V12.0: Online RL Engine (Q-Learning)
 * =====================================
 * Update Q-Table setiap kali trade closed (reward/punishment).
 * Data disimpan di SharedPreferences.
 */
object OnlineRlEngine {

    private const val PREFS_NAME = "RlEnginePrefs"
    private const val KEY_Q_TABLE = "q_table"
    private const val ALPHA = 0.1f  // Learning rate
    private val actions = arrayOf("WAIT", "BUY", "SELL")

    /**
     * Get recommendation berdasarkan Q-Table.
     */
    fun getRecommendation(context: Context, regime: String, rsi: Double): String {
        val stateKey = getStateKey(regime, rsi)
        val qTable = loadQTable(context)
        val stateObj = qTable.optJSONObject(stateKey) ?: return "WAIT"

        var bestAction = "WAIT"
        var maxQ = -999.0f

        for (i in actions.indices) {
            val qVal = stateObj.optDouble(actions[i], 0.0).toFloat()
            if (qVal > maxQ) {
                maxQ = qVal
                bestAction = actions[i]
            }
        }
        return bestAction
    }

    /**
     * Update Q-Value (Q-Learning formula):
     * Q(s,a) = Q(s,a) + α * (reward - Q(s,a))
     */
    fun updateQValue(
        context: Context,
        regime: String,
        rsi: Double,
        action: String,
        reward: Float
    ) {
        if (!actions.contains(action)) return

        val stateKey = getStateKey(regime, rsi)
        val qTable = loadQTable(context)

        val stateObj = qTable.optJSONObject(stateKey) ?: JSONObject()
        val currentQ = stateObj.optDouble(action, 0.0).toFloat()

        // Q-Learning update
        val newQ = currentQ + ALPHA * (reward - currentQ)

        stateObj.put(action, newQ.toDouble())
        qTable.put(stateKey, stateObj)

        saveQTable(context, qTable)
    }

    /**
     * State key format: "{regimeIdx}_{rsiBin}"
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

    private fun loadQTable(context: Context): JSONObject {
        val jsonStr = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_Q_TABLE, "{}") ?: "{}"
        return try { JSONObject(jsonStr) } catch (_: Exception) { JSONObject() }
    }

    private fun saveQTable(context: Context, qTable: JSONObject) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_Q_TABLE, qTable.toString()).apply()
    }

    /**
     * Reset semua learned data.
     */
    fun resetLearning(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
    }

    /**
     * Get Q-Table size (untuk info UI).
     */
    fun getQTableSize(context: Context): Int {
        return try {
            loadQTable(context).length()
        } catch (_: Exception) { 0 }
    }
}
