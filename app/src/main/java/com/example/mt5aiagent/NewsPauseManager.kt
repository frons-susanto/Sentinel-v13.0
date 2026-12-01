package com.example.mt5aiagent

import android.content.Context

class NewsPauseManager(private val context: Context) {
    data class PauseState(
        val isPaused: Boolean,
        val reason: String,
        val resumeAt: Long? = null,
        val nextEventTitle: String? = null,
        val minutesUntilResume: Int = 0
    )

    @Volatile private var cachedEvents: List<EconomicNewsFetcher.NewsEvent> = emptyList()
    @Volatile private var lastFetchTime: Long = 0L
    private val prefs = context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)
    private val cacheDurationMs = 4 * 60 * 60 * 1000L

    private fun isEnabled(): Boolean = prefs.getBoolean("NEWS_PAUSE_ENABLED", true)
    private fun getPauseBeforeMin(): Int = prefs.getInt("NEWS_PAUSE_BEFORE_MIN", 15).coerceIn(0, 60)
    private fun getPauseAfterMin(): Int = prefs.getInt("NEWS_PAUSE_AFTER_MIN", 15).coerceIn(0, 60)
    private fun getMinImpact(): String = prefs.getString("NEWS_PAUSE_MIN_IMPACT", "High") ?: "High"
    private fun getCurrencies(): Set<String> = (
        prefs.getString("NEWS_PAUSE_CURRENCIES", "USD,EUR,GBP") ?: "USD,EUR,GBP"
    ).split(",").map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toSet()

    private fun relevantImpacts(): Set<String> = when (getMinImpact()) {
        "High" -> setOf("High")
        "Medium" -> setOf("High", "Medium")
        else -> setOf("High", "Medium", "Low")
    }

    suspend fun refreshIfNeeded(force: Boolean = false) {
        if (!isEnabled()) return
        val now = System.currentTimeMillis()
        if (!force && now - lastFetchTime < cacheDurationMs && cachedEvents.isNotEmpty()) return
        try {
            val events = EconomicNewsFetcher.getUpcomingEvents()
            if (events.isNotEmpty() || force) {
                cachedEvents = events
                lastFetchTime = now
            }
        } catch (_: Exception) { }
    }

    fun isCurrentlyPaused(): PauseState {
        if (!isEnabled() || cachedEvents.isEmpty()) return PauseState(false, "disabled/no cache")
        val now = System.currentTimeMillis()
        val pauseBeforeMs = getPauseBeforeMin() * 60_000L
        val pauseAfterMs = getPauseAfterMin() * 60_000L
        val impacts = relevantImpacts()
        val currencies = getCurrencies()

        for (event in cachedEvents) {
            if (event.impact !in impacts || event.country.uppercase() !in currencies) continue
            val eventTime = event.timeMillis ?: continue
            val pauseStart = eventTime - pauseBeforeMs
            val pauseEnd = eventTime + pauseAfterMs
            if (now in pauseStart..pauseEnd) {
                return PauseState(
                    true,
                    "${event.title} (${event.country} ${event.impact})",
                    pauseEnd,
                    event.title,
                    ((pauseEnd - now) / 60_000).toInt()
                )
            }
        }
        return PauseState(false, "OK")
    }

    fun getEventCount(): Int = cachedEvents.size
}
