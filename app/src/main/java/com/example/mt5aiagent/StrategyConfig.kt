package com.example.mt5aiagent

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "strategy_configs")
data class StrategyConfig(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val strategyName: String = "",
    val customPrompt: String = "",
    val timeframesToAnalyze: String = "M5,M15,H1",
    val triggerConditionsJson: String = """{"triggers":[{"type":"time_fallback","intervalSecs":60}],"recommendedPollMs":2000}""",
    val baseWeight: Float = 0.33f,
    val currentWeight: Float = 0.33f,
    val enabled: Boolean = true,
    val winRate: Float = 0f,
    val totalTrades: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun getTimeframeList(): List<String> =
        timeframesToAnalyze.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    fun isActive(): Boolean = enabled && currentWeight > 0f
}
