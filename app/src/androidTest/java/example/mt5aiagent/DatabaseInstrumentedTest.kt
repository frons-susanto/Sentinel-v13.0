package com.example.mt5aiagent

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class DatabaseInstrumentedTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: MasterDao

    @Before
    fun createDb() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // Menggunakan inMemoryDatabaseBuilder agar tidak mengotori database asli HP
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries() // Hanya untuk testing
            .build()
        dao = db.masterDao()
    }

    @After
    @Throws(IOException::class)
    fun closeDb() {
        db.close()
    }

    @Test
    fun writeTradeMemoryAndReadInList() = runBlocking {
        // 1. Buat data dummy
        val trade = TradeMemory(
            timestamp = System.currentTimeMillis(),
            decision = "BUY",
            entryPrice = 4000.0,
            strategyName = "TEST_STRATEGY",
            reasoning = "Unit test trade"
        )

        // 2. Simpan ke database
        val insertedId = dao.insertTradeMemory(trade)
        
        // 3. Ambil data yang belum close
        val openTrades = dao.getUnclosedTrades()
        
        // 4. Verifikasi
        assertNotNull(insertedId)
        assertEquals(1, openTrades.size)
        assertEquals("BUY", openTrades[0].decision)
        assertEquals(4000.0, openTrades[0].entryPrice, 0.001)
    }

    @Test
    fun updateTradeOutcomeAndReadClosed() = runBlocking {
        val trade = TradeMemory(timestamp = System.currentTimeMillis(), decision = "SELL", lotSize = "0.02")
        val id = dao.insertTradeMemory(trade)

        // Update outcome menjadi WIN
        dao.updateTradeOutcome(id, "WIN", 350, "TP_HIT", System.currentTimeMillis())

        val closedTrades = dao.getClosedTrades()
        assertEquals(1, closedTrades.size)
        assertEquals("WIN", closedTrades[0].outcome)
        assertEquals(350, closedTrades[0].pnlPoints)
    }
}