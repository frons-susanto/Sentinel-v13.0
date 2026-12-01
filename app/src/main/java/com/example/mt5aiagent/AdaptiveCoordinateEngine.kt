package com.example.mt5aiagent

import android.accessibilityservice.AccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AdaptiveCoordinateEngine(
    private val service: AccessibilityService,
    private val db: AppDatabase
) {
    /**
     * Cari elemen di layar berdasarkan key training.
     * Untuk V11.8: pakai koordinat yang sudah di-training (static).
     * V11.9: adaptive search via UI tree.
     */
    suspend fun findElement(pkg: String, key: String, fallback: String): Any? =
        withContext(Dispatchers.IO) {
            try {
                val prefs = service.getSharedPreferences("MT5Coordinates", android.content.Context.MODE_PRIVATE)
                val jsonStr = prefs.getString("${pkg}_${key}", null)
                if (jsonStr != null) {
                    val json = org.json.JSONObject(jsonStr)
                    val x = json.getInt("x")
                    val y = json.getInt("y")
                    return@withContext Pair(x, y)
                }
                // Fallback: tidak ada training → null
                null
            } catch (_: Exception) {
                null
            }
        }

    fun hasCoordinates(pkg: String, key: String): Boolean {
        val prefs = service.getSharedPreferences("MT5Coordinates", android.content.Context.MODE_PRIVATE)
        return prefs.contains("${pkg}_${key}")
    }

    fun clearCoordinates(pkg: String, key: String) {
        val prefs = service.getSharedPreferences("MT5Coordinates", android.content.Context.MODE_PRIVATE)
        prefs.edit().remove("${pkg}_$key").apply()
    }
}
