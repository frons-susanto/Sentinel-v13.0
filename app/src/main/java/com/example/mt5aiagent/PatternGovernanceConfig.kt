package com.example.mt5aiagent

import android.content.Context

object PatternGovernanceConfig {
    private const val PREFS_NAME = "PatternGovernance"
    enum class Granularity { FULL, REGIME_ONLY, EMOTION_ONLY, AGGREGATE_ONLY }
    
    data class Config(
        val absMinSamples: Int, val absWrThreshold: Float, 
        val ctxMinSamples: Int, val ctxWrThreshold: Float, 
        val granularity: Granularity, val enablePreGroqBlock: Boolean, 
        val enableContextBlock: Boolean, val whitelist: List<String>, val blacklist: List<String>
    )
    
    private val DEFAULTS = Config(20, 0.30f, 10, 0.35f, Granularity.FULL, true, true, emptyList(), emptyList())

    fun load(context: Context): Config {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return Config(
            p.getInt("absMinSamples", DEFAULTS.absMinSamples), 
            p.getFloat("absWrThreshold", DEFAULTS.absWrThreshold), 
            p.getInt("ctxMinSamples", DEFAULTS.ctxMinSamples), 
            p.getFloat("ctxWrThreshold", DEFAULTS.ctxWrThreshold),
            try { Granularity.valueOf(p.getString("granularity", DEFAULTS.granularity.name) ?: DEFAULTS.granularity.name) } catch (_: Exception) { DEFAULTS.granularity },
            p.getBoolean("enablePreGroqBlock", DEFAULTS.enablePreGroqBlock), 
            p.getBoolean("enableContextBlock", DEFAULTS.enableContextBlock),
            p.getStringSet("whitelist", emptySet())?.toList() ?: emptyList(), 
            p.getStringSet("blacklist", emptySet())?.toList() ?: emptyList()
        )
    }

    fun save(context: Context, config: Config) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().apply {
            putInt("absMinSamples", config.absMinSamples); putFloat("absWrThreshold", config.absWrThreshold)
            putInt("ctxMinSamples", config.ctxMinSamples); putFloat("ctxWrThreshold", config.ctxWrThreshold)
            putString("granularity", config.granularity.name)
            putBoolean("enablePreGroqBlock", config.enablePreGroqBlock); putBoolean("enableContextBlock", config.enableContextBlock)
            putStringSet("whitelist", config.whitelist.toSet()); putStringSet("blacklist", config.blacklist.toSet())
        }.apply()
    }

    fun reset(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun isWhitelisted(context: Context, name: String): Boolean = load(context).whitelist.contains(name)
    fun isBlacklisted(context: Context, name: String): Boolean = load(context).blacklist.contains(name)

    fun toggleWhitelist(context: Context, name: String) {
        val c = load(context)
        save(context, c.copy(whitelist = if (c.whitelist.contains(name)) c.whitelist - name else c.whitelist + name, blacklist = c.blacklist - name))
    }
    fun toggleBlacklist(context: Context, name: String) {
        val c = load(context)
        save(context, c.copy(blacklist = if (c.blacklist.contains(name)) c.blacklist - name else c.blacklist + name, whitelist = c.whitelist - name))
    }
    fun getContextKey(regime: String, emotion: String, gran: Granularity): Pair<String, String> = when (gran) {
        Granularity.FULL -> regime to emotion
        Granularity.REGIME_ONLY -> regime to "ANY"
        Granularity.EMOTION_ONLY -> "ANY" to emotion
        Granularity.AGGREGATE_ONLY -> "ANY" to "ANY"
    }
}
