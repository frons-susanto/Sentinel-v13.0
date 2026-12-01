package com.example.mt5aiagent

object MultiStrategyManager {

    data class StrategyVote(
        val strategyId: Int,
        val strategyName: String,
        val decision: String,
        val confidence: Float,
        val weight: Float,
        val reasoning: String
    )

    data class AggregatedDecision(
        val finalDecision: String,
        val totalWeight: Float,
        val buyWeight: Float,
        val sellWeight: Float,
        val waitWeight: Float,
        val votes: List<StrategyVote>,
        val conflictDetected: Boolean,
        val winningStrategy: String,
        val summary: String
    )

    fun aggregateVotes(votes: List<StrategyVote>): AggregatedDecision {
        if (votes.isEmpty()) {
            return AggregatedDecision(
                "WAIT", 0f, 0f, 0f, 0f, emptyList(), false, "",
                "No active strategies"
            )
        }

        var buyWeight = 0f
        var sellWeight = 0f
        var waitWeight = 0f
        val winningStrategyMap = mutableMapOf<String, Float>()

        for (vote in votes) {
            val effectiveWeight = vote.weight * vote.confidence
            when (vote.decision.uppercase()) {
                "BUY" -> {
                    buyWeight += effectiveWeight
                    winningStrategyMap[vote.strategyName] = 
                        (winningStrategyMap[vote.strategyName] ?: 0f) + effectiveWeight
                }
                "SELL" -> {
                    sellWeight += effectiveWeight
                    winningStrategyMap[vote.strategyName] = 
                        (winningStrategyMap[vote.strategyName] ?: 0f) + effectiveWeight
                }
                else -> waitWeight += effectiveWeight
            }
        }

        val totalWeight = buyWeight + sellWeight + waitWeight
        val finalDecision = when {
            buyWeight > sellWeight && buyWeight > waitWeight -> "BUY"
            sellWeight > buyWeight && sellWeight > waitWeight -> "SELL"
            else -> "WAIT"
        }

        val conflictDetected = (buyWeight > 0.2f && sellWeight > 0.2f && 
                                 Math.abs(buyWeight - sellWeight) < 0.15f)

        val winningStrategy = winningStrategyMap.maxByOrNull { it.value }?.key ?: ""

        val sb = StringBuilder()
        sb.appendLine("STRATEGY VOTES (${votes.size}):")
        votes.sortedByDescending { it.weight * it.confidence }.forEach { v ->
            sb.appendLine("  • ${v.strategyName}: ${v.decision} (w=${(v.weight * 100).toInt()}%)")
        }
        sb.appendLine("FINAL: $finalDecision")
        if (conflictDetected) sb.appendLine("⚠️ CONFLICT")

        return AggregatedDecision(
            finalDecision = finalDecision,
            totalWeight = totalWeight,
            buyWeight = buyWeight,
            sellWeight = sellWeight,
            waitWeight = waitWeight,
            votes = votes,
            conflictDetected = conflictDetected,
            winningStrategy = winningStrategy,
            summary = sb.toString().trim()
        )
    }

    fun resolveConflict(aggregated: AggregatedDecision): String {
        if (!aggregated.conflictDetected) return aggregated.finalDecision
        return aggregated.votes.maxByOrNull { it.weight * it.confidence }?.decision ?: "WAIT"
    }

    fun canStrategyTrade(
        strategy: StrategyConfig,
        openTradesCount: Int,
        maxConcurrentTrades: Int = 3
    ): Boolean {
        if (!strategy.enabled) return false
        if (strategy.currentWeight <= 0.05f) return false
        if (openTradesCount >= maxConcurrentTrades) return false
        return true
    }

    fun getTopStrategies(strategies: List<StrategyConfig>, n: Int = 3): List<StrategyConfig> {
        return strategies.filter { it.enabled }
            .sortedByDescending { it.currentWeight }
            .take(n)
    }

    fun evaluateStrategy(
        strategy: StrategyConfig,
        marketBias: String,
        regime: String
    ): StrategyVote {
        val decision = when {
            marketBias == "BULLISH" && regime.contains("TRENDING_UP") -> "BUY"
            marketBias == "BEARISH" && regime.contains("TRENDING_DOWN") -> "SELL"
            marketBias == "BULLISH" && regime == "RANGING" -> "BUY"
            marketBias == "BEARISH" && regime == "RANGING" -> "SELL"
            else -> "WAIT"
        }
        val confidence = if (marketBias != "NEUTRAL") 0.7f else 0.3f
        return StrategyVote(
            strategyId = strategy.id,
            strategyName = strategy.strategyName,
            decision = decision,
            confidence = confidence,
            weight = strategy.currentWeight,
            reasoning = "$marketBias bias in $regime"
        )
    }
}
