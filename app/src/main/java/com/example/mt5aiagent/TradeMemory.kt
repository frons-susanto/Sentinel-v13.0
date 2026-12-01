package com.example.mt5aiagent

import androidx.room.Entity
import androidx.room.PrimaryKey

// 🔥 UBAH NAMA TABEL UNTUK MEMAKSA ROOM MEMBUAT TABEL BARU
@Entity(tableName = "trade_memory_v2")
data class TradeMemory(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val decision: String = "WAIT",
    val lotSize: String = "0.01",
    val slPoints: Int = 0,
    val tpPoints: Int = 0,
    val entryPrice: Double = 0.0,
    val slPrice: Double = 0.0,
    val tpPrice: Double = 0.0,
    val setupContext: String = "",
    val confluence: String = "",
    val strategyName: String = "",
    val reasoning: String = "",
    val regime: String = "UNKNOWN",
    val votingDetail: String = "",
    val consensusScore: Float = 0f,
    val emotionAtEntry: String = "NEUTRAL",
    val emotionIntensity: Float = 0f,
    val emotionMultiplier: Float = 1f,
    val appliedExampleIds: String = "",
    val maePoints: Int? = null,
    val mfePoints: Int? = null,
    val quality: String? = null,
    val outcome: String? = null,
    val pnlPoints: Int? = null,
    val closedAt: Long? = null,
    
    // Fitur 'notes' tetap aman
    val notes: String = "" 
) {
    fun isOpen(): Boolean = closedAt == null
    fun isWin(): Boolean = outcome == "WIN"
    fun isLoss(): Boolean = outcome == "LOSS"
    fun isBreakeven(): Boolean = outcome == "BE"
    fun getRiskRewardRatio(): Double = if (slPoints > 0) tpPoints.toDouble() / slPoints else 0.0
    fun getDurationMinutes(): Long = if (closedAt != null) (closedAt - timestamp) / 60_000L else 0
}
