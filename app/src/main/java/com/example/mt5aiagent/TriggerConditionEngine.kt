package com.example.mt5aiagent

import org.json.JSONObject

object TriggerConditionEngine {
    sealed class Trigger {
        data class PriceMove(val thresholdPoints: Double, val minIntervalSecs: Long) : Trigger()
        data class TimeFallback(val intervalSecs: Long) : Trigger()
    }
    data class TriggerSet(val triggers: List<Trigger>, val recommendedPollMs: Int)
    data class TriggerResult(val triggered: Boolean, val reason: String, val triggerType: String)

    fun parse(json: String): TriggerSet {
        val list = mutableListOf<Trigger>()
        var poll = 2000
        try {
            val root = JSONObject(json)
            poll = root.optInt("recommendedPollMs", 2000)
            val arr = root.optJSONArray("triggers") ?: return TriggerSet(listOf(Trigger.TimeFallback(60)), poll)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                when (obj.optString("type")) {
                    "price_move" -> list.add(Trigger.PriceMove(obj.optDouble("thresholdPoints", 100.0), obj.optLong("minIntervalSecs", 60)))
                    "time_fallback" -> list.add(Trigger.TimeFallback(obj.optLong("intervalSecs", 60)))
                }
            }
        } catch (_: Exception) { list.add(Trigger.TimeFallback(60)) }
        return TriggerSet(list, poll)
    }

    fun evaluate(
        set: TriggerSet, currentPrice: Double, lastAnalyzedPrice: Double?,
        lastPollPrice: Double?, lastAnalysisTime: Long, lastTriggerTimes: MutableMap<String, Long>
    ): TriggerResult {
        val now = System.currentTimeMillis()
        for (trigger in set.triggers) {
            when (trigger) {
                is Trigger.PriceMove -> {
                    if (lastPollPrice != null) {
                        val diff = Math.abs(currentPrice - lastPollPrice) / 0.01
                        if (diff >= trigger.thresholdPoints) {
                            val lastTrig = lastTriggerTimes["price_move"] ?: 0L
                            if (now - lastTrig > trigger.minIntervalSecs * 1000L) {
                                lastTriggerTimes["price_move"] = now
                                return TriggerResult(true, "Harga bergerak ${diff.toInt()}pts", "PRICE_MOVE")
                            }
                        }
                    }
                }
                is Trigger.TimeFallback -> {
                    if (now - lastAnalysisTime >= trigger.intervalSecs * 1000L) {
                        return TriggerResult(true, "Time fallback (${trigger.intervalSecs}s)", "TIME_FALLBACK")
                    }
                }
            }
        }
        return TriggerResult(false, "", "")
    }
}
