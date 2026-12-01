package com.example.mt5aiagent

import android.content.Context

object TokenBudgetManager {
    data class Status(
        val tokensUsed: Long,
        val dailyLimit: Long,
        val percentUsed: Float,
        val level: String
    )

    private const val PREFS_NAME = "AiAgentPrefs"
    private const val KEY_TOKENS = "TOKEN_USED_TODAY"
    private const val KEY_DATE = "TOKEN_DATE"
    private const val DAILY_LIMIT = 100_000L

    fun getStatus(context: Context): Status {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = System.currentTimeMillis() / 86_400_000L
        val lastDate = prefs.getLong(KEY_DATE, 0L)
        if (lastDate != today) {
            prefs.edit().putLong(KEY_DATE, today).putLong(KEY_TOKENS, 0L).apply()
            return Status(0L, DAILY_LIMIT, 0f, "OK")
        }
        val used = prefs.getLong(KEY_TOKENS, 0L)
        val percent = if (DAILY_LIMIT > 0) used.toFloat() / DAILY_LIMIT else 0f
        val level = when {
            percent < 0.7f -> "OK"
            percent < 0.9f -> "WARN"
            else -> "CRITICAL"
        }
        return Status(used, DAILY_LIMIT, percent, level)
    }

    fun recordUsage(context: Context, tokens: Long) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = prefs.getLong(KEY_TOKENS, 0L)
        prefs.edit().putLong(KEY_TOKENS, current + tokens).apply()
    }

    fun resetDaily(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putLong(KEY_TOKENS, 0L)
            .putLong(KEY_DATE, System.currentTimeMillis() / 86_400_000L)
            .apply()
    }
}
