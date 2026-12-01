package com.example.mt5aiagent

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

object RealTimeEyeTracker {
    data class VisualReport(
        val eventDetected: String?,
        val rsiVal: Double?,
        val stochVal: Double?,
        val wickInfo: WickAnalyzer.WickInfo?,
        val timestamp: Long
    )

    private const val RSI_OS = 30.0
    private const val RSI_OB = 70.0
    private const val STOCH_OS = 20.0
    private const val STOCH_OB = 80.0

    suspend fun scan(context: Context, bitmap: Bitmap): VisualReport = withContext(Dispatchers.Default) {
        try {
            // 1. Baca Teks via OCR
            val rawText = VisionOcrEngine.readText(context, bitmap)
            
            // 2. Parse RSI & Stoch dari teks
            val rsi = parseValue(rawText, "RSI", """RSI\(\d+\)\s+(-?\d+\.?\d*)""")
            val stoch = parseValue(rawText, "Stoch", """Stoch\([\d,]+\).*?(-?\d+\.?\d*)""")

            // 3. Deteksi Event berdasarkan nilai
            var event: String? = null
            if (rsi != null && rsi < RSI_OS) event = "OVERSOLD_RSI"
            else if (rsi != null && rsi > RSI_OB) event = "OVERBOUGHT_RSI"
            else if (stoch != null && stoch < STOCH_OS) event = "OVERSOLD_STOCH"
            else if (stoch != null && stoch > STOCH_OB) event = "OVERBOUGHT_STOCH"

            // 4. Deteksi Wick (hanya jika ada event)
            val wickInfo = if (event != null) {
                val candleResult = CandleCache.get(context, "XAU/USD", "15min", 5)
                if (candleResult.candles.size >= 3) WickAnalyzer.analyze(candleResult.candles) else null
            } else null

            return@withContext VisualReport(
                eventDetected = event,
                rsiVal = rsi,
                stochVal = stoch,
                wickInfo = wickInfo,
                timestamp = System.currentTimeMillis()
            )
        } catch (e: Exception) {
            VisualReport(null, null, null, null, System.currentTimeMillis())
        }
    }

    private fun parseValue(text: String, keyword: String, regex: String): Double? {
        return try {
            val match = Regex(regex).find(text) ?: return null
            match.groupValues.getOrNull(1)?.toDoubleOrNull()
        } catch (_: Exception) { null }
    }

    fun formatForPrompt(report: VisualReport): String {
        val sb = StringBuilder()
        sb.append("OCR: ")
        report.rsiVal?.let { sb.append("RSI=${String.format(Locale.US, "%.1f", it)} ") }
        report.stochVal?.let { sb.append("Stoch=${String.format(Locale.US, "%.1f", it)} ") }
        if (report.rsiVal == null && report.stochVal == null) sb.append("Tidak ada teks indikator")
        
        if (report.eventDetected != null) sb.append("\nEvent: ${report.eventDetected}")
        report.wickInfo?.let { sb.append("\n").append(WickAnalyzer.formatForPrompt(it)) }
        
        return sb.toString()
    }

    fun resetState() {
        WickAnalyzer.invalidateCache()
    }
}
