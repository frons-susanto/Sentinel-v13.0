package com.example.mt5aiagent

import java.util.concurrent.CopyOnWriteArrayList

object EventBus {
    data class TradingEvent(
        val type: String,
        val timestamp: Long,
        val priority: Int,
        val details: String,
        val snapshotContext: String = ""
    ) {
        val ageMs: Long get() = System.currentTimeMillis() - timestamp
    }

    data class Stats(
        val totalEvents: Int,
        val highPriority: Int,
        val medPriority: Int,
        val lowPriority: Int
    )

    data class GroqDecision(
        val shouldCall: Boolean,
        val reason: String,
        val newHighCount: Int = 0,
        val newMedCount: Int = 0
    )

    private const val MAX_AGE_MS = 10 * 60 * 1000L
    private const val DEDUP_WINDOW_MS = 60_000L

    private val buffer = CopyOnWriteArrayList<TradingEvent>()
    private val dedupMap = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var lastGroqCallTime = 0L

    fun push(event: TradingEvent): Boolean {
        val now = System.currentTimeMillis()
        // Dedup
        val dedupKey = "${event.type}|${event.details.take(50)}"
        val lastSeen = dedupMap[dedupKey] ?: 0L
        if (now - lastSeen < DEDUP_WINDOW_MS) return false
        dedupMap[dedupKey] = now
        // Cleanup
        buffer.removeAll { now - it.timestamp > MAX_AGE_MS }
        dedupMap.entries.removeAll { now - it.value > MAX_AGE_MS }
        buffer.add(event)
        return true
    }

    fun getRecentEvents(windowMs: Long): List<TradingEvent> {
        val cutoff = System.currentTimeMillis() - windowMs
        return buffer.filter { it.timestamp > cutoff }.sortedByDescending { it.timestamp }
    }

    fun shouldCallGroq(): GroqDecision {
        val now = System.currentTimeMillis()
        val newEvents = buffer.filter { it.timestamp > lastGroqCallTime }
        val high = newEvents.count { it.priority >= 3 }
        val med = newEvents.count { it.priority == 2 }
        val sinceLastCall = now - lastGroqCallTime

        return when {
            high >= 1 -> GroqDecision(true, "HIGH event ($high)", high, med)
            med >= 2 -> GroqDecision(true, "MED event ($med)", high, med)
            sinceLastCall >= 10 * 60_000L -> GroqDecision(true, "Fallback 10min", high, med)
            else -> GroqDecision(false, "No trigger")
        }
    }

    fun markGroqCalled() {
        lastGroqCallTime = System.currentTimeMillis()
    }

    fun clearAll() {
        buffer.clear()
        dedupMap.clear()
        lastGroqCallTime = 0L
    }

    fun getStats(): Stats {
        val now = System.currentTimeMillis()
        val recent = buffer.filter { now - it.timestamp <= MAX_AGE_MS }
        return Stats(
            totalEvents = recent.size,
            highPriority = recent.count { it.priority >= 3 },
            medPriority = recent.count { it.priority == 2 },
            lowPriority = recent.count { it.priority <= 1 }
        )
    }
}
