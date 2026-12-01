package com.example.mt5aiagent

object OcrHealthMonitor {
    private data class HealthState(
        var consecutiveFailures: Int = 0,
        var lastAlertTime: Long = 0L,
        var totalSuccesses: Long = 0L,
        var totalFailures: Long = 0L
    )

    private const val FAILURE_THRESHOLD = 5
    private const val COOLDOWN_MS = 30 * 60 * 1000L
    private const val MAX_FAILURES = 100

    private val stateMap = mutableMapOf<String, HealthState>()
    @Volatile private var failingCallback: ((String) -> Unit)? = null

    fun registerFailingCallback(callback: (String) -> Unit) {
        failingCallback = callback
    }

    fun recordSuccess(key: String) {
        if (key.isBlank()) return
        val normalizedKey = key.uppercase()
        synchronized(stateMap) {
            val state = stateMap.getOrPut(normalizedKey) { HealthState() }
            state.consecutiveFailures = 0
            state.totalSuccesses++
        }
    }

    fun recordFailure(key: String) {
        if (key.isBlank()) return
        val normalizedKey = key.uppercase()
        var shouldAlert = false
        var cb: ((String) -> Unit)? = null

        synchronized(stateMap) {
            val state = stateMap.getOrPut(normalizedKey) { HealthState() }
            val now = System.currentTimeMillis()
            state.consecutiveFailures = (state.consecutiveFailures + 1).coerceAtMost(MAX_FAILURES)
            state.totalFailures++

            if (state.consecutiveFailures >= FAILURE_THRESHOLD && now - state.lastAlertTime > COOLDOWN_MS) {
                state.lastAlertTime = now
                shouldAlert = true
            }
            cb = failingCallback
        }

        // ✅ FIX UTAMA: snapshot ke val lokal → smart cast valid
        // (cb adalah var yang di-capture closure yang mengubahnya → tidak bisa di-smart-cast)
        val callback = cb
        if (shouldAlert && callback != null) {
            try { callback.invoke(normalizedKey) } catch (_: Exception) { }
        }
    }

    fun getStatus(key: String): String {
        if (key.isBlank()) return "invalid"
        synchronized(stateMap) {
            val state = stateMap[key.uppercase()] ?: return "no data"
            return "${state.consecutiveFailures}/$FAILURE_THRESHOLD fail | ${state.totalSuccesses}W/${state.totalFailures}L"
        }
    }

    fun isHealthy(key: String): Boolean {
        if (key.isBlank()) return true
        synchronized(stateMap) {
            val state = stateMap[key.uppercase()] ?: return true
            return state.consecutiveFailures < FAILURE_THRESHOLD
        }
    }

    fun reset() {
        synchronized(stateMap) {
            stateMap.clear()
            failingCallback = null
        }
    }
}
