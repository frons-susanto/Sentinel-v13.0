package com.example.mt5aiagent

object AutoHedgeEngine {
    @Volatile private var hedgeActive = false
    @Volatile private var lastHedgeTime = 0L

    fun isActive(): Boolean = hedgeActive
    fun activate() {
        hedgeActive = true
        lastHedgeTime = System.currentTimeMillis()
    }
    fun deactivate() { hedgeActive = false }

    fun reset() {
        hedgeActive = false
        lastHedgeTime = 0L
    }

    fun getLastHedgeTime(): Long = lastHedgeTime
}
