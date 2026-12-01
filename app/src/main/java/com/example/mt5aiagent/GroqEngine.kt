package com.example.mt5aiagent

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

object GroqEngine {

    // ═══ CONFIG ═══
    private const val API_URL = "https://api.groq.com/openai/v1/chat/completions"
    private const val MODEL_PRIMARY = "llama-3.3-70b-versatile"
    private const val MODEL_FAST = "llama-3.1-8b-instant"
    private const val MAX_TOKENS = 1024
    private const val TIMEOUT_SECONDS = 30L

    // ═══ CIRCUIT BREAKER ═══
    @Volatile private var circuitFailures = 0
    @Volatile private var circuitTrippedAt = 0L
    private const val CIRCUIT_THRESHOLD = 5
    private const val CIRCUIT_COOLDOWN_MS = 5 * 60 * 1000L

    // ═══ HTTP CLIENT ═══
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    // ═══ CIRCUIT BREAKER FUNCTIONS ═══
    fun getCircuitStatus(): String {
        val now = System.currentTimeMillis()
        if (circuitFailures >= CIRCUIT_THRESHOLD && (now - circuitTrippedAt) < CIRCUIT_COOLDOWN_MS) {
            val remaining = (CIRCUIT_COOLDOWN_MS - (now - circuitTrippedAt)) / 60_000L
            return "🔴 TRIPPED (${remaining}m left)"
        }
        if (circuitFailures > 0) return "🟡 WARN ($circuitFailures failures)"
        return "🟢 HEALTHY"
    }

    fun resetCircuit() {
        circuitFailures = 0
        circuitTrippedAt = 0L
    }

    fun recordFailure() {
        circuitFailures++
        if (circuitFailures >= CIRCUIT_THRESHOLD) {
            circuitTrippedAt = System.currentTimeMillis()
        }
    }

    private fun isCircuitOpen(): Boolean {
        val now = System.currentTimeMillis()
        return circuitFailures >= CIRCUIT_THRESHOLD && (now - circuitTrippedAt) < CIRCUIT_COOLDOWN_MS
    }

    private fun recordSuccess() {
        if (circuitFailures > 0) circuitFailures = 0
    }

    // ═══ MAIN ANALYSIS ═══
    suspend fun analyzeMultiTimeframe(
        context: Context,
        marketContext: String,
        imageBase64List: List<String> = emptyList(),
        timeframes: String = "M5,M15,H1",
        strategyPrompt: String = "",
        lotMode: String = "MT5",
        newsData: String = "",
        accountEquity: String = ""
    ): GroqAnalysisResult = withContext(Dispatchers.IO) {
        if (isCircuitOpen()) {
            return@withContext GroqAnalysisResult(
                decision = "WAIT",
                reasoning = "Circuit breaker aktif. Tunggu 5 menit.",
                circuitBroken = true
            )
        }

        val apiKey = try {
            SecurePrefs.getGroqApiKey(context)
        } catch (_: Exception) {
            context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)
                .getString("GROQ_API_KEY", "") ?: ""
        }

        if (apiKey.isBlank()) {
            return@withContext GroqAnalysisResult(
                decision = "WAIT",
                reasoning = "Groq API Key belum diisi di Settings.",
                circuitBroken = false
            )
        }

        val startTime = System.currentTimeMillis()
        var modelUsed = MODEL_PRIMARY
        var retried = false

        try {
            val systemPrompt = buildSystemPrompt()
            val userPrompt = buildUserPrompt(marketContext, timeframes, strategyPrompt, lotMode, newsData, accountEquity)

            var response = callApi(apiKey, modelUsed, systemPrompt, userPrompt, imageBase64List)

            if (response == null) {
                retried = true
                modelUsed = MODEL_FAST
                response = callApi(apiKey, modelUsed, systemPrompt, userPrompt, imageBase64List)
            }

            if (response == null) {
                recordFailure()
                return@withContext GroqAnalysisResult(
                    decision = "WAIT",
                    reasoning = "Gagal koneksi ke Groq API setelah retry.",
                    modelUsed = modelUsed,
                    latencyMs = System.currentTimeMillis() - startTime,
                    retried = retried
                )
            }

            val result = parseResponse(response)
            recordSuccess()

            return@withContext result.copy(
                modelUsed = modelUsed,
                latencyMs = System.currentTimeMillis() - startTime,
                retried = retried
            )

        } catch (e: Exception) {
            recordFailure()
            return@withContext GroqAnalysisResult(
                decision = "WAIT",
                reasoning = "Error: ${e.message}",
                modelUsed = modelUsed,
                latencyMs = System.currentTimeMillis() - startTime,
                retried = retried
            )
        }
    }

    // ═══ API CALL ═══
    private fun callApi(
        apiKey: String, model: String,
        systemPrompt: String, userPrompt: String,
        imageBase64List: List<String>
    ): String? {
        return try {
            val messagesArray = JSONArray()

            messagesArray.put(JSONObject().apply {
                put("role", "system")
                put("content", systemPrompt)
            })

            if (imageBase64List.isNotEmpty()) {
                val contentArray = JSONArray()
                contentArray.put(JSONObject().apply {
                    put("type", "text")
                    put("text", userPrompt)
                })
                imageBase64List.take(2).forEach { base64 ->
                    contentArray.put(JSONObject().apply {
                        put("type", "image_url")
                        put("image_url", JSONObject().apply {
                            put("url", "data:image/jpeg;base64,$base64")
                        })
                    })
                }
                messagesArray.put(JSONObject().apply {
                    put("role", "user")
                    put("content", contentArray)
                })
            } else {
                messagesArray.put(JSONObject().apply {
                    put("role", "user")
                    put("content", userPrompt)
                })
            }

            val requestBody = JSONObject().apply {
                put("model", model)
                put("messages", messagesArray)
                put("temperature", 0.3)
                put("max_tokens", MAX_TOKENS)
                put("response_format", JSONObject().apply { put("type", "json_object") })
            }.toString()

            val request = Request.Builder()
                .url(API_URL)
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Content-Type", "application/json")
                .post(requestBody.toRequestBody("application/json".toMediaType()))
                .build()

            val response = client.newCall(request).execute()
            if (!response.isSuccessful) {
                response.close()
                return null
            }

            val body = response.body?.string()
            response.close()
            body
        } catch (e: Exception) {
            null
        }
    }

    // ═══ PROMPT BUILDERS ═══
    private fun buildSystemPrompt(): String {
        return """
Anda adalah Sentinel X, AI trading assistant untuk XAUUSD yang sangat berpengalaman.

TUGAS ANDA:
1. Analisis kondisi market berdasarkan data indikator yang diberikan.
2. Berikan keputusan: BUY, SELL, atau WAIT.
3. Jika BUY/SELL, tentukan SL (dalam points) dan TP (dalam points).
4. Berikan reasoning singkat dalam Bahasa Indonesia.

ATURAN KETAT:
- Selalu utamakan CAPITAL PRESERVATION.
- Risk/Reward minimal 1:2 (TP >= 2x SL).
- WAIT jika kondisi ambigu, news high impact, atau indikator bertentangan.
- Gunakan konfluensi multi-timeframe (M5, M15, H1).
- Jika ada trap warning, hati-hati dengan arah entry.
- Hormati user directives.

FORMAT RESPONSE (WAJIB JSON):
{
  "decision": "BUY" | "SELL" | "WAIT",
  "reasoning": "Alasan singkat dalam Bahasa Indonesia",
  "slPoints": 150,
  "tpPoints": 350,
  "confidence": 0.75,
  "isRisky": false
}
        """.trimIndent()
    }

    private fun buildUserPrompt(
        marketContext: String, timeframes: String,
        strategyPrompt: String, lotMode: String,
        newsData: String, accountEquity: String
    ): String {
        return buildString {
            appendLine("═══ KONDISI MARKET ═══")
            appendLine(marketContext)
            appendLine()
            appendLine("═══ KONFIGURASI ═══")
            appendLine("Timeframes: $timeframes")
            appendLine("Lot Mode: $lotMode")
            if (accountEquity.isNotBlank()) appendLine("Account Equity: $accountEquity")
            if (newsData.isNotBlank()) {
                appendLine()
                appendLine("═══ BERITA ═══")
                appendLine(newsData)
            }
            if (strategyPrompt.isNotBlank()) {
                appendLine()
                appendLine("═══ STRATEGI AKTIF ═══")
                appendLine(strategyPrompt)
            }
            appendLine()
            appendLine("Berikan analisis dan keputusan dalam format JSON.")
        }
    }

    // ═══ PARSER ═══
    private fun parseResponse(rawResponse: String): GroqAnalysisResult {
        return try {
            val json = JSONObject(rawResponse)
            val choices = json.optJSONArray("choices")
            if (choices == null || choices.length() == 0) {
                return GroqAnalysisResult(decision = "WAIT", reasoning = "Response kosong dari Groq.")
            }

            val content = choices.getJSONObject(0)
                .optJSONObject("message")
                ?.optString("content", "")
                ?: ""

            if (content.isBlank()) {
                return GroqAnalysisResult(decision = "WAIT", reasoning = "Konten response kosong.")
            }

            val resultJson = try {
                JSONObject(content)
            } catch (e: Exception) {
                val jsonStart = content.indexOf("{")
                val jsonEnd = content.lastIndexOf("}")
                if (jsonStart >= 0 && jsonEnd > jsonStart) {
                    JSONObject(content.substring(jsonStart, jsonEnd + 1))
                } else {
                    return GroqAnalysisResult(decision = "WAIT", reasoning = "Format response tidak valid.")
                }
            }

            val decision = resultJson.optString("decision", "WAIT").uppercase()
            val reasoning = resultJson.optString("reasoning", "Tidak ada alasan.")
            val slPoints = resultJson.optInt("slPoints", 0)
            val tpPoints = resultJson.optInt("tpPoints", 0)
            val confidence = resultJson.optDouble("confidence", 0.5).toFloat()
            val isRisky = resultJson.optBoolean("isRisky", true)

            if (decision != "BUY" && decision != "SELL" && decision != "WAIT") {
                return GroqAnalysisResult(decision = "WAIT", reasoning = "Keputusan tidak valid: $decision")
            }

            return GroqAnalysisResult(
                decision = decision, reasoning = reasoning, isRisky = isRisky,
                lotSize = "MT5",
                slPoints = slPoints.coerceIn(0, 5000),
                tpPoints = tpPoints.coerceIn(0, 10000),
                confidence = confidence.coerceIn(0f, 1f)
            )
        } catch (e: Exception) {
            return GroqAnalysisResult(decision = "WAIT", reasoning = "Error parsing: ${e.message}")
        }
    }

    // ═══ BITMAP → BASE64 ═══
    fun bitmapToBase64Optimized(bitmap: Bitmap): String {
        return try {
            val maxSize = 1024
            val scaled = if (bitmap.width > maxSize || bitmap.height > maxSize) {
                val ratio = minOf(maxSize.toFloat() / bitmap.width, maxSize.toFloat() / bitmap.height)
                Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt(), (bitmap.height * ratio).toInt(), true)
            } else bitmap

            val outputStream = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 80, outputStream)
            val bytes = outputStream.toByteArray()
            outputStream.close()
            if (scaled !== bitmap) scaled.recycle()
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        } catch (e: Exception) { "" }
    }

    // ═══ SIMPLE COMMAND PARSER ═══
    suspend fun parseCommand(context: Context, userMessage: String, systemState: String): String = withContext(Dispatchers.IO) {
        if (isCircuitOpen()) return@withContext "Sistem sedang sibuk. Coba lagi nanti."

        val apiKey = try {
            SecurePrefs.getGroqApiKey(context)
        } catch (_: Exception) {
            context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)
                .getString("GROQ_API_KEY", "") ?: ""
        }

        if (apiKey.isBlank()) return@withContext "API Key belum diisi."

        try {
            val messagesArray = JSONArray()
            messagesArray.put(JSONObject().apply {
                put("role", "system")
                put("content", "Anda adalah Sentinel X. Jawab singkat dan jelas dalam Bahasa Indonesia.\n\nState: $systemState")
            })
            messagesArray.put(JSONObject().apply {
                put("role", "user")
                put("content", userMessage)
            })

            val requestBody = JSONObject().apply {
                put("model", MODEL_FAST)
                put("messages", messagesArray)
                put("temperature", 0.5)
                put("max_tokens", 512)
            }.toString()

            val request = Request.Builder()
                .url(API_URL)
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Content-Type", "application/json")
                .post(requestBody.toRequestBody("application/json".toMediaType()))
                .build()

            val response = client.newCall(request).execute()
            if (!response.isSuccessful) {
                response.close()
                recordFailure()
                return@withContext "Gagal memproses perintah."
            }

            val body = response.body?.string()
            response.close()

            val json = JSONObject(body ?: "{}")
            val content = json.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content", "")
                ?: ""

            recordSuccess()
            content.ifBlank { "Tidak ada response." }
        } catch (e: Exception) {
            recordFailure()
            "Error: ${e.message}"
        }
    }
}
