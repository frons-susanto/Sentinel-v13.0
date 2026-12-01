package com.example.mt5aiagent

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object LocalVisionEngine {

    data class VisionReport(
        val candleCount: Int = 0,
        val bullishCount: Int = 0,
        val bearishCount: Int = 0,
        val bullishRatio: Float = 0.5f,
        val volatilityPx: Float = 0f,
        val trendDirection: String = "UNKNOWN",
        val isCalm: Boolean = false,
        val recommendation: String = "VISION",
        val error: String? = null
    )

    suspend fun analyzeChart(context: Context, bitmap: Bitmap): VisionReport = withContext(Dispatchers.Default) {
        try {
            doAnalyze(context, bitmap)
        } catch (e: OutOfMemoryError) {
            VisionReport(error = "OutOfMemory")
        } catch (e: Exception) {
            VisionReport(error = "Exception: ${e.message}")
        }
    }

    private fun doAnalyze(context: Context, bitmap: Bitmap): VisionReport {
        // ✅ Guard tambahan: cegah IllegalArgumentException pada bitmap yang sudah di-recycle
        if (bitmap.isRecycled) return VisionReport(error = "Bitmap recycled")

        val prefs = context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)
        val calmThreshold = prefs.getInt("VISION_CALM_PX", 15).coerceIn(5, 50).toFloat()
        val chartTopPct = prefs.getInt("VISION_CHART_TOP_PCT", 12).coerceIn(5, 30) / 100f
        val chartBottomPct = prefs.getInt("VISION_CHART_BOTTOM_PCT", 32).coerceIn(20, 60) / 100f

        val chartTop = (bitmap.height * chartTopPct).toInt()
        val chartBottom = (bitmap.height * chartBottomPct).toInt()
        val chartLeft = (bitmap.width * 0.03).toInt()
        val chartRight = (bitmap.width * 0.82).toInt()

        if (chartBottom <= chartTop + 20 || chartRight <= chartLeft + 20) {
            return VisionReport(error = "Area chart terlalu kecil")
        }

        var cropped: Bitmap? = null
        var scaled: Bitmap? = null
        try {
            cropped = Bitmap.createBitmap(bitmap, chartLeft, chartTop, chartRight - chartLeft, chartBottom - chartTop)
            val targetW = 240
            val targetH = (cropped.height.toFloat() / cropped.width * targetW).toInt().coerceIn(60, 200)
            scaled = Bitmap.createScaledBitmap(cropped, targetW, targetH, true)

            val w = scaled.width
            val h = scaled.height
            val pixels = IntArray(w * h)
            scaled.getPixels(pixels, 0, w, 0, 0, w, h)

            var greenPixels = 0
            var redPixels = 0
            val columnHeights = mutableListOf<Int>()
            val columnGreen = IntArray(w)
            val columnRed = IntArray(w)

            for (x in 0 until w) {
                var minY = -1
                var maxY = -1
                for (y in 0 until h) {
                    val p = pixels[y * w + x]
                    val r = (p shr 16) and 0xFF
                    val g = (p shr 8) and 0xFF
                    val b = p and 0xFF
                    if (isCandleGreen(r, g, b)) {
                        greenPixels++
                        columnGreen[x]++
                        if (minY == -1 || y < minY) minY = y
                        if (y > maxY) maxY = y
                    } else if (isCandleRed(r, g, b)) {
                        redPixels++
                        columnRed[x]++
                        if (minY == -1 || y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
                if (minY != -1 && maxY != -1) columnHeights.add(maxY - minY)
            }

            var candleLikeColumns = 0
            var bullishColumns = 0
            var bearishColumns = 0
            for (x in 0 until w) {
                val totalCol = columnGreen[x] + columnRed[x]
                if (totalCol < 3) continue
                if (totalCol > h * 0.7) continue
                candleLikeColumns++
                if (columnGreen[x] > columnRed[x]) bullishColumns++
                else if (columnRed[x] > columnGreen[x]) bearishColumns++
            }

            val totalCandlePixels = greenPixels + redPixels
            if (totalCandlePixels < 200 || candleLikeColumns < 5) {
                return VisionReport(isCalm = true, recommendation = "SKIP", error = null)
            }

            val bullishRatio = if (bullishColumns + bearishColumns > 0) bullishColumns.toFloat() / (bullishColumns + bearishColumns) else 0.5f
            val avgVolPx = if (columnHeights.isNotEmpty()) columnHeights.average().toFloat() else 0f
            val trendDirection = when {
                bullishRatio > 0.62f -> "UP"
                bullishRatio < 0.38f -> "DOWN"
                else -> "SIDEWAYS"
            }
            val isCalm = avgVolPx < calmThreshold || candleLikeColumns < 10
            val recommendation = when {
                isCalm -> "SKIP"
                trendDirection == "SIDEWAYS" && avgVolPx < calmThreshold * 1.5f -> "SKIP"
                avgVolPx > 40f -> "VISION"
                else -> "TEXT_ONLY"
            }

            return VisionReport(
                candleCount = candleLikeColumns,
                bullishCount = bullishColumns,
                bearishCount = bearishColumns,
                bullishRatio = bullishRatio,
                volatilityPx = avgVolPx,
                trendDirection = trendDirection,
                isCalm = isCalm,
                recommendation = recommendation,
                error = null
            )
        } finally {
            if (cropped != null && cropped != bitmap) cropped.recycle()
            if (scaled != null && scaled != cropped) scaled.recycle()
        }
    }

    private fun isCandleGreen(r: Int, g: Int, b: Int): Boolean {
        if (g < 100 || g < r + 30 || g < b + 30) return false
        if (g > 230 && r > 180 && b > 130) return false
        if (r > 120 && r > g * 0.6) return false
        return true
    }

    private fun isCandleRed(r: Int, g: Int, b: Int): Boolean {
        if (r < 120 || r < g + 30 || r < b + 30) return false
        if (b > 100) return false
        if (r > 230 && g > 80 && b > 80) return false
        return true
    }
}
