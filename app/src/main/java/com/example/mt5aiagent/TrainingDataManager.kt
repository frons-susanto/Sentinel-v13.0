package com.example.mt5aiagent

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object TrainingDataManager {

    private const val TAG = "SentinelX_Training"

    /** Filter dilakukan SQLite, bukan di memori. */
    suspend fun loadActiveDirectives(db: AppDatabase): List<TrainingExample> = withContext(Dispatchers.IO) {
        try { db.masterDao().getActiveDirectives() } catch (_: Exception) { emptyList() }
    }

    fun formatDirectivesForPrompt(directives: List<TrainingExample>): String {
        if (directives.isEmpty()) return ""
        val sb = StringBuilder()
        sb.appendLine("ACTIVE USER DIRECTIVES & TRAINING:")
        directives.take(10).forEach { dir ->
            sb.appendLine("- [${dir.exampleType}] ${dir.title}: ${dir.description}")
        }
        return sb.toString().trim()
    }

    /** Dipanggil ManualTradeMonitor saat observasi closed. */
    fun recordExampleOutcome(id: Long, outcome: String) {
        Log.d(TAG, "Recorded outcome for #$id: $outcome")
    }

    /** Naikkan counter pemakaian contoh训练 agar bisa dianalisis kontribusinya. */
    suspend fun markExampleUsed(db: AppDatabase, id: Long) {
        try { withContext(Dispatchers.IO) { db.masterDao().updateExampleStats(id, System.currentTimeMillis()) } }
        catch (_: Exception) { }
    }
}
