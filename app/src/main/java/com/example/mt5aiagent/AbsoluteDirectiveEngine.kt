package com.example.mt5aiagent

object AbsoluteDirectiveEngine {
    data class LawResult(val isVetoed: Boolean, val reason: String, val severity: String)

    fun checkLaws(userDirectives: List<TrainingExample>, groqDecision: String, currentRegime: String, currentEmotion: String, currentHour: Int): LawResult {
        if (userDirectives.isEmpty()) return LawResult(false, "No directives", "NONE")

        val activeLaws = userDirectives.filter { it.exampleType == "DIRECTIVE" && it.isActive }
        for (law in activeLaws) {
            val desc = law.description.lowercase()
            if (desc.contains("jangan buy") && groqDecision == "BUY") return LawResult(true, "⛔ VETO: Anda melarang BUY di aturan '${law.title}'", "BLOCK")
            if (desc.contains("jangan sell") && groqDecision == "SELL") return LawResult(true, "⛔ VETO: Anda melarang SELL di aturan '${law.title}'", "BLOCK")
            if (law.regime != "ANY" && law.regime.equals(currentRegime, true) && (desc.contains("jangan entry") || desc.contains("hindari"))) {
                return LawResult(true, "⛔ VETO: Dilarang entry di Regime $currentRegime", "BLOCK")
            }
            if (desc.contains("jam") && desc.contains("jangan")) {
                val regex = Regex("jam (\\d+)")
                val match = regex.find(desc)
                if (match != null) {
                    val bannedHour = match.groupValues[1].toIntOrNull()
                    if (bannedHour != null && currentHour == bannedHour) return LawResult(true, "⛔ VETO: Dilarang entry pada jam $bannedHour", "BLOCK")
                }
            }
        }
        return LawResult(false, "Passed all laws", "NONE")
    }
}
