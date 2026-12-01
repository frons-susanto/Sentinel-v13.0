package com.example.mt5aiagent

import android.content.Context
import kotlinx.coroutines.*

class CoPilotAdvisor(
    private val context: Context,
    private val onLog: (String) -> Unit,
    private val onSpeak: (String) -> Unit,
    private val isVoiceEnabled: () -> Boolean
) {
    @Volatile private var isRunning = false
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        if (isRunning) return
        isRunning = true
        job = scope.launch(Dispatchers.IO) {
            try {
                onLog("👨‍🏫 CoPilot Advisor started")
                while (isRunning && isActive) {
                    delay(60_000L)
                    // Placeholder: analisis pola trading manual
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onLog("⚠️ CoPilot: ${e.message}")
            }
        }
    }

    fun stop() {
        isRunning = false
        job?.cancel()
        job = null
        onLog("👨‍🏫 CoPilot Advisor stopped")
    }
}
