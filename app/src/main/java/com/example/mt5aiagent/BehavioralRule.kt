package com.example.mt5aiagent

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "behavioral_rules")
data class BehavioralRule(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val enabled: Boolean = true, 
    val description: String = "",
    val winRate: Float = 0f,
    val ruleType: String = "PATTERN",
    val pattern: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    
    // 🔥 KOLOM INI WAJIB ADA UNTUK SYMBIOTICFEEDBACKENGINE
    val conditionsJson: String = "",
    val sampleCount: Int = 0,
    val confidence: Float = 0f
)
