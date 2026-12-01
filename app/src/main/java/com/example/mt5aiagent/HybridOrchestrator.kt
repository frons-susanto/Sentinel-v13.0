package com.example.mt5aiagent

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * V12.0 FINAL — Hybrid Orchestrator
 * =================================================
 * ✅ PATCH A: userDirectives = List<TrainingExample> (bukan List<StrategyConfig>)
 * ✅ Hardening: hitung win via outcome == "WIN" (tanpa bergantung method isWin())
 * ✅ Kompatibel: MainActivity v4.1, MasterDao v2, AdaptiveWeightEngine,
 *    GuardianSafetyEngine, VotingEngine, MarketRegime/EmotionDetector
 */
class HybridOrchestrator(
    private val context: Context,
    private val db: AppDatabase,
    private val onLog: (String) -> Unit
) {

    data class FinalDecision(
        val decision: String,
        val reasoning: String,
        val shouldTrade: Boolean,
        val slPoints: Int,
        val tpPoints: Int,
        val lotSize: String,
        val regime: MarketRegimeDetector.Regime,
        val emotion: MarketEmotionDetector.Emotion,
        val emotionIntensity: Float,
        val emotionMultiplier: Float,
        val consensusScore: Float,
        val votingDetail: String,
        val winningStrategyName: String,
        val modelUsed: String,
        val latencyMs: Long,
        val retried: Boolean,
        val circuitBroken: Boolean,
        val groqConfidence: Float
    )

    private val priceBuffer = ArrayDeque<Double>()
    @Volatile private var currentRegime: MarketRegimeDetector.Regime = MarketRegimeDetector.Regime.UNKNOWN
    @Volatile private var currentEmotion: MarketEmotionDetector.Emotion = MarketEmotionDetector.Emotion.NEUTRAL
    @Volatile private var votingCircuitTripped: Boolean = false
    @Volatile private var votingCircuitTripTime: Long = 0L

    fun onPriceUpdate(price: Double) {
        synchronized(priceBuffer) {
            priceBuffer.addLast(price)
            while (priceBuffer.size > 20) priceBuffer.removeFirst()
        }
    }

    suspend fun decide(
        strategies: List<StrategyConfig>,
        marketContext: String,
        adxH1: Double?,
        accountEquity: Double,
        openTradesCount: Int,
        avgLotSize: Double,
        snapshots: Map<String, IndicatorReader.Snapshot>
    ): FinalDecision? = withContext(Dispatchers.IO) {
        try {
            val h1 = snapshots["H1"]
            val rsiH1 = h1?.rsi ?: 50.0

            currentRegime = MarketRegimeDetector.detect(adxH1, rsiH1)
            onLog("🌊 Regime: ${MarketRegimeDetector.formatForPrompt(currentRegime)}")

            val pList = synchronized(priceBuffer) { priceBuffer.toList() }
            val emotionResult = try {
                MarketEmotionDetector.detect(snapshots, pList, pList.lastOrNull() ?: 0.0)
            } catch (_: Exception) {
                MarketEmotionDetector.Result(
                    MarketEmotionDetector.Emotion.NEUTRAL, 0f, 0.5f,
                    "Default", "Normal", 1f
                )
            }
            currentEmotion = emotionResult.emotion
            onLog("🎭 Emotion: ${emotionResult.emotion.name} (${(emotionResult.intensity * 100).toInt()}%)")

            val groqResult = try {
                GroqEngine.analyzeMultiTimeframe(
                    context = context, marketContext = marketContext,
                    imageBase64List = emptyList(), timeframes = "M5,M15,H1",
                    strategyPrompt = strategies.firstOrNull()?.customPrompt ?: "",
                    lotMode = "MT5", newsData = "",
                    accountEquity = accountEquity.toString()
                )
            } catch (e: Exception) {
                GroqAnalysisResult(decision = "WAIT", reasoning = "Groq error: ${e.message}", isRisky = true, confidence = 0f)
            }

            val guardian = try {
                GuardianSafetyEngine.validateAction(
                    context = context, requestedAction = groqResult.decision,
                    currentPrice = pList.lastOrNull() ?: 0.0,
                    trapEvents = EventBus.getRecentEvents(5 * 60_000L).filter { it.type.startsWith("TRAP_") },
                    newsData = "", openTradesCount = openTradesCount,
                    equity = accountEquity,
                    // ✅ PATCH A (fix 95:38): validateAction meminta List<TrainingExample>,
                    //    bukan List<StrategyConfig> dari getActiveDirectives().
                    userDirectives = db.masterDao().getAllTrainingExamples().filter { it.isActive },
                    currentRegime = currentRegime.name, currentRsiH1 = rsiH1
                )
            } catch (_: Exception) {
                GuardianSafetyEngine.SafetyResult(false, "OK", "NONE")
            }

            if (guardian.isBlocked) {
                onLog("🛡️ Guardian: ${guardian.reason}")
                return@withContext FinalDecision(
                    decision = "WAIT", reasoning = guardian.reason, shouldTrade = false,
                    slPoints = 0, tpPoints = 0, lotSize = "MT5",
                    regime = currentRegime, emotion = currentEmotion,
                    emotionIntensity = emotionResult.intensity,
                    emotionMultiplier = emotionResult.tradingMultiplier,
                    consensusScore = 0f, votingDetail = "GUARDIAN_BLOCK",
                    winningStrategyName = "", modelUsed = groqResult.modelUsed,
                    latencyMs = groqResult.latencyMs, retried = groqResult.retried,
                    circuitBroken = groqResult.circuitBroken, groqConfidence = groqResult.confidence
                )
            }

            val voteResult = try {
                VotingEngine.vote(strategies, groqResult.decision, groqResult.confidence, currentRegime, currentEmotion)
            } catch (_: Exception) {
                VotingEngine.VoteResult(groqResult.decision, groqResult.confidence, "Default", "")
            }

            val allowed = try {
                MarketEmotionDetector.isDecisionAllowed(emotionResult, voteResult.decision)
            } catch (_: Exception) { Pair(true, "OK") }

            if (!allowed.first) {
                onLog("🎭 Emotion block: ${allowed.second}")
                return@withContext FinalDecision(
                    decision = "WAIT", reasoning = allowed.second, shouldTrade = false,
                    slPoints = 0, tpPoints = 0, lotSize = "MT5",
                    regime = currentRegime, emotion = currentEmotion,
                    emotionIntensity = emotionResult.intensity,
                    emotionMultiplier = emotionResult.tradingMultiplier,
                    consensusScore = voteResult.consensusScore,
                    votingDetail = voteResult.votingDetail,
                    winningStrategyName = voteResult.winningStrategyName,
                    modelUsed = groqResult.modelUsed,
                    latencyMs = groqResult.latencyMs, retried = groqResult.retried,
                    circuitBroken = groqResult.circuitBroken, groqConfidence = groqResult.confidence
                )
            }

            val shouldTrade = voteResult.decision != "WAIT" &&
                              groqResult.slPoints > 0 &&
                              groqResult.tpPoints >= groqResult.slPoints * 2

            return@withContext FinalDecision(
                decision = voteResult.decision, reasoning = groqResult.reasoning,
                shouldTrade = shouldTrade,
                slPoints = groqResult.slPoints.coerceIn(0, 5000),
                tpPoints = groqResult.tpPoints.coerceIn(0, 10000),
                lotSize = avgLotSize.toString(), regime = currentRegime, emotion = currentEmotion,
                emotionIntensity = emotionResult.intensity,
                emotionMultiplier = emotionResult.tradingMultiplier.coerceIn(0f, 1f),
                consensusScore = voteResult.consensusScore, votingDetail = voteResult.votingDetail,
                winningStrategyName = voteResult.winningStrategyName, modelUsed = groqResult.modelUsed,
                latencyMs = groqResult.latencyMs, retried = groqResult.retried,
                circuitBroken = groqResult.circuitBroken, groqConfidence = groqResult.confidence
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onLog("⚠️ Hybrid error: ${e.message}")
            return@withContext null
        }
    }

    suspend fun runAdaptation(strategies: List<StrategyConfig>, trades: List<TradeMemory>) = withContext(Dispatchers.IO) {
        try {
            if (trades.size < 20) return@withContext
            val strategiesWithStats = strategies.filter { it.enabled }.map { strategy ->
                val strategyTrades = trades.filter { it.strategyName == strategy.strategyName && it.outcome != null }
                // ✅ Hardening: tidak bergantung pada method isWin() di entity
                val wins = strategyTrades.count { it.outcome == "WIN" }
                val total = strategyTrades.size
                val wr = if (total > 0) wins.toFloat() / total else 0.5f
                strategy to wr
            }
            for ((strategy, wr) in strategiesWithStats) {
                val targetWeight = if (wr > 0.55f) strategy.currentWeight * 1.1f
                                   else if (wr < 0.4f) strategy.currentWeight * 0.9f
                                   else strategy.currentWeight
                val newWeight = targetWeight.coerceIn(0.05f, 0.8f)
                if (Math.abs(newWeight - strategy.currentWeight) > 0.02f) {
                    db.masterDao().updateStrategy(strategy.copy(currentWeight = newWeight))
                    onLog("⚖️ ${strategy.strategyName}: WR ${(wr * 100).toInt()}% → Weight ${(newWeight * 100).toInt()}%")
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { onLog("⚠️ Adaptation error: ${e.message}") }
    }

    suspend fun approveAndApply(update: AdaptiveWeightEngine.WeightUpdate) {
        try {
            val strategies = db.masterDao().getAllStrategies()
            val target = strategies.find { it.id == update.strategyId }
            if (target != null) {
                db.masterDao().updateStrategy(target.copy(currentWeight = update.newWeight))
                onLog("✅ Applied: ${target.strategyName} weight → ${(update.newWeight * 100).toInt()}%")
            }
        } catch (e: Exception) {
            onLog("⚠️ Apply error: ${e.message}")
        }
    }

    fun getVotingCircuitStatus(): String {
        if (votingCircuitTripped) {
            val remaining = (votingCircuitTripTime + 5 * 60_000L - System.currentTimeMillis()) / 60_000L
            if (remaining > 0) return "🔴 TRIPPED (${remaining}m)"
            votingCircuitTripped = false
        }
        return "🟢 HEALTHY"
    }

    fun resetVotingCircuit() {
        votingCircuitTripped = false
        votingCircuitTripTime = 0L
        onLog("🔄 Voting circuit reset")
    }
}
