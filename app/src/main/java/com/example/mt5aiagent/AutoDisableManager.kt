package com.example.mt5aiagent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object AutoDisableManager {
    data class DisableCheck(val shouldDisable: Boolean, val reason: String, val isWhitelisted: Boolean = false, val isBlacklisted: Boolean = false)

    suspend fun isGloballyDisabled(context: Context, patternName: String, direction: String): DisableCheck = withContext(Dispatchers.IO) {
        if (PatternGovernanceConfig.isWhitelisted(context, patternName)) return@withContext DisableCheck(false, "whitelisted", isWhitelisted = true)
        if (PatternGovernanceConfig.isBlacklisted(context, patternName)) return@withContext DisableCheck(true, "blacklisted", isBlacklisted = true)
        
        val cfg = PatternGovernanceConfig.load(context)
        val match = PatternMemoryTracker.getAllStats(context).find { it.name == patternName && it.direction == direction } ?: return@withContext DisableCheck(false, "no_data")
        if (match.total < cfg.absMinSamples) return@withContext DisableCheck(false, "insufficient_samples")
        if (match.winRate < cfg.absWrThreshold) return@withContext DisableCheck(true, "$patternName: WR ${(match.winRate * 100).toInt()}% (n=${match.total})")
        
        return@withContext DisableCheck(false, "ok")
    }

    suspend fun isDisabledInContext(context: Context, patternName: String, direction: String, regime: String, emotion: String): DisableCheck = withContext(Dispatchers.IO) {
        if (PatternGovernanceConfig.isWhitelisted(context, patternName)) return@withContext DisableCheck(false, "whitelisted", isWhitelisted = true)
        if (PatternGovernanceConfig.isBlacklisted(context, patternName)) return@withContext DisableCheck(true, "blacklisted", isBlacklisted = true)
        
        val cfg = PatternGovernanceConfig.load(context)
        if (!cfg.enableContextBlock) return@withContext DisableCheck(false, "context_block_disabled")
        
        val (gR, gE) = PatternGovernanceConfig.getContextKey(regime, emotion, cfg.granularity)
        val match = PatternMemoryTracker.getAllContextStats(context).find { it.name == patternName && it.direction == direction && it.regime == gR && it.emotion == gE } ?: return@withContext DisableCheck(false, "no_context_data")
        if (match.total < cfg.ctxMinSamples) return@withContext DisableCheck(false, "insufficient_ctx")
        if (match.winRate < cfg.ctxWrThreshold) return@withContext DisableCheck(true, "$patternName di ${regime}/${emotion}: WR ${(match.winRate * 100).toInt()}% (n=${match.total})")
        
        return@withContext DisableCheck(false, "ok")
    }

    fun reset(context: Context) {
        PatternMemoryTracker.resetAllStats(context)
        PatternGovernanceConfig.reset(context)
    }
}
