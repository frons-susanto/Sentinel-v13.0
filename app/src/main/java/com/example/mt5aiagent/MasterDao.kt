package com.example.mt5aiagent

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

@Dao
interface MasterDao {

    // ═══ STRATEGY CONFIG & ADAPTIVE WEIGHT ═══
    @Query("SELECT * FROM strategy_configs")
    suspend fun getAllStrategies(): List<StrategyConfig>

    @Query("SELECT * FROM training_examples WHERE isActive = 1")
    suspend fun getActiveDirectives(): List<TrainingExample>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStrategy(strategy: StrategyConfig)

    @Update
    suspend fun updateStrategy(strategy: StrategyConfig)

    @Query("UPDATE strategy_configs SET currentWeight = :newWeight WHERE id = :strategyId")
    suspend fun updateStrategyWeight(strategyId: Int, newWeight: Float)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWeightHistory(history: WeightHistory)

    // ═══ TRADE MEMORY (TABEL V2) ═══
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTradeMemory(trade: TradeMemory): Long

    @Query("SELECT * FROM trade_memory_v2 WHERE closedAt IS NULL ORDER BY timestamp ASC")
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

    // ═══ MANUAL TRADE OBSERVATIONS ═══
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertManualObservation(obs: ManualTradeObservation): Long

    // FIX: ORDER BY wajib — MainActivity memakai .lastOrNull() untuk observasi terbaru
    @Query("SELECT * FROM manual_trade_observations WHERE outcome IS NULL ORDER BY timestamp ASC")
    suspend fun getOpenManualObservations(): List<ManualTradeObservation>

    @Query("SELECT * FROM manual_trade_observations WHERE outcome IS NOT NULL ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getClosedManualObservations(limit: Int): List<ManualTradeObservation>

    @Query("SELECT * FROM manual_trade_observations ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getAllManualObservations(limit: Int): List<ManualTradeObservation>

    @Query("SELECT * FROM manual_trade_observations WHERE id = :id")
    suspend fun getManualObservationById(id: Long): ManualTradeObservation?

    @Query("UPDATE manual_trade_observations SET notes = :notes WHERE id = :id")
    suspend fun updateManualObservationNotes(id: Long, notes: String)

    @Query("SELECT COUNT(*) FROM manual_trade_observations WHERE outcome IS NOT NULL")
    suspend fun getClosedManualObservationCount(): Int

    @Query("UPDATE manual_trade_observations SET outcome = :outcome, pnlPoints = :pnl, closePrice = :closePrice, closeTime = :closeTime, durationMinutes = :duration WHERE id = :id")
    suspend fun updateManualObservationOutcome(id: Long, outcome: String, pnl: Int, closePrice: Double, closeTime: Long, duration: Int)

    @Query("DELETE FROM manual_trade_observations WHERE closeTime < :cutoffTimestamp")
    suspend fun deleteOldManualObservations(cutoffTimestamp: Long): Int

    // ═══ TRAINING DATA & RULES ═══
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

    @Query("SELECT * FROM training_examples WHERE isActive = 1 AND (description LIKE '%' || :pattern || '%' OR title LIKE '%' || :pattern || '%') LIMIT 50")
    suspend fun findRelevantExamples(pattern: String): List<TrainingExample>

    @Query("SELECT * FROM behavioral_rules WHERE enabled = 1")
    suspend fun getActiveBehavioralRules(): List<BehavioralRule>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBehavioralRule(rule: BehavioralRule)

    @Query("DELETE FROM behavioral_rules WHERE enabled = 0")
    suspend fun clearInactiveBehavioralRules(): Int

    // ═══ BROKER & SYMBOL CONFIG ═══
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

    // ═══ ANALYTICS ═══
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAnalyticsSnapshot(snapshot: AnalyticsSnapshot)
}
