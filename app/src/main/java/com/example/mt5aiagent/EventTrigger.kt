package com.example.mt5aiagent

import java.util.Locale

object EventTrigger {
    private var lastVolatilitySpike: Long = 0L
    private var lastTrendEvent: Long = 0L
    private var lastPatternPush: Long = 0L

    private const val VOLATILITY_SPIKE_PX = 50f
    private const val STRONG_TREND_RATIO_HIGH = 0.70f
    private const val STRONG_TREND_RATIO_LOW = 0.30f
    private const val STRONG_PATTERN_CONFIDENCE = 0.95f

    private const val PATTERN_COOLDOWN_MS = 30_000L
    private const val VOLATILITY_COOLDOWN_MS = 60_000L
    private const val TREND_COOLDOWN_MS = 60_000L

    fun analyzeAndPush(
        visualReport: Any?,
        patternReport: PatternAggregator.Report?,
        localVision: LocalVisionEngine.VisionReport?,
        currentPrice: Double?
    ): Int {
        var pushed = 0
        val now = System.currentTimeMillis()

        try {
            if (patternReport != null && patternReport.isValid) pushed += pushPatternEvents(patternReport, now)
            if (localVision != null && localVision.error == null) pushed += pushLocalVisionEvents(localVision, now)
            
            val visualEvent = extractEventDetected(visualReport)
            if (!visualEvent.isNullOrBlank()) {
                val accepted = EventBus.push(EventBus.TradingEvent("VISUAL_EVENT", now, 2, visualEvent.take(100), "price=${currentPrice ?: "N/A"}"))
                if (accepted) pushed++
            }
        } catch (_: Exception) { }
        return pushed
    }

    fun reset() {
        lastVolatilitySpike = 0L; lastTrendEvent = 0L; lastPatternPush = 0L
    }

    private fun pushPatternEvents(patternReport: PatternAggregator.Report, now: Long): Int {
        var count = 0
        if (now - lastPatternPush > PATTERN_COOLDOWN_MS) {
            when (patternReport.dominantDirection) {
                "BULLISH" -> {
                    if (EventBus.push(EventBus.TradingEvent("PATTERN_FORMED_BULLISH", now, 2, "Dominant bullish (${patternReport.ruleCount} rule)", ""))) { count++; lastPatternPush = now }
                }
                "BEARISH" -> {
                    if (EventBus.push(EventBus.TradingEvent("PATTERN_FORMED_BEARISH", now, 2, "Dominant bearish (${patternReport.ruleCount} rule)", ""))) { count++; lastPatternPush = now }
                }
            }
        }

        val strongDet = patternReport.detections.firstOrNull { it.confidence >= STRONG_PATTERN_CONFIDENCE && it.direction != "NEUTRAL" }
        if (strongDet != null) {
            if (EventBus.push(EventBus.TradingEvent("PATTERN_STRONG_${strongDet.direction}", now, 3, "${strongDet.name} conf=${(strongDet.confidence * 100).toInt()}%", "src=${strongDet.source}"))) count++
        }
        return count
    }

    private fun pushLocalVisionEvents(localVision: LocalVisionEngine.VisionReport, now: Long): Int {
        var count = 0
        if (localVision.volatilityPx > VOLATILITY_SPIKE_PX && now - lastVolatilitySpike > VOLATILITY_COOLDOWN_MS) {
            if (EventBus.push(EventBus.TradingEvent("VOLATILITY_SPIKE", now, 2, "Vol ${localVision.volatilityPx}px", "${localVision.candleCount} candles"))) { count++; lastVolatilitySpike = now }
        }

        if (!localVision.isCalm && now - lastTrendEvent > TREND_COOLDOWN_MS) {
            if (localVision.bullishRatio > STRONG_TREND_RATIO_HIGH) {
                if (EventBus.push(EventBus.TradingEvent("TREND_STRONG_BULLISH", now, 3, "Bullish ratio ${(localVision.bullishRatio * 100).toInt()}%", ""))) { count++; lastTrendEvent = now }
            } else if (localVision.bullishRatio < STRONG_TREND_RATIO_LOW) {
                if (EventBus.push(EventBus.TradingEvent("TREND_STRONG_BEARISH", now, 3, "Bearish ratio ${((1 - localVision.bullishRatio) * 100).toInt()}%", ""))) { count++; lastTrendEvent = now }
            }
        }
        return count
    }

    private fun extractEventDetected(visualReport: Any?): String? {
        if (visualReport == null) return null
        return try {
            val cls = visualReport.javaClass
            try { return cls.getMethod("getEventDetected").invoke(visualReport)?.toString() } catch (_: NoSuchMethodException) { }
            try { val field = cls.getDeclaredField("eventDetected"); field.isAccessible = true; return field.get(visualReport)?.toString() } catch (_: NoSuchFieldException) { }
            null
        } catch (_: Exception) { null }
    }
}
