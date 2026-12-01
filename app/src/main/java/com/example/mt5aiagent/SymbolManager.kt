package com.example.mt5aiagent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object SymbolManager {

    private val defaultSymbols = listOf(
        SymbolConfig(symbolName = "XAUUSD", displayName = "Gold / USD", pipSize = 0.01, isActive = true),
        SymbolConfig(symbolName = "EURUSD", displayName = "Euro / USD", pipSize = 0.0001),
        SymbolConfig(symbolName = "GBPUSD", displayName = "Pound / USD", pipSize = 0.0001),
        SymbolConfig(symbolName = "USDJPY", displayName = "USD / Yen", pipSize = 0.01),
        SymbolConfig(symbolName = "BTCUSD", displayName = "Bitcoin / USD", pipSize = 1.0),
        SymbolConfig(symbolName = "ETHUSD", displayName = "Ethereum / USD", pipSize = 0.01)
    )

    @Volatile private var cachedSymbols: List<SymbolConfig>? = null
    @Volatile private var activeSymbol: String = "XAUUSD"

    suspend fun loadSymbols(context: Context, db: AppDatabase): List<SymbolConfig> = withContext(Dispatchers.IO) {
        try {
            var symbols = db.masterDao().getAllSymbols()
            if (symbols.isEmpty()) {
                defaultSymbols.forEach { db.masterDao().insertSymbol(it) }
                symbols = db.masterDao().getAllSymbols()
            }
            cachedSymbols = symbols
            val active = symbols.firstOrNull { it.isActive }
            if (active != null) {
                activeSymbol = active.symbolName
            } else if (symbols.isNotEmpty()) {
                val first = symbols.first()
                setActiveSymbol(context, db, first.symbolName)
                activeSymbol = first.symbolName
            }
            return@withContext symbols
        } catch (e: Exception) {
            return@withContext defaultSymbols
        }
    }

    suspend fun addSymbol(context: Context, db: AppDatabase, symbol: SymbolConfig): Boolean = withContext(Dispatchers.IO) {
        try {
            val existing = db.masterDao().getSymbolByName(symbol.symbolName)
            if (existing != null) return@withContext false
            db.masterDao().insertSymbol(symbol)
            cachedSymbols = null
            true
        } catch (e: Exception) {
            false
        }
    }

    suspend fun removeSymbol(context: Context, db: AppDatabase, symbolName: String): Boolean = withContext(Dispatchers.IO) {
        try {
            db.masterDao().deleteSymbolByName(symbolName)
            cachedSymbols = null
            if (activeSymbol == symbolName) {
                val all = db.masterDao().getAllSymbols()
                if (all.isNotEmpty()) {
                    setActiveSymbol(context, db, all.first().symbolName)
                } else {
                    activeSymbol = "XAUUSD"
                }
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    suspend fun setActiveSymbol(context: Context, db: AppDatabase, symbolName: String) = withContext(Dispatchers.IO) {
        try {
            val all = db.masterDao().getAllSymbols()
            all.forEach { sym ->
                // ✅ FIX UTAMA: DAO updateSymbolActive(symbolName: String, isActive: Boolean)
                //    sebelumnya salah mengirim sym.id (Int) sebagai argumen pertama
                db.masterDao().updateSymbolActive(sym.symbolName, sym.symbolName == symbolName)
            }
            activeSymbol = symbolName
        } catch (_: Exception) { }
    }

    fun getActiveSymbol(): String = activeSymbol

    fun getCachedSymbols(): List<SymbolConfig> = cachedSymbols ?: defaultSymbols

    suspend fun autoFollowFromManualTrade(
        context: Context,
        db: AppDatabase,
        detectedSymbol: String,
        onLog: (String) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            if (detectedSymbol.isBlank()) return@withContext false
            val normalized = normalizeSymbol(detectedSymbol)
            if (normalized.isBlank()) return@withContext false

            val existing = db.masterDao().getSymbolByName(normalized)
            if (existing == null) {
                val newSymbol = SymbolConfig(
                    symbolName = normalized,
                    displayName = normalized,
                    pipSize = guessPipSize(normalized),
                    isActive = true
                )
                db.masterDao().insertSymbol(newSymbol)
                onLog("🆕 Symbol baru dari trading manual: $normalized")
            } else if (!existing.isActive) {
                setActiveSymbol(context, db, normalized)
                onLog("🎯 Auto-follow: aktifkan $normalized")
            }
            activeSymbol = normalized
            true
        } catch (e: Exception) {
            onLog("⚠️ Auto-follow error: ${e.message}")
            false
        }
    }

    private fun normalizeSymbol(raw: String): String {
        return raw.uppercase()
            .replace("/", "")
            .replace("-", "")
            .replace(" ", "")
            .replace(".", "")
            .trim()
            .take(12)
    }

    private fun guessPipSize(symbol: String): Double {
        return when {
            symbol.contains("BTC") || symbol.contains("ETH") -> 1.0
            symbol.contains("JPY") -> 0.01
            symbol.contains("XAU") || symbol.contains("XAG") -> 0.01
            symbol.contains("OIL") || symbol.contains("WTI") -> 0.01
            symbol.contains("US30") || symbol.contains("NAS") || symbol.contains("SPX") -> 1.0
            else -> 0.0001
        }
    }

    fun reset(context: Context, db: AppDatabase) {
        try {
            cachedSymbols = null
            activeSymbol = "XAUUSD"
        } catch (_: Exception) { }
    }
}
