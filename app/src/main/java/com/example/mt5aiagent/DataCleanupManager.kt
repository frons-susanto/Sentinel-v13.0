package com.example.mt5aiagent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object DataCleanupManager {

    data class CleanupResult(
        val tradesDeleted: Int = 0,
        val observationsDeleted: Int = 0,
        val cacheCleared: Boolean = false,
        val durationMs: Long = 0,
        val error: String? = null
    )

    private const val TRADE_RETENTION_DAYS = 90
    private const val AUTO_CLEANUP_INTERVAL_MS = 24 * 60 * 60 * 1000L

    suspend fun runCleanup(context: Context, db: AppDatabase): CleanupResult = withContext(Dispatchers.IO) {
        val startTime = System.currentTimeMillis()
        var tradesDeleted = 0
        var cacheCleared = false
        var error: String? = null

        try {
            val tradeCutoff = startTime - (TRADE_RETENTION_DAYS * 24L * 60L * 60L * 1000L)
            try {
                db.masterDao().deleteOldClosedTrades(tradeCutoff)
                tradesDeleted = db.masterDao().getClosedTrades(500).size
            } catch (_: Exception) { }

            try {
                GroqResponseCache.clear()
                cacheCleared = true
            } catch (_: Exception) { }

            try {
                db.masterDao().clearInactiveBehavioralRules()
            } catch (_: Exception) { }

        } catch (e: Exception) {
            error = e.message
        }

        val duration = System.currentTimeMillis() - startTime
        return@withContext CleanupResult(
            tradesDeleted = tradesDeleted,
            cacheCleared = cacheCleared,
            durationMs = duration,
            error = error
        )
    }

    suspend fun startAutoCleanup(
        context: Context,
        db: AppDatabase,
        onLog: (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        try {
            val prefs = context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)
            val lastCleanup = prefs.getLong("LAST_CLEANUP", 0L)
            val now = System.currentTimeMillis()

            if (now - lastCleanup < AUTO_CLEANUP_INTERVAL_MS) {
                val hoursLeft = ((AUTO_CLEANUP_INTERVAL_MS - (now - lastCleanup)) / 3600000L)
                onLog("🧹 Next cleanup in ${hoursLeft}h")
                return@withContext
            }

            onLog("🧹 Running auto-cleanup...")
            val result = runCleanup(context, db)
            prefs.edit().putLong("LAST_CLEANUP", now).apply()

            if (result.error != null) {
                onLog("⚠️ Cleanup error: ${result.error}")
            } else {
                onLog("✅ Cleanup done in ${result.durationMs}ms")
                if (result.tradesDeleted > 0) onLog("   Trades: ${result.tradesDeleted}")
                if (result.cacheCleared) onLog("   Cache: cleared")
            }
        } catch (e: Exception) {
            onLog("⚠️ Auto-cleanup error: ${e.message}")
        }
    }

    suspend fun getDatabaseSize(context: Context): Long = withContext(Dispatchers.IO) {
        try {
            val dbFile = context.getDatabasePath("sentinel_x_database")
            if (dbFile.exists()) dbFile.length() else 0L
        } catch (_: Exception) { 0L }
    }

    fun formatSize(bytes: Long): String {
        return when {
            bytes >= 1024 * 1024 -> String.format("%.1f MB", bytes.toDouble() / (1024 * 1024))
            bytes >= 1024 -> String.format("%.1f KB", bytes.toDouble() / 1024)
            else -> "$bytes B"
        }
    }

    suspend fun getCleanupStats(context: Context, db: AppDatabase): Map<String, Any> = withContext(Dispatchers.IO) {
        try {
            val trades = db.masterDao().getClosedTrades(1000).size
            val open = db.masterDao().getUnclosedTrades().size
            val observations = try {
                db.masterDao().getClosedManualObservations(1000).size
            } catch (_: Exception) { 0 }
            val dbSize = getDatabaseSize(context)

            mapOf(
                "closed_trades" to trades,
                "open_trades" to open,
                "manual_observations" to observations,
                "db_size_bytes" to dbSize,
                "db_size_formatted" to formatSize(dbSize),
                "retention_days" to TRADE_RETENTION_DAYS
            )
        } catch (e: Exception) {
            mapOf("error" to (e.message ?: "unknown"))
        }
    }
}
