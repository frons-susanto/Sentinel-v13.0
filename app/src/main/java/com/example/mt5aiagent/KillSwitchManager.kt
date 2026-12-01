package com.example.mt5aiagent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * V11.8: Kill Switch Manager
 * Emergency stop yang menghentikan SEMUA activity.
 */
object KillSwitchManager {

    @Volatile private var isKilled = false
    @Volatile private var killedAt = 0L
    private const val COOLDOWN_MS = 3000L

    /**
     * Aktifkan kill switch.
     * Setelah ini, semua engine akan berhenti, dan bot tidak bisa start
     * sampai di-reset manual.
     */
    fun activate(context: Context): Boolean {
        return try {
            isKilled = true
            killedAt = System.currentTimeMillis()

            val prefs = context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)
            prefs.edit().putBoolean("KILL_SWITCH_ACTIVE", true).apply()

            true
        } catch (_: Exception) { false }
    }

    /**
     * Reset kill switch (user harus konfirmasi).
     */
    fun deactivate(context: Context): Boolean {
        return try {
            isKilled = false
            killedAt = 0L

            val prefs = context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)
            prefs.edit().putBoolean("KILL_SWITCH_ACTIVE", false).apply()

            true
        } catch (_: Exception) { false }
    }

    /**
     * Cek apakah kill switch aktif.
     */
    fun isActive(): Boolean = isKilled

    /**
     * Restore state dari SharedPreferences saat app start.
     */
    fun restoreState(context: Context) {
        try {
            val prefs = context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)
            isKilled = prefs.getBoolean("KILL_SWITCH_ACTIVE", false)
            if (isKilled) killedAt = System.currentTimeMillis()
        } catch (_: Exception) { }
    }

    /**
     * Get time since kill switch was activated.
     */
    fun getKilledDurationMs(): Long {
        return if (isKilled && killedAt > 0) {
            System.currentTimeMillis() - killedAt
        } else 0L
    }

    /**
     * Cek apakah kill switch boleh di-reset (cooldown).
     */
    fun canDeactivate(): Boolean {
        return !isKilled || getKilledDurationMs() > COOLDOWN_MS
    }
}
