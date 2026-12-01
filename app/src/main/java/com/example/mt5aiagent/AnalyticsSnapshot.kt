package com.example.mt5aiagent

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "analytics_snapshot")
data class AnalyticsSnapshot(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val periodDays: Int = 30,
    val totalTrades: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val breakeven: Int = 0,
    val winRate: Float = 0f,
    val profitFactor: Float = 0f,
    val maxDrawdownPct: Float = 0f,
    val avgWinPoints: Float = 0f,
    val avgLossPoints: Float = 0f,
    val expectancy: Float = 0f,
    val bestSetup: String = "",
    val worstSetup: String = "",
    val notes: String = ""
) {
    fun isProfitable(): Boolean = profitFactor > 1f && winRate > 0.5f
    fun isDangerous(): Boolean = maxDrawdownPct > 20f || profitFactor < 0.8f
}
