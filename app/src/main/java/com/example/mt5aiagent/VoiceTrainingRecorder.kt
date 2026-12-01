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

class VoiceTrainingRecorder(private val context: Context) {

    data class TrainingRecord(
        val text: String,
        val timestamp: Long = System.currentTimeMillis(),
        val category: String = "GENERAL"
    )

    val onResult = MutableSharedFlow<TrainingRecord?>(replay = 1)
    val recognizedText = MutableStateFlow("")
    val isRecordingFlow = MutableStateFlow(false)

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false

    fun initialize() {
        try {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context)
            speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                    isRecordingFlow.value = true
                }
                override fun onBeginningOfSpeech() { }
                override fun onRmsChanged(rmsdB: Float) { }
                override fun onBufferReceived(buffer: ByteArray?) { }
                override fun onEndOfSpeech() { }
                override fun onError(error: Int) {
                    isListening = false
                    isRecordingFlow.value = false
                }
                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val text = matches?.firstOrNull() ?: ""
                    recognizedText.value = text
                    isListening = false
                    isRecordingFlow.value = false
                    if (text.isNotEmpty()) {
                        val category = detectCategory(text)
                        onResult.tryEmit(TrainingRecord(text = text, category = category))
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val text = matches?.firstOrNull() ?: ""
                    if (text.isNotEmpty()) recognizedText.value = text
                }
                override fun onEvent(eventType: Int, params: Bundle?) { }
            })
        } catch (_: Exception) { }
    }

    fun startRecording() {
        if (isListening) return
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale("id", "ID"))
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }
            speechRecognizer?.startListening(intent)
            isListening = true
            isRecordingFlow.value = true
        } catch (_: Exception) { }
    }

    fun stopRecording() {
        try {
            speechRecognizer?.stopListening()
            isListening = false
            isRecordingFlow.value = false
        } catch (_: Exception) { }
    }

    fun detectCategory(text: String): String {
        val lower = text.lowercase()
        return when {
            lower.contains("alasan") || lower.contains("karena") -> "REASON"
            lower.contains("strategi") || lower.contains("setup") -> "STRATEGY"
            lower.contains("jangan pernah") || lower.contains("selalu") -> "RULE"
            else -> "GENERAL"
        }
    }

    suspend fun saveToDatabase(
        record: TrainingRecord,
        db: AppDatabase,
        onLog: (String) -> Unit
    ): Boolean {
        return try {
            val title = when (record.category) {
                "REASON" -> "Voice Reason ${System.currentTimeMillis()}"
                "STRATEGY" -> "Voice Strategy ${System.currentTimeMillis()}"
                "RULE" -> "Voice Rule ${System.currentTimeMillis()}"
                else -> "Voice Note ${System.currentTimeMillis()}"
            }
            val exampleType = if (record.category == "RULE") "DIRECTIVE" else "TEXT"
            val isDirective = record.category == "RULE"

            db.masterDao().insertTrainingExample(
                TrainingExample(
                    title = title,
                    description = record.text,
                    exampleType = exampleType,
                    isDirective = isDirective,
                    isActive = true
                )
            )
            onLog("✅ Voice training saved: ${record.text.take(60)}...")
            true
        } catch (e: Exception) {
            onLog("❌ Save voice: ${e.message}")
            false
        }
    }

    fun destroy() {
        try {
            stopRecording()
            speechRecognizer?.destroy()
            speechRecognizer = null
        } catch (_: Exception) { }
    }
}
