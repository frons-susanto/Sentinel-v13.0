package com.example.mt5aiagent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object CandleCache {
    private data class Entry(val candles: List<Candle>, val fetchedAt: Long)
    private val cache = mutableMapOf<String, Entry>()
    private const val TTL_MS = 15 * 60 * 1000L
    data class Result(val candles: List<Candle>, val fromCache: Boolean, val error: String? = null)

    suspend fun get(context: Context, symbol: String = "XAU/USD", interval: String = "15min", count: Int = 20, forceRefresh: Boolean = false): Result = withContext(Dispatchers.IO) {
        val key = "$symbol|$interval|$count"
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            val cached = cache[key]
            if (cached != null && now - cached.fetchedAt < TTL_MS) return@withContext Result(cached.candles, fromCache = true)
        }
        val fetch = HistoricalDataLoader.fetch(context, symbol, interval, count)
        if (fetch.error != null || fetch.candles.isEmpty()) {
            val stale = cache[key]
            if (stale != null) return@withContext Result(stale.candles, fromCache = true, error = fetch.error)
            return@withContext Result(emptyList(), fromCache = false, error = fetch.error)
        }
        cache[key] = Entry(fetch.candles, now)
        return@withContext Result(fetch.candles, fromCache = false)
    }
    fun invalidate() { cache.clear() }
}
