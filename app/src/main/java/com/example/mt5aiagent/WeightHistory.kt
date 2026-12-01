package com.example.mt5aiagent

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "weight_history")
data class WeightHistory(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val strategyId: Int = 0,
    val strategyName: String = "",
    val oldWeight: Float = 0f,
    val newWeight: Float = 0f,
    val reason: String = "",
    val approvedByUser: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
) {
    fun getWeightDelta(): Float = newWeight - oldWeight
    fun isIncrease(): Boolean = newWeight > oldWeight
    fun isDecrease(): Boolean = newWeight < oldWeight
}
