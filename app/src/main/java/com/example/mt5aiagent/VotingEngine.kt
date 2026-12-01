package com.example.mt5aiagent

object VotingEngine {
    data class VoteResult(
        val decision: String,
        val consensusScore: Float,
        val votingDetail: String,
        val winningStrategyName: String
    )

    fun vote(
        strategies: List<StrategyConfig>,
        groqDecision: String,
        groqConfidence: Float,
        regime: MarketRegimeDetector.Regime,
        emotion: MarketEmotionDetector.Emotion
    ): VoteResult {
        if (groqConfidence >= 0.85f) {
            return VoteResult(groqDecision, groqConfidence, "Groq high confidence (${(groqConfidence * 100).toInt()}%)", "")
        }
        if (groqDecision == "WAIT" && groqConfidence < 0.4f) {
            return VoteResult("WAIT", 1f - groqConfidence, "Groq WAIT (low confidence)", "")
        }

        val activeStrategies = strategies.filter { it.enabled && it.currentWeight > 0f }
        if (activeStrategies.isEmpty()) {
            return VoteResult(groqDecision, groqConfidence, "No active strategies", "")
        }

        var buyWeight = 0f
        var sellWeight = 0f
        var waitWeight = 0f
        val detailBuilder = StringBuilder()

        for (strategy in activeStrategies) {
            val weight = strategy.currentWeight
            val strategyVote = when {
                groqDecision == "BUY" && weight > 0.3f -> "BUY"
                groqDecision == "SELL" && weight > 0.3f -> "SELL"
                else -> "WAIT"
            }
            when (strategyVote) {
                "BUY" -> buyWeight += weight
                "SELL" -> sellWeight += weight
                else -> waitWeight += weight
            }
            detailBuilder.append("• ${strategy.strategyName} (w=${(weight * 100).toInt()}%): $strategyVote\n")
        }

        val totalWeight = buyWeight + sellWeight + waitWeight
        val finalDecision = when {
            buyWeight > sellWeight && buyWeight > waitWeight -> "BUY"
            sellWeight > buyWeight && sellWeight > waitWeight -> "SELL"
            else -> "WAIT"
        }
        val winnerWeight = when (finalDecision) {
            "BUY" -> buyWeight
            "SELL" -> sellWeight
            else -> waitWeight
        }
        val consensusScore = if (totalWeight > 0) winnerWeight / totalWeight else 0f
        val winningStrategy = activeStrategies.maxByOrNull { it.currentWeight }?.strategyName ?: ""

        return VoteResult(
            decision = finalDecision, consensusScore = consensusScore,
            votingDetail = "Voting ($finalDecision): ${(consensusScore * 100).toInt()}%\n$detailBuilder",
            winningStrategyName = winningStrategy
        )
    }
}
