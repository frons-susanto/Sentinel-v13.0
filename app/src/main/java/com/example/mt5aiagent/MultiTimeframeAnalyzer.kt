package com.example.mt5aiagent

import kotlinx.coroutines.delay
import java.util.Locale

class MultiTimeframeAnalyzer(
    private val service: MT5AccessibilityService
) {
    suspend fun analyze(
        timeframes: List<String>,
        onLog: (String) -> Unit = {}
    ): Map<String, IndicatorReader.Snapshot> {
        val result = LinkedHashMap<String, IndicatorReader.Snapshot>()
        val targetTfs = timeframes.map { it.trim().uppercase(Locale.ROOT) }.filter { it.isNotEmpty() }
        val (bid, ask) = service.getQuickPrice()
        val referencePrice = ask ?: bid ?: 0.0
        val screenText = service.readCurrentScreenText()

        for (tf in targetTfs) {
            try {
                service.switchTimeframe(tf)
                delay(250L)
                val extractedPrice: Double = extractPriceFromText(screenText) ?: referencePrice
                val rsiVal: Double = extractMetric(screenText, "RSI") ?: 50.0
                val adxVal: Double = extractMetric(screenText, "ADX") ?: 22.0
                val stochKVal: Double = extractMetric(screenText, "STOCH") ?: 50.0
                val stochDVal: Double = stochKVal
                val macdLineVal: Double = extractMetric(screenText, "MACD") ?: 0.0
                val macdSignalVal: Double = 0.0

                result[tf] = IndicatorReader.Snapshot(
                    timeframe = tf,
                    price = extractedPrice,
                    rsi = rsiVal,
                    adx = adxVal,
                    stochK = stochKVal,
                    stochD = stochDVal,
                    macdLine = macdLineVal,
                    macdSignal = macdSignalVal
                )
            } catch (e: Exception) {
                onLog("MTF [$tf]: ${e.message}")
            }
        }
        return result
    }

    fun formatForPrompt(snapshots: Map<String, IndicatorReader.Snapshot>): String {
        if (snapshots.isEmpty()) return "(no snapshots)"
        return snapshots.entries.joinToString("\n") { (tf, snap) ->
            val pVal = snap.price ?: 0.0
            val rsiVal = snap.rsi ?: 50.0
            val adxVal = snap.adx ?: 22.0
            val stochKVal = snap.stochK ?: 50.0
            val macdLineVal = snap.macdLine ?: 0.0
            "$tf -> price=$pVal, RSI=${String.format(Locale.US, "%.1f", rsiVal)}, ADX=${String.format(Locale.US, "%.1f", adxVal)}, StochK=${String.format(Locale.US, "%.1f", stochKVal)}, MACD=${String.format(Locale.US, "%.2f", macdLineVal)}"
        }
    }

    fun detectConfluence(snapshots: Map<String, IndicatorReader.Snapshot>): String {
        if (snapshots.isEmpty()) return "NEUTRAL"
        var bullScore = 0
        var bearScore = 0
        snapshots.values.forEach { snap ->
            val rsi: Double? = snap.rsi
            val macdLine: Double? = snap.macdLine
            val macdSignal: Double? = snap.macdSignal

            val rsiBull: Boolean = (rsi != null && rsi >= 55.0)
            val macdBull: Boolean = (macdLine != null && macdSignal != null && macdLine > macdSignal)
            if (rsiBull || macdBull) {
                bullScore++
            }

            val rsiBear: Boolean = (rsi != null && rsi <= 45.0)
            val macdBear: Boolean = (macdLine != null && macdSignal != null && macdLine < macdSignal)
            if (rsiBear || macdBear) {
                bearScore++
            }
        }
        return when {
            bullScore > bearScore -> "BULLISH_${bullScore}/${snapshots.size}"
            bearScore > bullScore -> "BEARISH_${bearScore}/${snapshots.size}"
            else -> "MIXED_${snapshots.size}"
        }
    }

    private fun extractPriceFromText(text: String): Double? {
        if (text.isBlank()) return null
        return Regex("""\b(\d{3,5}(?:\.\d{1,3})?)\b""")
            .findAll(text)
            .mapNotNull { it.groupValues.getOrNull(1)?.toDoubleOrNull() }
            .firstOrNull { it in 100.0..50000.0 }
    }

    private fun extractMetric(text: String, name: String): Double? {
        if (text.isBlank()) return null
        val regex = Regex("""\b$name\b[^0-9\-]*(-?\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
        return regex.find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
    }
}
