package com.example.mt5aiagent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class PrecisionEntryEngine(
    private val service: MT5AccessibilityService,
    private val onLog: (String) -> Unit,
    private val onTargetReached: () -> Unit
) {
    private var job: Job? = null
    @Volatile private var running = false
    @Volatile private var targetPrice: Double? = null
    @Volatile private var direction: String = "any"
    private var idlePollMs: Long = 10_000L
    private var armedPollMs: Long = 3_000L
    private var fastPollMs: Long = 500L

    fun configureStatePolling(idleMs: Long, armedMs: Long, fastMs: Long) {
        idlePollMs = idleMs.coerceAtLeast(250L)
        armedPollMs = armedMs.coerceAtLeast(250L)
        fastPollMs = fastMs.coerceAtLeast(200L)
    }

    fun setTarget(price: Double, dir: String) {
        targetPrice = price
        direction = dir.lowercase()
    }

    fun clearTarget() {
        targetPrice = null
        direction = "any"
    }

    fun start(scope: CoroutineScope) {
        if (running) return
        running = true
        job = scope.launch(Dispatchers.IO) {
            try {
                while (running && isActive) {
                    val currentTarget = targetPrice
                    if (currentTarget == null) {
                        delay(idlePollMs)
                        continue
                    }

                    try {
                        val (bid, ask) = service.getQuickPrice()
                        val price = ask ?: bid
                        if (price != null && price > 0.0) {
                            val hit = when (direction) {
                                "up" -> price >= currentTarget
                                "down" -> price <= currentTarget
                                else -> kotlin.math.abs(price - currentTarget) <= 0.05
                            }
                            if (hit) {
                                onLog("Precision target $currentTarget tercapai @ $price")
                                clearTarget()
                                onTargetReached()
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        onLog("PrecisionEntryEngine: ${e.message}")
                    }

                    delay(fastPollMs)
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                running = false
            }
        }
    }

    fun stop() {
        running = false
        clearTarget()
        job?.cancel()
        job = null
    }
}
