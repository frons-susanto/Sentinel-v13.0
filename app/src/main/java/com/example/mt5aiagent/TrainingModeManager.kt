package com.example.mt5aiagent

import android.content.Context

object TrainingModeManager {
    private const val PREFS_NAME = "TrainingModePrefs"

    data class TrainingState(
        val isActive: Boolean,
        val currentBroker: String?,
        val currentKey: String?,
        val startTime: Long
    )

    @Volatile private var activeState: TrainingState? = null

    fun startTraining(brokerPackage: String, key: String) {
        activeState = TrainingState(
            isActive = true,
            currentBroker = brokerPackage,
            currentKey = key,
            startTime = System.currentTimeMillis()
        )
    }

    fun stopTraining() {
        activeState = null
    }

    fun getState(): TrainingState? = activeState

    fun isTrainingActive(): Boolean = activeState?.isActive == true

    fun saveTrainedCoordinate(context: Context, pkg: String, key: String, x: Int, y: Int) {
        try {
            val prefs = context.getSharedPreferences("MT5Coordinates", Context.MODE_PRIVATE)
            val json = org.json.JSONObject().apply {
                put("x", x)
                put("y", y)
                put("trainedAt", System.currentTimeMillis())
            }
            prefs.edit().putString("${pkg}_${key}", json.toString()).apply()
        } catch (_: Exception) { }
    }

    fun getTrainedCoordinates(context: Context, pkg: String, key: String): Pair<Int, Int>? {
        return try {
            val prefs = context.getSharedPreferences("MT5Coordinates", Context.MODE_PRIVATE)
            val jsonStr = prefs.getString("${pkg}_${key}", null) ?: return null
            val json = org.json.JSONObject(jsonStr)
            Pair(json.getInt("x"), json.getInt("y"))
        } catch (_: Exception) { null }
    }

    fun clearAllTraining(context: Context) {
        try {
            context.getSharedPreferences("MT5Coordinates", Context.MODE_PRIVATE)
                .edit().clear().apply()
        } catch (_: Exception) { }
    }
}
