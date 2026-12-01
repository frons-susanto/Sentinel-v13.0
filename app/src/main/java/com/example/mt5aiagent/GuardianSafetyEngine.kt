package com.example.mt5aiagent

import android.content.Context

object GuardianSafetyEngine {
    data class SafetyResult(
        val isBlocked: Boolean,
        val reason: String,
        val type: String
    )

    fun validateAction(
        context: Context,
        requestedAction: String,
        currentPrice: Double,
        trapEvents: List<EventBus.TradingEvent>,
        newsData: String,
        openTradesCount: Int,
        equity: Double,
        userDirectives: List<TrainingExample>,
        currentRegime: String,
        currentRsiH1: Double
    ): SafetyResult {

        // ═══ 1. TRAP CONFLICT ═══
        val trapConflict = trapEvents.any { event ->
            event.ageMs < 5 * 60_000L &&
            ((requestedAction == "BUY" && event.type.contains("BULL_TRAP")) ||
             (requestedAction == "SELL" && event.type.contains("BEAR_TRAP")))
        }
        if (trapConflict) {
            return SafetyResult(
                true,
                "⚠️ GUARDIAN: Terdeteksi Trap di area ini. Entry ditahan.",
                "TRAP"
            )
        }

        // ═══ 2. NEWS HIGH IMPACT ═══
        val hasNews = newsData.contains("High Impact", true) ||
                      newsData.contains("NFP", true) ||
                      newsData.contains("FOMC", true) ||
                      newsData.contains("CPI", true)
        if (hasNews) {
            val userOverrides = userDirectives.any {
                it.description.contains("trading saat berita", true)
            }
            if (!userOverrides) {
                return SafetyResult(
                    true,
                    "⚠️ GUARDIAN: Ada berita High Impact. Entry ditahan.",
                    "NEWS"
                )
            }
        }

        // ═══ 3. MARGIN LIMIT ═══
        if (openTradesCount >= 3) {
            return SafetyResult(
                true,
                "⚠️ GUARDIAN: Sudah $openTradesCount trade aktif. Maks 3.",
                "MARGIN"
            )
        }

        // ═══ 4. EQUITY CHECK ═══
        if (equity < 10.0) {
            return SafetyResult(
                true,
                "⚠️ GUARDIAN: Equity terlalu rendah ($equity).",
                "EQUITY"
            )
        }

        // ═══ 5. RL VETO ═══
        try {
            val rlAdvice = OnlineRlEngine.getRecommendation(context, currentRegime, currentRsiH1)
            if (rlAdvice == "WAIT" && requestedAction != "WAIT") {
                return SafetyResult(
                    true,
                    "⛔ GUARDIAN RL: Pengalaman masa lalu menunjukkan setup ini sering LOSS. Entry ditahan.",
                    "RL_VETO"
                )
            }
        } catch (_: Exception) { }

        return SafetyResult(false, "Aman", "NONE")
    }
}
