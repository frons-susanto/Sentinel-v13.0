package com.example.mt5aiagent

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "training_examples")
data class TrainingExample(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String = "",
    val description: String = "",
    val exampleType: String = "TEXT",
    val regime: String = "ANY",
    val emotion: String = "ANY",
    val isActive: Boolean = true,
    val isDirective: Boolean = false,
    val timesUsedInTrades: Int = 0,
    val winCount: Int = 0,
    val lossCount: Int = 0,
    val effectivenessRate: Float = 0f,
    val createdAt: Long = System.currentTimeMillis(),
    
    // 🔥 KOLOM BARU: Untuk menyimpan timestamp
    val lastUsedTimestamp: Long = 0L 
) {
    fun calculateEffectiveness(): Float {
        val total = winCount + lossCount
        return if (total > 0) winCount.toFloat() / total else 0f
    }
}
