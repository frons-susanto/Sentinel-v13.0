package com.example.mt5aiagent

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale

class VoiceCommandListener(private val context: Context) {

    sealed class VoiceCommand {
        object EmergencyClose : VoiceCommand()
        object PauseExecution : VoiceCommand()
        object ResumeExecution : VoiceCommand()
        data class ForceDecision(val side: String, val lot: String? = null, val sl: Int? = null, val tp: Int? = null) : VoiceCommand()
        object AnalyzeNow : VoiceCommand()
        data class ChangeStrategy(val name: String) : VoiceCommand()
        data class AskAI(val question: String) : VoiceCommand()
        data class ComplexCommand(val rawText: String) : VoiceCommand()
        data class ComplexExplanation(val explanation: String) : VoiceCommand()
        data class MultiCommand(val commands: List<VoiceCommand>) : VoiceCommand()
        data class ToggleSetting(val setting: String, val enabled: Boolean) : VoiceCommand()
        data class QueryStatus(val query: String) : VoiceCommand()
    }

    val onCommand = MutableSharedFlow<VoiceCommand?>(replay = 1)
    val recognizedText = MutableStateFlow("")
    val isListeningFlow = MutableStateFlow(false)

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false
    private var lastPartialText = ""

    init {
        try {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context)
            speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                    isListeningFlow.value = true
                }
                override fun onBeginningOfSpeech() { }
                override fun onRmsChanged(rmsdB: Float) { }
                override fun onBufferReceived(buffer: ByteArray?) { }
                override fun onEndOfSpeech() {
                    isListening = false
                    isListeningFlow.value = false
                }
                override fun onError(error: Int) {
                    isListening = false
                    isListeningFlow.value = false
                }
                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val text = matches?.firstOrNull() ?: ""
                    recognizedText.value = text
                    if (text.isNotEmpty()) parseComplexCommand(text)
                    isListening = false
                    isListeningFlow.value = false
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val text = matches?.firstOrNull() ?: ""
                    if (text.isNotEmpty() && text != lastPartialText) {
                        recognizedText.value = text
                        lastPartialText = text
                    }
                }
                override fun onEvent(eventType: Int, params: Bundle?) { }
            })
        } catch (_: Exception) { }
    }

    fun startListening() {
        if (isListening) return
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale("id", "ID"))
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "id-ID")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L)
            }
            speechRecognizer?.startListening(intent)
            isListening = true
            isListeningFlow.value = true
        } catch (_: Exception) { }
    }

    fun stopListening() {
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
            isListening = false
            isListeningFlow.value = false
        } catch (_: Exception) { }
    }

    fun clearCommand() {
        try { onCommand.tryEmit(null) } catch (_: Exception) { }
    }

    fun destroy() {
        try {
            speechRecognizer?.destroy()
            speechRecognizer = null
        } catch (_: Exception) { }
    }

    private fun parseComplexCommand(text: String) {
        val lower = text.lowercase().trim()
        val commands = mutableListOf<VoiceCommand>()

        val reasonKeywords = listOf("alasan saya", "karena saya lihat", "sebab saya", "karena ada", "alasannya", "penjelasan saya", "menurut saya")
        val isReason = reasonKeywords.any { lower.contains(it) }
        val isLongExplanation = text.split(" ").size > 12

        if (isReason || (isLongExplanation && !lower.contains("perintah") && !lower.contains("analisis"))) {
            onCommand.tryEmit(VoiceCommand.ComplexExplanation(text))
            return
        }

        val questionKeywords = listOf("kenapa", "mengapa", "bagaimana", "apa itu", "jelaskan", "tolong jelaskan", "apa alasan")
        val isQuestion = questionKeywords.any { lower.contains(it) } || lower.endsWith("?")

        if (isQuestion) {
            onCommand.tryEmit(VoiceCommand.ComplexCommand(text))
            return
        }

        val hasMultiConnector = lower.contains(" dan ") && (
            lower.contains("aktifkan") || lower.contains("matikan") ||
            lower.contains("ganti") || lower.contains("tahan") ||
            lower.contains("lanjut") || lower.contains("buy") || lower.contains("sell")
        )

        if (hasMultiConnector) {
            val parts = text.split(Regex("\\s+dan\\s+", RegexOption.IGNORE_CASE))
            for (part in parts) parseSingleCommand(part.trim(), commands)
            if (commands.size > 1) {
                onCommand.tryEmit(VoiceCommand.MultiCommand(commands))
                return
            }
        }

        val forceBuyMatch = Regex("""(buy|beli).*(?:lot\s+([\d.]+))?.*?(?:sl\s+(\d+))?.*?(?:tp\s+(\d+))?""", RegexOption.IGNORE_CASE).find(lower)
        val forceSellMatch = Regex("""(sell|jual).*(?:lot\s+([\d.]+))?.*?(?:sl\s+(\d+))?.*?(?:tp\s+(\d+))?""", RegexOption.IGNORE_CASE).find(lower)

        if (forceBuyMatch != null && (lower.contains("sekarang") || lower.contains("force") || lower.contains("langsung"))) {
            val lot = forceBuyMatch.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() }
            val sl = forceBuyMatch.groupValues.getOrNull(3)?.toIntOrNull()
            val tp = forceBuyMatch.groupValues.getOrNull(4)?.toIntOrNull()
            onCommand.tryEmit(VoiceCommand.ForceDecision("BUY", lot, sl, tp))
            return
        }

        if (forceSellMatch != null && (lower.contains("sekarang") || lower.contains("force") || lower.contains("langsung"))) {
            val lot = forceSellMatch.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() }
            val sl = forceSellMatch.groupValues.getOrNull(3)?.toIntOrNull()
            val tp = forceSellMatch.groupValues.getOrNull(4)?.toIntOrNull()
            onCommand.tryEmit(VoiceCommand.ForceDecision("SELL", lot, sl, tp))
            return
        }

        if (lower.contains("aktifkan") || lower.contains("matikan") || lower.contains("nyalakan") || lower.contains("nonaktifkan")) {
            val enabled = lower.contains("aktifkan") || lower.contains("nyalakan")
            val setting = when {
                lower.contains("trap") -> "TRAP_BLOCK"
                lower.contains("sleep") || lower.contains("tidur") -> "MARKET_SLEEP"
                lower.contains("voice") || lower.contains("suara") -> "VOICE_CONFIRM"
                lower.contains("otonom") || lower.contains("auto") -> "AUTONOMOUS"
                else -> null
            }
            if (setting != null) {
                onCommand.tryEmit(VoiceCommand.ToggleSetting(setting, enabled))
                return
            }
        }

        if (lower.contains("status") || lower.contains("kondisi") || lower.contains("performa") || lower.contains("win rate")) {
            onCommand.tryEmit(VoiceCommand.QueryStatus(text))
            return
        }

        parseSingleCommand(text, commands)
        if (commands.isNotEmpty()) onCommand.tryEmit(commands.first())
        else onCommand.tryEmit(VoiceCommand.AskAI(text))
    }

    private fun parseSingleCommand(text: String, out: MutableList<VoiceCommand>) {
        val lower = text.lowercase()
        when {
            lower.contains("emergency") || lower.contains("darurat") -> out.add(VoiceCommand.EmergencyClose)
            lower.contains("tahan") || lower.contains("pause") -> out.add(VoiceCommand.PauseExecution)
            lower.contains("lanjut") || lower.contains("resume") -> out.add(VoiceCommand.ResumeExecution)
            lower.contains("analisis") || lower.contains("analisa") -> out.add(VoiceCommand.AnalyzeNow)
            lower.contains("ganti strategi") -> {
                val name = text.substringAfter("ganti strategi", "").trim()
                if (name.isNotEmpty()) out.add(VoiceCommand.ChangeStrategy(name))
            }
            lower.contains("buy") || lower.contains("beli") -> {
                val lot = Regex("""lot\s+([\d.]+)""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.getOrNull(1)
                val sl = Regex("""sl\s+(\d+)""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
                val tp = Regex("""tp\s+(\d+)""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
                out.add(VoiceCommand.ForceDecision("BUY", lot, sl, tp))
            }
            lower.contains("sell") || lower.contains("jual") -> {
                val lot = Regex("""lot\s+([\d.]+)""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.getOrNull(1)
                val sl = Regex("""sl\s+(\d+)""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
                val tp = Regex("""tp\s+(\d+)""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
                out.add(VoiceCommand.ForceDecision("SELL", lot, sl, tp))
            }
        }
    }
}
