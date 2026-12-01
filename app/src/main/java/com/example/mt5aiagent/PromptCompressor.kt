package com.example.mt5aiagent

object PromptCompressor {
    fun compress(
        indicatorData: String, confluence: String, newsData: String,
        ragContext: String, patternStr: String, visualStr: String, behaviorStr: String
    ): String {
        return buildString {
            if (indicatorData.isNotBlank()) {
                appendLine("INDICATORS:")
                indicatorData.lines().filter { it.isNotBlank() }.distinct().take(10).forEach { appendLine(it.take(100)) }
            }
            if (confluence.isNotBlank()) appendLine("CONFLUENCE: ${confluence.take(80)}")
            if (patternStr.isNotBlank()) appendLine("PATTERN: ${patternStr.take(250)}")
            if (visualStr.isNotBlank()) appendLine("VISUAL: ${visualStr.take(150)}")
            if (newsData.isNotBlank()) {
                val highImpact = newsData.lines().filter { it.contains("High", true) || it.contains("NFP", true) || it.contains("CPI", true) || it.contains("FOMC", true) }.take(2)
                if (highImpact.isNotEmpty()) {
                    appendLine("NEWS:")
                    highImpact.forEach { appendLine("  ${it.take(80)}") }
                }
            }
            if (ragContext.isNotBlank()) appendLine("SIMILAR: ${ragContext.take(300)}")
            if (behaviorStr.isNotBlank()) appendLine("OWNER_PATTERNS: ${behaviorStr.take(250)}")
        }.trim()
    }
}
