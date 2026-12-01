package com.example.mt5aiagent

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object ChartOcrEngine {

    data class IndicatorReading(
        val rsi: Double? = null,
        val adx: Double? = null,
        val stochK: Double? = null,
        val stochD: Double? = null,
        val macdHist: Double? = null,
        val confidence: Float = 0f,
        val source: String = "CHART_OCR"
    ) {
        fun hasAnyValue(): Boolean =
            rsi != null || adx != null || stochK != null || macdHist != null

        fun formatForPrompt(): String {
            val sb = StringBuilder("[ChartOCR] ")
            rsi?.let { sb.append("RSI=${String.format("%.1f", it)} ") }
            adx?.let { sb.append("ADX=${String.format("%.1f", it)} ") }
            stochK?.let { sb.append("StochK=${String.format("%.1f", it)} ") }
            stochD?.let { sb.append("StochD=${String.format("%.1f", it)} ") }
            macdHist?.let { sb.append("MACD=${String.format("%.2f", it)}") }
            sb.append(" (conf=${(confidence * 100).toInt()}%)")
            return sb.toString().trim()
        }
    }

    suspend fun scanChart(
        context: Context,
        bitmap: Bitmap,
        indicatorPanelPct: Float = 0.75f
    ): IndicatorReading = withContext(Dispatchers.Default) {
        try {
            val textReading = scanViaText(context, bitmap)
            if (textReading.hasAnyValue() && textReading.confidence >= 0.7f) {
                return@withContext textReading
            }
            val imageReading = scanViaImage(bitmap, indicatorPanelPct)
            return@withContext imageReading
        } catch (e: Exception) {
            IndicatorReading()
        }
    }

    private suspend fun scanViaText(context: Context, bitmap: Bitmap): IndicatorReading {
        val text = VisionOcrEngine.readText(context, bitmap)

        var rsi: Double? = null
        var adx: Double? = null
        var stochK: Double? = null
        var stochD: Double? = null
        var macdHist: Double? = null
        var found = 0

        Regex("""RSI\s*(?:\(\d+\))?\s*[:=]?\s*(\d{1,3}\.?\d*)""", RegexOption.IGNORE_CASE)
            .findAll(text).forEach { m ->
                val v = m.groupValues[1].toDoubleOrNull()
                if (v != null && v in 0.0..100.0 && rsi == null) {
                    rsi = v
                    found++
                }
            }

        Regex("""ADX\s*(?:\(\d+\))?\s*[:=]?\s*(\d{1,3}\.?\d*)""", RegexOption.IGNORE_CASE)
            .findAll(text).forEach { m ->
                val v = m.groupValues[1].toDoubleOrNull()
                if (v != null && v in 0.0..100.0 && adx == null) {
                    adx = v
                    found++
                }
            }

        Regex("""Stoch\s*(?:\(\d+,\d+,\d+\))?\s*[:=]?\s*(\d{1,3}\.?\d*)\s*(\d{1,3}\.?\d*)?""", RegexOption.IGNORE_CASE)
            .findAll(text).forEach { m ->
                val k = m.groupValues[1].toDoubleOrNull()
                val d = m.groupValues.getOrNull(2)?.toDoubleOrNull()
                if (k != null && k in 0.0..100.0 && stochK == null) {
                    stochK = k
                    found++
                }
                if (d != null && d in 0.0..100.0 && stochD == null) {
                    stochD = d
                    found++
                }
            }

        Regex("""MACD\s*(?:\(\d+,\d+,\d+\))?\s*[:=]?\s*(-?\d+\.?\d*)""", RegexOption.IGNORE_CASE)
            .findAll(text).forEach { m ->
                val v = m.groupValues[1].toDoubleOrNull()
                if (v != null && Math.abs(v) < 100.0 && macdHist == null) {
                    macdHist = v
                    found++
                }
            }

        val confidence = when {
            found >= 3 -> 0.95f
            found == 2 -> 0.85f
            found == 1 -> 0.70f
            else -> 0.0f
        }

        return IndicatorReading(
            rsi = rsi, adx = adx, stochK = stochK, stochD = stochD,
            macdHist = macdHist, confidence = confidence, source = "OCR_TEXT"
        )
    }

    private fun scanViaImage(bitmap: Bitmap, indicatorPanelPct: Float): IndicatorReading {
        val height = bitmap.height
        val width = bitmap.width
        val chartTop = (height * indicatorPanelPct).toInt()
        val chartBottom = height
        val chartLeft = (width * 0.05).toInt()
        val chartRight = (width * 0.90).toInt()

        if (chartBottom - chartTop < 20 || chartRight - chartLeft < 20) {
            return IndicatorReading()
        }

        var cropped: Bitmap? = null
        try {
            cropped = Bitmap.createBitmap(
                bitmap, chartLeft, chartTop,
                chartRight - chartLeft, chartBottom - chartTop
            )
            val w = cropped.width
            val h = cropped.height
            val pixels = IntArray(w * h)
            cropped.getPixels(pixels, 0, w, 0, 0, w, h)

            var rsiPixels = 0
            var adxPixels = 0
            var rsiYSum = 0L
            var adxYSum = 0L

            for (y in 0 until h) {
                for (x in 0 until w) {
                    val p = pixels[y * w + x]
                    val r = (p shr 16) and 0xFF
                    val g = (p shr 8) and 0xFF
                    val b = p and 0xFF
                    if (r < 30 && g < 30 && b < 30) continue

                    if (b > 150 && b > r + 40 && b > g + 20) {
                        rsiPixels++
                        rsiYSum += y
                    } else if (r > 180 && g > 100 && g < 200 && b < 100) {
                        adxPixels++
                        adxYSum += y
                    }
                }
            }

            val rsi: Double? = if (rsiPixels > 50) {
                val avgY = rsiYSum.toDouble() / rsiPixels
                (100.0 - (avgY / h) * 100.0).coerceIn(0.0, 100.0)
            } else null

            val adx: Double? = if (adxPixels > 50) {
                val avgY = adxYSum.toDouble() / adxPixels
                ((100.0 - (avgY / h) * 100.0) * 0.6).coerceIn(0.0, 60.0)
            } else null

            val found = listOfNotNull(rsi, adx).size
            val confidence = when {
                found >= 2 -> 0.60f
                found == 1 -> 0.40f
                else -> 0.0f
            }

            return IndicatorReading(
                rsi = rsi, adx = adx, stochK = null, stochD = null,
                macdHist = null, confidence = confidence, source = "IMAGE_PROCESS"
            )
        } finally {
            try { cropped?.recycle() } catch (_: Exception) { }
        }
    }

    fun isReliable(reading: IndicatorReading): Boolean {
        return reading.confidence >= 0.5f && reading.hasAnyValue()
    }

    suspend fun scanChartEnhanced(context: Context, bitmap: Bitmap): IndicatorReading = withContext(Dispatchers.Default) {
        try {
            val textReading = scanViaText(context, bitmap)
            if (textReading.confidence >= 0.7f) return@withContext textReading

            val imageReading = scanViaImage(bitmap, 0.75f)

            IndicatorReading(
                rsi = textReading.rsi ?: imageReading.rsi,
                adx = textReading.adx ?: imageReading.adx,
                stochK = textReading.stochK ?: imageReading.stochK,
                stochD = textReading.stochD ?: imageReading.stochD,
                macdHist = textReading.macdHist ?: imageReading.macdHist,
                confidence = maxOf(textReading.confidence, imageReading.confidence),
                source = "MERGED"
            )
        } catch (e: Exception) {
            IndicatorReading()
        }
    }
}
