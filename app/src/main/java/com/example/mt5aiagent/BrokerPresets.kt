package com.example.mt5aiagent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object BrokerPresets {
    data class BrokerPreset(
        val displayName: String,
        val packageName: String,
        val recommendedRole: String
    )

    private const val PREFS_NAME = "BrokerPresetsPrefs"
    private const val KEY_PRESETS = "presets_json"

    private val defaultPresets = listOf(
        BrokerPreset("MetaTrader 5", "net.metaquotes.metatrader5", "MASTER"),
        BrokerPreset("MetaTrader 4", "net.metaquotes.metatrader4", "SLAVE"),
        BrokerPreset("Exness", "com.exness.android", "SLAVE"),
        BrokerPreset("Finex", "com.finex.trade", "SLAVE"),
        BrokerPreset("OctaFX", "com.octafx.trader", "SLAVE"),
        BrokerPreset("XM", "com.xm.trading", "SLAVE"),
        BrokerPreset("FBS", "com.fbs.trader", "SLAVE"),
        BrokerPreset("Tickmill", "com.tickmill.trader", "SLAVE"),
        BrokerPreset("IC Markets", "com.icmarkets.trader", "SLAVE"),
        BrokerPreset("Pepperstone", "com.pepperstone.trader", "SLAVE")
    )

    fun getValidPresets(context: Context): List<BrokerPreset> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(KEY_PRESETS, null)
        if (jsonStr == null) return defaultPresets
        return try {
            val arr = JSONArray(jsonStr)
            val list = mutableListOf<BrokerPreset>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    BrokerPreset(
                        obj.optString("displayName", ""),
                        obj.optString("packageName", ""),
                        obj.optString("recommendedRole", "SLAVE")
                    )
                )
            }
            if (list.isEmpty()) defaultPresets else list
        } catch (_: Exception) {
            defaultPresets
        }
    }

    fun savePresets(context: Context, presets: List<BrokerPreset>) {
        try {
            val arr = JSONArray()
            presets.forEach { p ->
                arr.put(JSONObject().apply {
                    put("displayName", p.displayName)
                    put("packageName", p.packageName)
                    put("recommendedRole", p.recommendedRole)
                })
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_PRESETS, arr.toString()).apply()
        } catch (_: Exception) { }
    }

    fun addPreset(context: Context, newPreset: BrokerPreset): Boolean {
        val current = getValidPresets(context).toMutableList()
        if (current.any { it.packageName == newPreset.packageName }) return false
        current.add(newPreset)
        savePresets(context, current)
        return true
    }

    fun deletePreset(context: Context, packageName: String): Boolean {
        val current = getValidPresets(context).toMutableList()
        val removed = current.removeAll { it.packageName == packageName }
        if (removed) savePresets(context, current)
        return removed
    }

    fun updatePreset(context: Context, oldPackageName: String, updated: BrokerPreset): Boolean {
        val current = getValidPresets(context).toMutableList()
        val index = current.indexOfFirst { it.packageName == oldPackageName }
        if (index == -1) return false
        current[index] = updated
        savePresets(context, current)
        return true
    }

    fun resetToDefault(context: Context) {
        savePresets(context, defaultPresets)
    }
}
