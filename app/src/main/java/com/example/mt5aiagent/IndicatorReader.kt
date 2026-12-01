package com.example.mt5aiagent

object IndicatorReader {
    data class Snapshot(
        val timeframe: String = "",
        val rsi: Double? = null,
        val adx: Double? = null,
        val stochK: Double? = null,
        val stochD: Double? = null,
        val macdLine: Double? = null,
        val macdSignal: Double? = null,
        val macdHist: Double? = null,
        val price: Double? = null,
        val raw: String = ""
    ) {
        fun isActionable(): Boolean = rsi != null || adx != null || stochK != null

        fun toPromptString(): String {
            return buildString {
                append("[$timeframe] ")
                rsi?.let { append("RSI=${String.format("%.1f", it)} ") }
                adx?.let { append("ADX=${String.format("%.1f", it)} ") }
                stochK?.let { append("StochK=${String.format("%.1f", it)} ") }
                stochD?.let { append("StochD=${String.format("%.1f", it)} ") }
                macdLine?.let { append("MACD=${String.format("%.2f", it)} ") }
                price?.let { append("Price=${String.format("%.2f", it)}") }
            }.trim()
        }
    }

    fun parse(text: String, timeframe: String): Snapshot {
        val rsi = extractDouble(text, """RSI\s*[\(\[]?\d*[\)\]]?\s*[:=]?\s*(\d+\.?\d*)""")
        val adx = extractDouble(text, """ADX\s*[:=]?\s*(\d+\.?\d*)""")
        val stochK = extractDouble(text, """Stoch\s*K?\s*[:=]?\s*(\d+\.?\d*)""")
        val stochD = extractDouble(text, """Stoch\s*D\s*[:=]?\s*(\d+\.?\d*)""")
        val macdLine = extractDouble(text, """MACD\s*[:=]?\s*(-?\d+\.?\d*)""")
        val macdSignal = extractDouble(text, """Signal\s*[:=]?\s*(-?\d+\.?\d*)""")
        val price = extractDouble(text, """(\d+\.\d{2})""")
        val macdHist = if (macdLine != null && macdSignal != null) macdLine - macdSignal else null

        return Snapshot(
            timeframe = timeframe, rsi = rsi, adx = adx, stochK = stochK, stochD = stochD,
            macdLine = macdLine, macdSignal = macdSignal, macdHist = macdHist,
            price = price, raw = text
        )
    }

    private fun extractDouble(text: String, regex: String): Double? {
        return try {
            val match = Regex(regex, RegexOption.IGNORE_CASE).find(text) ?: return null
            match.groupValues.getOrNull(1)?.toDoubleOrNull()
        } catch (_: Exception) { null }
    }
}
