package com.example.mt5aiagent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit

object EconomicNewsFetcher {
    data class NewsEvent(
        val title: String,
        val country: String,
        val impact: String,
        val timeMillis: Long?,
        val rawTime: String,
        val rawDate: String
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    @Volatile private var cachedRawBody: String? = null
    @Volatile private var lastFetchTime = 0L
    private val cacheTtl = 4 * 60 * 60 * 1000L

    private suspend fun fetchRaw(): String? {
        val now = System.currentTimeMillis()
        if (cachedRawBody != null && now - lastFetchTime < cacheTtl) return cachedRawBody
        return withContext(Dispatchers.IO) {
            try {
                val response = client.newCall(
                    Request.Builder()
                        .url("https://nfs.faireconomy.media/ff_calendar_thisweek.json")
                        .build()
                ).execute()
                val body = response.body?.string()
                if (response.isSuccessful && !body.isNullOrEmpty()) {
                    cachedRawBody = body
                    lastFetchTime = now
                    body
                } else null
            } catch (e: Exception) {
                cachedRawBody
            }
        }
    }

    suspend fun getTodayHighImpactNews(): String {
        val body = fetchRaw() ?: return "Gagal memuat berita."
        return withContext(Dispatchers.IO) {
            try {
                val arr = JSONArray(body)
                val sb = StringBuilder()
                val todayStr = SimpleDateFormat("MM-dd-yyyy", Locale.US).format(Date())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    if (obj.optString("date").contains(todayStr, true)
                        && obj.optString("impact") == "High"
                        && listOf("USD", "EUR", "GBP").contains(obj.optString("country"))
                    ) {
                        sb.append("- [${obj.optString("time", "N/A")}] ${obj.optString("country")}: ${obj.optString("title")}\n")
                    }
                }
                if (sb.isEmpty()) "Aman: Tidak ada berita High Impact." else "BERITA HIGH IMPACT:\n$sb"
            } catch (e: Exception) {
                "Gagal memuat berita."
            }
        }
    }

    // ═══ FIX: Fungsi getUpcomingEvents() yang dibutuhkan NewsPauseManager ═══
    suspend fun getUpcomingEvents(): List<NewsEvent> {
        val body = fetchRaw() ?: return emptyList()
        return withContext(Dispatchers.IO) {
            try {
                val arr = JSONArray(body)
                val events = mutableListOf<NewsEvent>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val title = obj.optString("title", "")
                    val country = obj.optString("country", "")
                    val impact = obj.optString("impact", "")
                    val dateStr = obj.optString("date", "")
                    val timeStr = obj.optString("time", "")
                    if (title.isBlank() || country.isBlank()) continue
                    events.add(NewsEvent(title, country, impact, null, timeStr, dateStr))
                }
                events
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    fun clearCache() {
        cachedRawBody = null
        lastFetchTime = 0L
    }
}
