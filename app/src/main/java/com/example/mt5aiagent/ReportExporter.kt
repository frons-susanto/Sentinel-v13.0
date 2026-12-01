package com.example.mt5aiagent

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.*

object ReportExporter {

    suspend fun exportTradesToCsv(context: Context, db: AppDatabase): File? = withContext(Dispatchers.IO) {
        try {
            val trades = db.masterDao().getClosedTrades(10000)
            if (trades.isEmpty()) return@withContext null

            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val file = File(context.cacheDir, "sentinel_trades_$timestamp.csv")

            FileWriter(file).use { w ->
                w.appendLine("id,datetime,decision,lot,entry,sl,tp,outcome,pnl,regime,emotion,strategy")
                val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                for (t in trades) {
                    w.appendLine(listOf(
                        t.id, sdf.format(Date(t.timestamp)), t.decision, t.lotSize,
                        t.entryPrice, t.slPrice, t.tpPrice, t.outcome ?: "",
                        t.pnlPoints ?: 0, t.regime, t.emotionAtEntry, t.strategyName
                    ).joinToString(","))
                }
            }
            return@withContext file
        } catch (e: Exception) { null }
    }

    suspend fun exportObservationsToCsv(context: Context, db: AppDatabase): File? = withContext(Dispatchers.IO) {
        try {
            val obs = db.masterDao().getClosedManualObservations(10000)
            if (obs.isEmpty()) return@withContext null

            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val file = File(context.cacheDir, "sentinel_manual_obs_$timestamp.csv")

            FileWriter(file).use { w ->
                w.appendLine("id,datetime,decision,entry,lot,symbol,regime,rsi_h1,emotion,outcome,pnl")
                val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                for (o in obs) {
                    w.appendLine(listOf(
                        o.id, sdf.format(Date(o.timestamp)), o.decision, o.entryPrice,
                        o.lotSize, o.symbol, o.regime ?: "", String.format(Locale.US, "%.1f", o.rsiH1 ?: 0.0),
                        o.emotion ?: "", o.outcome ?: "", o.pnlPoints ?: 0
                    ).joinToString(","))
                }
            }
            return@withContext file
        } catch (e: Exception) { null }
    }

    suspend fun exportPatternStatsToCsv(context: Context): File? = withContext(Dispatchers.IO) {
        try {
            val stats = PatternMemoryTracker.getAllStats(context)
            if (stats.isEmpty()) return@withContext null

            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val file = File(context.cacheDir, "sentinel_patterns_$timestamp.csv")

            FileWriter(file).use { w ->
                w.appendLine("name,direction,total,wins,losses,win_rate")
                for (s in stats) {
                    w.appendLine(listOf(
                        "\"${s.name}\"", s.direction, s.total, s.wins, s.losses,
                        String.format(Locale.US, "%.3f", s.winRate)
                    ).joinToString(","))
                }
            }
            return@withContext file
        } catch (e: Exception) { null }
    }

    suspend fun exportRulesToCsv(context: Context, db: AppDatabase): File? = withContext(Dispatchers.IO) {
        try {
            val rules = db.masterDao().getActiveBehavioralRules()
            if (rules.isEmpty()) return@withContext null

            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val file = File(context.cacheDir, "sentinel_rules_$timestamp.csv")

            FileWriter(file).use { w ->
                w.appendLine("id,rule_type,description,win_rate,samples,confidence,active")
                for (r in rules) {
                    w.appendLine(listOf(
                        r.id, r.ruleType, "\"${r.description.replace("\"", "\"\"")}\"",
                        String.format(Locale.US, "%.3f", r.winRate), r.sampleCount,
                        String.format(Locale.US, "%.2f", r.confidence),
                        r.enabled // ✅ FIX UTAMA: kolom DAO = 'enabled', bukan 'isActive'
                    ).joinToString(","))
                }
            }
            return@withContext file
        } catch (e: Exception) { null }
    }

    fun shareFile(context: Context, file: File, subject: String = "Sentinel X Export") {
        try {
            val uri = FileProvider.getUriForFile(
                context, "${context.packageName}.fileprovider", file
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/csv"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, subject)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, "Share $subject")
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        } catch (_: Exception) { }
    }
}
