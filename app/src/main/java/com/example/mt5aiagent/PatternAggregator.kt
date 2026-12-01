package com.example.mt5aiagent

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object PatternAggregator {

    data class Report(
        val detections: List<PatternDetectionUnified>,
        val bullishScore: Float,
        val bearishScore: Float,
        val dominantDirection: String,
        val summary: String,
        val ruleCount: Int,
        val mlCount: Int,
        val error: String? = null
    ) {
        val isValid: Boolean
            get() = error == null && detections.isNotEmpty()
    }

    data class PatternDetectionUnified(
        val name: String,
        val direction: String,
        val confidence: Float,
        val source: String,
        val detail: String
    )

    suspend fun aggregate(
        context: Context,
        candles: List<Candle>,
        chartBitmap: Bitmap?
    ): Report = withContext(Dispatchers.Default) {
        try {
            val unified = mutableListOf<PatternDetectionUnified>()
            val ruleResult = PatternDetector.detect(candles, lookback = 5)
            ruleResult.detections.forEach {
                unified.add(
                    PatternDetectionUnified(
                        it.name,
                        it.direction,
                        it.confidence,
                        "RULE",
                        it.detail
                    )
                )
            }

            var mlCount = 0
            if (chartBitmap != null && !chartBitmap.isRecycled && MlPatternDetector.isReady()) {
                val mlDets = MlPatternDetector.detect(context, chartBitmap)
                mlDets.forEach {
                    unified.add(
                        PatternDetectionUnified(
                            it.name,
                            it.direction,
                            it.confidence,
                            "ML",
                            "Visual pattern"
                        )
                    )
                }
                mlCount = mlDets.size
            }

            var bullW = 0f
            var bearW = 0f
            for (det in unified) {
                val weight = if (det.source == "RULE") 1.0f else 0.85f
                val eff = det.confidence * weight
                if (det.direction == "BULLISH") bullW += eff
                else if (det.direction == "BEARISH") bearW += eff
            }

            val totalW = bullW + bearW
            val net = if (totalW > 0.001f) (bullW - bearW) / totalW else 0f
            val dominant = if (net > 0.3f) "BULLISH" else if (net < -0.3f) "BEARISH" else "NEUTRAL"

            val sb = StringBuilder("PATTERN DETECTIONS:\n")
            unified.groupBy { it.direction }.forEach { (dir, list) ->
                sb.appendLine("  [$dir]")
                list.forEach { sb.appendLine("    • ${it.name} (${it.source})") }
            }
            sb.appendLine("\nDominant: $dominant")

            return@withContext Report(
                unified,
                net,
                -net,
                dominant,
                sb.toString().trim(),
                ruleResult.detections.size,
                mlCount,
                null
            )
        } catch (e: Exception) {
            return@withContext Report(
                emptyList(),
                0f,
                0f,
                "NEUTRAL",
                "(Pattern error: ${e.message})",
                0,
                0,
                e.message
            )
        }
    }

    fun formatForPrompt(report: Report?): String =
        if (report == null || !report.isValid) "(Pattern detection tidak tersedia)" else report.summary
}
