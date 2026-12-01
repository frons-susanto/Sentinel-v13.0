package com.example.mt5aiagent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

object GroqCommandParser {
    data class ChatMessage(val role: String, val content: String)

    data class SystemState(
        val isServiceActive: Boolean, val isPaused: Boolean,
        val activeStrategy: String, val activeLot: String,
        val lastDecision: String, val lastReasoning: String,
        val totalTrades: Int, val winRate: Double,
        val availableStrategies: List<String>, val brokerStatus: String
    )

    data class ParsedCommand(
        val action: String, val systemResponse: String,
        val requiresConfirmation: Boolean, val parameters: Map<String, String>
    )

    suspend fun parseUserCommand(
        context: Context, userInput: String,
        state: SystemState, history: List<ChatMessage>, attachedImage: String?
    ): ParsedCommand? = withContext(Dispatchers.IO) {
        try {
            val input = userInput.lowercase().trim()

            return@withContext when {
                input.contains("status") || input.contains("kondisi") -> ParsedCommand(
                    action = "GET_STATUS", systemResponse = buildStatusResponse(state),
                    requiresConfirmation = false, parameters = emptyMap()
                )
                input.contains("performa") || input.contains("performance") -> ParsedCommand(
                    action = "GET_PERFORMANCE",
                    systemResponse = "📈 Trade: ${state.totalTrades}, Win Rate: ${String.format("%.1f", state.winRate)}%",
                    requiresConfirmation = false, parameters = emptyMap()
                )
                input.contains("alasan") || input.contains("kenapa") -> ParsedCommand(
                    action = "EXPLAIN_LAST_DECISION",
                    systemResponse = "💭 Alasan terakhir: ${state.lastReasoning}",
                    requiresConfirmation = false, parameters = emptyMap()
                )
                input.contains("tahan") || input.contains("pause") -> ParsedCommand(
                    action = "PAUSE_EXECUTION", systemResponse = "⏸️ Eksekusi ditahan.",
                    requiresConfirmation = false, parameters = emptyMap()
                )
                input.contains("lanjut") || input.contains("resume") -> ParsedCommand(
                    action = "RESUME_EXECUTION", systemResponse = "▶️ Eksekusi dilanjutkan.",
                    requiresConfirmation = false, parameters = emptyMap()
                )
                input.contains("stop") || input.contains("berhenti") -> ParsedCommand(
                    action = "STOP_SERVICE", systemResponse = "🛑 Layanan dihentikan.",
                    requiresConfirmation = true, parameters = emptyMap()
                )
                input.contains("mulai") || input.contains("start") -> ParsedCommand(
                    action = "START_SERVICE", systemResponse = "▶️ Memulai layanan...",
                    requiresConfirmation = false, parameters = emptyMap()
                )
                input.contains("emergency") || input.contains("darurat") -> ParsedCommand(
                    action = "EMERGENCY_CLOSE",
                    systemResponse = "🚨 Emergency close akan menutup SEMUA posisi. Lanjutkan?",
                    requiresConfirmation = true, parameters = emptyMap()
                )
                input.contains("ganti strategi") -> {
                    val strategyName = extractStrategyName(input, state.availableStrategies)
                    if (strategyName != null) ParsedCommand(
                        action = "CHANGE_STRATEGY", systemResponse = "🔄 Ganti strategi ke: $strategyName",
                        requiresConfirmation = false, parameters = mapOf("strategyName" to strategyName)
                    ) else ParsedCommand(
                        action = "CHAT",
                        systemResponse = "Strategi tidak ditemukan. Tersedia: ${state.availableStrategies.joinToString(", ")}",
                        requiresConfirmation = false, parameters = emptyMap()
                    )
                }
                input.contains("analisis") || input.contains("analisa") -> ParsedCommand(
                    action = "ANALYZE_NOW", systemResponse = "🔍 Menganalisis pasar...",
                    requiresConfirmation = false, parameters = emptyMap()
                )
                else -> ParsedCommand(
                    action = "CHAT",
                    systemResponse = "🤖 Perintah diterima.\n\nTersedia:\n• status\n• performa\n• alasan\n• tahan / lanjut\n• mulai / stop\n• emergency\n• analisis",
                    requiresConfirmation = false, parameters = emptyMap()
                )
            }
        } catch (e: Exception) {
            return@withContext ParsedCommand(
                action = "CHAT", systemResponse = "⚠️ Error: ${e.message}",
                requiresConfirmation = false, parameters = emptyMap()
            )
        }
    }

    private fun buildStatusResponse(state: SystemState): String {
        return buildString {
            appendLine("📊 STATUS SISTEM")
            appendLine("• Layanan: ${if (state.isServiceActive) "🟢 Aktif" else "🔴 Nonaktif"}")
            appendLine("• Paused: ${if (state.isPaused) "⏸️ Ya" else "▶️ Tidak"}")
            appendLine("• Strategi: ${state.activeStrategy}")
            appendLine("• Lot Mode: ${state.activeLot}")
            appendLine("• Keputusan Terakhir: ${state.lastDecision}")
            appendLine("• Total Trades: ${state.totalTrades}")
            appendLine("• Win Rate: ${String.format("%.1f", state.winRate)}%")
            appendLine("• Broker: ${state.brokerStatus}")
        }.trim()
    }

    private fun extractStrategyName(input: String, available: List<String>): String? {
        for (strategy in available) {
            if (input.contains(strategy.lowercase())) return strategy
        }
        return null
    }
}
