package com.example.mt5aiagent

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "symbol_configs")
data class SymbolConfig(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val symbolName: String,
    val displayName: String = "",
    val pipSize: Double = 0.01,
    val pointValue: Double = 1.0,
    val enabled: Boolean = true,
    val isActive: Boolean = false,
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis()
) {
    // 🔥 FUNGSI getDisplayName() SUDAH DIHAPUS DARI SINI
    // Karena Kotlin sudah otomatis membuatkan getter untuk 'val displayName'
    
    fun getSafeDisplayName(): String = displayName.ifBlank { symbolName }

    fun getPipLabel(): String = "1 pt = $pipSize"

    fun isCrypto(): Boolean = symbolName.contains("BTC") || symbolName.contains("ETH")

    fun isMetal(): Boolean = symbolName.contains("XAU") || symbolName.contains("XAG")

    fun isForex(): Boolean = symbolName.length == 6 &&
                             !isCrypto() && !isMetal() &&
                             symbolName.all { it.isLetter() }
}
