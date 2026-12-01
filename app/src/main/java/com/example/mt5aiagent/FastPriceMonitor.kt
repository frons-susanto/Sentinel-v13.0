package com.example.mt5aiagent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

class FastPriceMonitor(
    private val service: MT5AccessibilityService,
    private val onPriceTick: (Double?, Double?) -> Unit,
    private val onTriggerFired: (String, String) -> Unit,
    private val pollIntervalMs: Long = 1000L
) {
    private var job: Job? = null
    @Volatile private var running = false
    @Volatile private var lastReferencePrice: Double? = null
    @Volatile private var lastTriggerFiredMs: Long = 0L
    @Volatile private var currentTriggerSet: Any? = null

    fun updateTriggerSet(newSet: Any?) {
        currentTriggerSet = newSet
    }

    fun markAnalysisComplete(price: Double?) {
        if (price != null && price > 0.0) {
            lastReferencePrice = price
        }
    }

    private fun extractTriggersList(triggerSetObj: Any?): List<Any> {
        if (triggerSetObj == null) return emptyList()
        return try {
            val prop = triggerSetObj.javaClass.kotlin.members.firstOrNull { it.name == "triggers" }
            val raw = prop?.call(triggerSetObj)
            when (raw) {
                is Iterable<*> -> raw.filterNotNull()
                is Array<*> -> raw.filterNotNull()
                else -> emptyList()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun readStringField(obj: Any, vararg names: String): String {
        for (name in names) {
            try {
                val member = obj.javaClass.kotlin.members.firstOrNull { it.name == name }
                val valObj = member?.call(obj)
                if (valObj != null) {
                    val str = valObj.toString().trim()
                    if (str.isNotEmpty()) return str
                }
            } catch (_: Exception) {
            }
        }
        return ""
    }

    private fun readDoubleField(obj: Any, defaultVal: Double, vararg names: String): Double {
        for (name in names) {
            try {
                val member = obj.javaClass.kotlin.members.firstOrNull { it.name == name }
                val valObj = member?.call(obj)
                when (valObj) {
                    is Number -> return valObj.toDouble()
                    is String -> valObj.toDoubleOrNull()?.let { return it }
                }
            } catch (_: Exception) {
            }
        }
        return defaultVal
    }

    private fun readIntField(obj: Any, defaultVal: Int, vararg names: String): Int {
        for (name in names) {
            try {
                val member = obj.javaClass.kotlin.members.firstOrNull { it.name == name }
                val valObj = member?.call(obj)
                when (valObj) {
                    is Number -> return valObj.toInt()
                    is String -> valObj.toIntOrNull()?.let { return it }
                }
            } catch (_: Exception) {
            }
        }
        return defaultVal
    }

    fun start(scope: CoroutineScope) {
        if (running) return
        running = true
        job = scope.launch(Dispatchers.IO) {
            try {
                while (running && isActive) {
                    try {
                        val (bid, ask) = service.getQuickPrice()
                        val current = ask ?: bid
                        onPriceTick(bid, ask)

                        if (current != null && current > 0.0) {
                            val ref = lastReferencePrice ?: current.also { lastReferencePrice = it }
                            val movePoints = abs(current - ref) / 0.01
                            val now = System.currentTimeMillis()

                            val triggers = extractTriggersList(currentTriggerSet)
                            val priceMoveTrigger = triggers.firstOrNull { item ->
                                val t = readStringField(item, "type", "triggerType", "kind", "name")
                                t.equals("price_move", ignoreCase = true) || t.contains("price", ignoreCase = true)
                            }

                            val thresholdPoints = if (priceMoveTrigger != null) {
                                readDoubleField(priceMoveTrigger, 150.0, "thresholdPoints", "points", "threshold", "minPoints")
                            } else {
                                150.0
                            }

                            val minIntervalSecs = if (priceMoveTrigger != null) {
                                readIntField(priceMoveTrigger, 45, "minIntervalSecs", "intervalSecs", "cooldownSecs", "minSecs")
                            } else {
                                45
                            }

                            val minIntervalMs = minIntervalSecs.coerceAtLeast(1) * 1000L

                            if (movePoints >= thresholdPoints && (now - lastTriggerFiredMs) >= minIntervalMs) {
                                lastTriggerFiredMs = now
                                lastReferencePrice = current
                                onTriggerFired(
                                    "Harga bergerak ${movePoints.toInt()} pts ($ref -> $current)",
                                    "PRICE_MOVE"
                                )
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                    delay(pollIntervalMs)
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
        job?.cancel()
        job = null
    }
}
