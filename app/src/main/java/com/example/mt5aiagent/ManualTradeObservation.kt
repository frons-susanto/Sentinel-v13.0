package com.example.mt5aiagent

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "manual_trade_observations")
data class ManualTradeObservation(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val decision: String = "WAIT",
    val entryPrice: Double = 0.0,
    val lotSize: Double = 0.01,
    val symbol: String = "",
    val brokerPackage: String = "",
    val detectedBy: String = "AUTO_SCAN",
    val regime: String = "UNKNOWN",
    val rsiH1: Double = 50.0,
    val stochK: Double = 50.0,
    val adxH1: Double = 20.0,
    val emotion: String = "NEUTRAL",
    val currentPrice: Double = 0.0,
    
    // 🔥 KOLOM INI WAJIB ADA UNTUK SYMBIOTICFEEDBACKENGINE
    val notes: String = "", 
    
    val outcome: String? = null,
    val pnlPoints: Int? = null,
    val closePrice: Double? = null,
    val closeTime: Long? = null,
    val durationMinutes: Int? = null
)
