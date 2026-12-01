package com.example.mt5aiagent

import android.content.Context

object AutoHedgeGridEngine {
    @Volatile private var activeGridCount = 0
    @Volatile private var lastCheckTime = 0L

    fun getActiveGridCount(): Int = activeGridCount

    fun reset() {
        activeGridCount = 0
        lastCheckTime = 0L
    }

    suspend fun checkAndRun(
        context: Context,
        db: AppDatabase,
        currentPrice: Double,
        onLog: (String) -> Unit,
        onExecute: suspend (decision: String, lot: String, sl: Int, tp: Int) -> Boolean,
        onCloseAll: suspend () -> Boolean
    ) {
        val now = System.currentTimeMillis()
        if (now - lastCheckTime < 30_000L) return
        lastCheckTime = now
        // Placeholder: implementasi grid logic di V11.8
    }
}
