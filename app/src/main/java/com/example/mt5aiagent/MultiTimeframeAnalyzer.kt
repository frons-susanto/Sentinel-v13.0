package com.example.mt5aiagent

import kotlinx.coroutines.delay

class MultiTimeframeAnalyzer(private val service: MT5AccessibilityService) {
    suspend fun analyze(timeframes: List<String>, onLog: (String) -> Unit = {}): Map<String, IndicatorReader.Snapshot> {
        val results = mutableMapOf<String, IndicatorReader.Snapshot>()
        for (tf in timeframes) {
            onLog("📊 Membaca indikator $tf...")
            val switched = service.switchTimeframe(tf)
            if (!switched) { onLog("⚠️ Gagal switch ke $tf"); continue }
            delay(1200)
            val screenText = service.readCurrentScreenText()
            if (screenText.isEmpty()) { onLog("⚠️ Tidak ada text di $tf"); continue }
            val snapshot = IndicatorReader.parse(screenText, tf)
            if (snapshot.isActionable()) {
                results[tf] = snapshot
                onLog("   ✅ ${snapshot.toPromptString()}")
            } else onLog("   ⚠️ $tf: indikator tidak terdeteksi")
        }
        return results
    }

    fun formatForPrompt(snapshots: Map<String, IndicatorReader.Snapshot>): String {
        if (snapshots.isEmpty()) return "(Tidak ada data indikator)"
        return snapshots.values.joinToString("\n") { it.toPromptString() }
    }

    fun detectConfluence(snapshots: Map<String, IndicatorReader.Snapshot>): String {
        if (snapshots.isEmpty()) return "NONE"
        val rsiValues = snapshots.values.mapNotNull { it.rsi }
        if (rsiValues.isEmpty()) return "INSUFFICIENT_DATA"
        val allOversold = rsiValues.all { it < 30 }
        val allOverbought = rsiValues.all { it > 70 }
        val h1Adx = snapshots["H1"]?.adx ?: 0.0
        return when {
            allOversold && h1Adx > 25 -> "STRONG_BUY_CONFLUENCE"
            allOverbought && h1Adx > 25 -> "STRONG_SELL_CONFLUENCE"
            allOversold -> "MILD_BUY_BIAS"
            allOverbought -> "MILD_SELL_BIAS"
            else -> "MIXED"
        }
    }
}
