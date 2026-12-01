package com.example.mt5aiagent

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

object SymbioticFeedbackEngine {

    data class OverrideRecord(
        val observationId: Long,
        val reason: String,
        val timestamp: Long,
        val action: String,
        val regime: String,
        val rsi: Double
    )

    private val overrideHistory = mutableListOf<OverrideRecord>()
    private val lock = Any()

    suspend fun recordUserOverride(
        context: Context,
        db: AppDatabase,
        observationId: Long,
        action: String,
        regime: String,
        rsi: Double,
        userReason: String,
        onLog: (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        try {
            if (observationId <= 0L || userReason.isBlank()) return@withContext

            val trimmed = userReason.trim().take(300)

            synchronized(lock) {
                overrideHistory.removeAll { it.observationId == observationId }
                overrideHistory.add(
                    OverrideRecord(
                        observationId = observationId,
                        reason = trimmed,
                        timestamp = System.currentTimeMillis(),
                        action = action,
                        regime = regime,
                        rsi = rsi
                    )
                )
            }

            val obs = try { db.masterDao().getManualObservationById(observationId) } catch (_: Exception) { null }
            if (obs != null) {
                val newNotes = if (obs.notes.isBlank()) "OVERRIDE: $trimmed"
                              else "${obs.notes} | OVERRIDE: $trimmed"
                try { db.masterDao().updateManualObservationNotes(observationId, newNotes) } catch (_: Exception) { }
                withContext(Dispatchers.Main) { onLog("📝 [Feedback] Alasan dicatat: \"$trimmed\"") }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            withContext(Dispatchers.Main) { onLog("⚠️ Gagal mencatat override: ${e.message}") }
        }
    }

    suspend fun evaluateOverrideOutcome(
        context: Context,
        db: AppDatabase,
        observationId: Long,
        onLog: (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        try {
            val override = synchronized(lock) {
                overrideHistory.find { it.observationId == observationId }
            } ?: return@withContext

            val obs = try { db.masterDao().getManualObservationById(observationId) } catch (_: Exception) { null }
                ?: return@withContext
            val outcome = obs.outcome ?: return@withContext

            // ═══ RL REWARD / PUNISHMENT ═══
            val reward = if (outcome == "WIN") 1.0f else -1.0f
            OnlineRlEngine.updateQValue(context, override.regime, override.rsi, override.action, reward)

            withContext(Dispatchers.Main) {
                onLog("🧠 [RL] Umpan balik diberikan: Reward $reward")
                if (outcome == "WIN") {
                    onLog("🧠 [Feedback] Alasan \"${override.reason}\" BENAR (+1 Reward)")
                } else if (outcome == "LOSS") {
                    onLog("🧠 [Feedback] Alasan \"${override.reason}\" SALAH (-1 Punishment)")
                }
            }

            saveLearnedRule(db, override.reason, outcome == "WIN")
            synchronized(lock) { overrideHistory.remove(override) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            withContext(Dispatchers.Main) { onLog("⚠️ Gagal evaluasi feedback: ${e.message}") }
        }
    }

    private suspend fun saveLearnedRule(db: AppDatabase, reason: String, isPositive: Boolean) {
        try {
            val conds = JSONObject().apply {
                put("userReason", reason)
                put("learnedType", if (isPositive) "VALID" else "DANGEROUS")
            }
            val rule = BehavioralRule(
                ruleType = if (isPositive) "OVERRIDE_VALID" else "OVERRIDE_DANGER",
                conditionsJson = conds.toString(),
                description = if (isPositive) "Alasan \"$reason\" TERBUKTI menguntungkan"
                              else "Hindari alasan \"$reason\"",
                winRate = if (isPositive) 1.0f else 0.0f,
                sampleCount = 1,
                confidence = 0.7f
            )
            db.masterDao().insertBehavioralRule(rule)
        } catch (_: Exception) { }
    }

    fun reset() {
        synchronized(lock) { overrideHistory.clear() }
    }
}
