package com.example.mt5aiagent

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        StrategyConfig::class,
        TradeMemory::class,
        WeightHistory::class,
        TrainingExample::class,
        BehavioralRule::class,
        BrokerConfig::class,
        SymbolConfig::class,
        ManualTradeObservation::class,
        AnalyticsSnapshot::class
    ],
    version = 5, // 🔥 VERSI 5: Wajib naik karena penambahan kolom di beberapa Entity
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    
    abstract fun masterDao(): MasterDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "sentinel_x_database"
                )
                // 🔥 Mencegah crash saat skema database berubah (Destructive Migration)
                .fallbackToDestructiveMigration() 
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
