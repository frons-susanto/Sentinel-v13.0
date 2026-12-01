package com.example.mt5aiagent

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

@Dao
interface MasterDao {

    // ═══════════════════════════════════════════════════════════
    // STRATEGY CONFIG & ADAPTIVE WEIGHT
    // Dipakai: MainActivity, HybridOrchestrator, AdaptiveWeightEngine,
    //          StrategyEditorDialog, TuningDialog, BacktestDialog
    // ═══════════════════════════════════════════════════════════
    @Query("SELECT * FROM strategy_configs")
    suspend fun getAllStrategies(): List<StrategyConfig>

    @Query("SELECT * FROM strategy_configs WHERE enabled = 1")
    suspend fun getActiveDirectives(): List<StrategyConfig>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStrategy(strategy: StrategyConfig)

    @Update
    suspend fun updateStrategy(strategy: StrategyConfig)

    @Query("UPDATE strategy_configs SET currentWeight = :newWeight WHERE id = :strategyId")
    suspend fun updateStrategyWeight(strategyId: Int, newWeight: Float)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWeightHistory(history: WeightHistory)

    // ═══════════════════════════════════════════════════════════
    // TRADE MEMORY (trade_memory_v2)
    // Dipakai: MainActivity, TradeOutcomeTracker, TrailingStopTracker,
    //          EntryQualityTracker, AnalyticsDashboardDialog, ReportExporter
    // ═══════════════════════════════════════════════════════════
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTradeMemory(trade: TradeMemory): Long

    @Query("SELECT * FROM trade_memory_v2 WHERE closedAt IS NULL")
    suspend fun getUnclosedTrades(): List<TradeMemory>

    @Query("SELECT * FROM trade_memory_v2 WHERE closedAt IS NOT NULL ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getClosedTrades(limit: Int): List<TradeMemory>

    @Query("UPDATE trade_memory_v2 SET outcome = :outcome, pnlPoints = :pnl, closedAt = :closeTime WHERE id = :id")
    suspend fun updateTradeOutcome(id: Long, outcome: String, pnl: Int, closeTime: Long)

    @Query("UPDATE trade_memory_v2 SET quality = :quality WHERE id = :id")
    suspend fun updateTradeQuality(id: Long, quality: String)

    @Query("UPDATE trade_memory_v2 SET notes = :notes WHERE id = :id")
    suspend fun updateTradeMemory(id: Long, notes: String)

    @Query("DELETE FROM trade_memory_v2 WHERE closedAt < :cutoffTimestamp")
    suspend fun deleteOldClosedTrades(cutoffTimestamp: Long): Int

    // ═══════════════════════════════════════════════════════════
    // MANUAL TRADE OBSERVATIONS
    // Dipakai: ManualTradeMonitor, ManualTradeDashboardDialog,
    //          MainActivity, ReportExporter, BehavioralPatternDeriver
    // ═══════════════════════════════════════════════════════════
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertManualObservation(obs: ManualTradeObservation): Long

    @Query("SELECT * FROM manual_trade_observations WHERE outcome IS NULL")
    suspend fun getOpenManualObservations(): List<ManualTradeObservation>

    @Query("SELECT * FROM manual_trade_observations WHERE outcome IS NOT NULL ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getClosedManualObservations(limit: Int): List<ManualTradeObservation>

    @Query("SELECT * FROM manual_trade_observations WHERE id = :id")
    suspend fun getManualObservationById(id: Long): ManualTradeObservation?

    @Query("UPDATE manual_trade_observations SET notes = :notes WHERE id = :id")
    suspend fun updateManualObservationNotes(id: Long, notes: String)

    @Query("SELECT COUNT(*) FROM manual_trade_observations WHERE outcome IS NOT NULL")
    suspend fun getClosedManualObservationCount(): Int

    @Query("UPDATE manual_trade_observations SET outcome = :outcome, pnlPoints = :pnl, closePrice = :closePrice, closeTime = :closeTime, durationMinutes = :duration WHERE id = :id")
    suspend fun updateManualObservationOutcome(id: Long, outcome: String, pnl: Int, closePrice: Double, closeTime: Long, duration: Int)

    // ═══════════════════════════════════════════════════════════
    // TRAINING DATA & RULES
    // Dipakai: TrainingDataManager, MainActivity, GuardianSafetyEngine (via list),
    //          HybridOrchestrator, ManualTradeMonitor, AnalyticsDashboardDialog,
    //          BehavioralPatternDeriver, ReportExporter, TrainingDataDialog
    // ═══════════════════════════════════════════════════════════
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTrainingExample(example: TrainingExample)

    @Query("SELECT * FROM training_examples")
    suspend fun getAllTrainingExamples(): List<TrainingExample>

    @Query("SELECT COUNT(*) FROM training_examples WHERE isActive = 1")
    suspend fun getActiveTrainingCount(): Int

    @Query("UPDATE training_examples SET timesUsedInTrades = timesUsedInTrades + 1 WHERE id = :id")
    suspend fun incrementReferenceCount(id: Long)

    @Query("UPDATE training_examples SET timesUsedInTrades = timesUsedInTrades + 1, lastUsedTimestamp = :timestamp WHERE id = :id")
    suspend fun updateExampleStats(id: Long, timestamp: Long)

    // ✅ V2 (ADITIF): catat win/loss + usage + effectivenessRate per example.
    //    Dipanggil TrainingDataManager.recordTradeOutcome() per-id.
    //    Murni @Query — tidak mengubah skema, tidak perlu migrasi.
    //    CASE mencegah division-by-zero; RHS memakai nilai kolom pra-update (SQLite).
    @Query("UPDATE training_examples SET winCount = winCount + :winDelta, lossCount = lossCount + :lossDelta, timesUsedInTrades = timesUsedInTrades + 1, lastUsedTimestamp = :timestamp, effectivenessRate = CASE WHEN (winCount + :winDelta + lossCount + :lossDelta) > 0 THEN CAST(winCount + :winDelta AS REAL) / (winCount + :winDelta + lossCount + :lossDelta) ELSE 0 END WHERE id = :id")
    suspend fun recordExampleOutcome(id: Long, winDelta: Int, lossDelta: Int, timestamp: Long)

    @Query("SELECT * FROM training_examples WHERE isActive = 1 AND (description LIKE '%' || :pattern || '%' OR title LIKE '%' || :pattern || '%') LIMIT 50")
    suspend fun findRelevantExamples(pattern: String): List<TrainingExample>

    @Query("SELECT * FROM behavioral_rules WHERE enabled = 1")
    suspend fun getActiveBehavioralRules(): List<BehavioralRule>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBehavioralRule(rule: BehavioralRule)

    @Query("DELETE FROM behavioral_rules WHERE enabled = 0")
    suspend fun clearInactiveBehavioralRules(): Int

    // ═══════════════════════════════════════════════════════════
    // BROKER & SYMBOL CONFIG
    // Dipakai: MainActivity, SymbolManager, ManualTradeMonitor, BrokerPresets flow
    // ═══════════════════════════════════════════════════════════
    @Query("SELECT * FROM brokers")
    suspend fun getAllBrokers(): List<BrokerConfig>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBroker(broker: BrokerConfig)

    @Delete
    suspend fun deleteBroker(broker: BrokerConfig)

    @Query("SELECT * FROM symbol_configs")
    suspend fun getAllSymbols(): List<SymbolConfig>

    @Query("SELECT * FROM symbol_configs WHERE symbolName = :symbolName LIMIT 1")
    suspend fun getSymbolByName(symbolName: String): SymbolConfig?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSymbol(symbol: SymbolConfig)

    @Delete
    suspend fun deleteSymbol(symbol: SymbolConfig)

    @Query("DELETE FROM symbol_configs WHERE symbolName = :symbolName")
    suspend fun deleteSymbolByName(symbolName: String)

    @Query("UPDATE symbol_configs SET isActive = :isActive WHERE symbolName = :symbolName")
    suspend fun updateSymbolActive(symbolName: String, isActive: Boolean)

    // ═══════════════════════════════════════════════════════════
    // ANALYTICS
    // ═══════════════════════════════════════════════════════════
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAnalyticsSnapshot(snapshot: AnalyticsSnapshot)
}
