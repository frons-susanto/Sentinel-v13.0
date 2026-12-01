package com.example.mt5aiagent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

object HistoricalDataLoader {
    private val client = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private data class CacheEntry(val candles: List<Candle>, val fetchedAt: Long)
    private val cache = mutableMapOf<String, CacheEntry>()
    private const val CACHE_TTL_MS = 15 * 60 * 1000L
    data class FetchResult(val candles: List<Candle>, val error: String? = null)

    suspend fun fetch(context: Context, symbol: String = "XAU/USD", interval: String = "15min", outputSize: Int = 500): FetchResult = withContext(Dispatchers.IO) {
        val cacheKey = "$symbol-$interval-$outputSize"
        val cached = cache[cacheKey]
        if (cached != null && System.currentTimeMillis() - cached.fetchedAt < CACHE_TTL_MS) return@withContext FetchResult(cached.candles)
        
        val apiKey = context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE).getString("TWELVE_DATA_KEY", "") ?: ""
        if (apiKey.isEmpty()) return@withContext FetchResult(emptyList(), "Twelve Data API key kosong.")
        
        try {
            val url = "https://api.twelvedata.com/time_series?symbol=$symbol&interval=$interval&outputsize=$outputSize&apikey=$apiKey&order=ASC"
            val response = client.newCall(Request.Builder().url(url).build()).execute()
            val body = response.body?.string() ?: ""
            if (!response.isSuccessful) return@withContext FetchResult(emptyList(), "HTTP ${response.code}")
            
            val json = JSONObject(body)
            if (json.optString("status") == "error") return@withContext FetchResult(emptyList(), "API: ${json.optString("message")}")
            
            val values = json.optJSONArray("values") ?: return@withContext FetchResult(emptyList(), "No data")
            val candles = mutableListOf<Candle>()
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            
            for (i in 0 until values.length()) {
                val v = values.getJSONObject(i)
                val ts = try { fmt.parse(v.getString("datetime"))?.time ?: continue } catch (e: Exception) { continue }
                val o = v.optString("open").toDoubleOrNull() ?: continue
                val h = v.optString("high").toDoubleOrNull() ?: continue
                val l = v.optString("low").toDoubleOrNull() ?: continue
                val c = v.optString("close").toDoubleOrNull() ?: continue
                candles.add(Candle(ts, o, h, l, c, v.optString("volume", "0").toDoubleOrNull() ?: 0.0))
            }
            if (candles.isEmpty()) return@withContext FetchResult(emptyList(), "No valid candles")
            cache[cacheKey] = CacheEntry(candles, System.currentTimeMillis())
            FetchResult(candles)
        } catch (e: Exception) { FetchResult(emptyList(), "Error: ${e.message}") }
    }
    fun clearCache() { cache.clear() }
}
