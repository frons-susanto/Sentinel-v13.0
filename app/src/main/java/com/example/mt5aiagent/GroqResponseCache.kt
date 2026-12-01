package com.example.mt5aiagent

import java.util.Locale

object GroqResponseCache {
    private const val TTL_MS = 5 * 60_000L
    private const val MAX_ENTRIES = 20
    private data class Entry(val result: GroqAnalysisResult, val timestamp: Long)
    private val cache = mutableMapOf<String, Entry>()
    private val lock = Any()

    fun get(key: String): GroqAnalysisResult? {
        synchronized(lock) {
            val entry = cache[key] ?: return null
            if (System.currentTimeMillis() - entry.timestamp > TTL_MS) { cache.remove(key); return null }
            return entry.result
        }
    }

    fun put(key: String, result: GroqAnalysisResult) {
        if (result.decision == "WAIT") return
        synchronized(lock) {
            if (cache.size >= MAX_ENTRIES) { val oldest = cache.minByOrNull { it.value.timestamp }?.key; if (oldest != null) cache.remove(oldest) }
            cache[key] = Entry(result, System.currentTimeMillis())
        }
    }

    fun buildKey(snapshots: Map<String, IndicatorReader.Snapshot>, regime: String, emotion: String): String {
        val h1 = snapshots["H1"]; val m15 = snapshots["M15"]
        val rsiBucket = ((h1?.rsi ?: 50.0).toInt() / 5) * 5
        val stochBucket = ((m15?.stochK ?: 50.0).toInt() / 10) * 10
        val adxBucket = ((h1?.adx ?: 20.0).toInt() / 10) * 10
        return String.format(Locale.US, "r%d_s%d_a%d_%s_%s", rsiBucket, stochBucket, adxBucket, regime, emotion)
    }
    fun clear() { synchronized(lock) { cache.clear() } }
}