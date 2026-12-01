package com.example.mt5aiagent

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

object ManualTradeDashboardDialog {
    private val activeDialogs = CopyOnWriteArrayList<AlertDialog>()
    fun dismissAll() { val copy = activeDialogs.toList(); activeDialogs.clear(); copy.forEach { try { it.dismiss() } catch (_: Exception) {} } }

    fun show(context: Context, db: AppDatabase) {
        if (!isSafe(context)) return
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val rules = db.masterDao().getActiveBehavioralRules()
                val obsCount = db.masterDao().getClosedManualObservationCount()
                val openObs = db.masterDao().getOpenManualObservations()
                // ✅ FIX #1: getRecentManualObservations tidak ada di DAO —
                //    gabungkan open + closed, urutkan terbaru, ambil 10
                val recentObs = (openObs + db.masterDao().getClosedManualObservations(10))
                    .sortedByDescending { it.timestamp }
                    .take(10)
                withContext(Dispatchers.Main) { if (!isSafe(context)) return@withContext; buildUI(context, db, rules, obsCount, openObs.size, recentObs) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { }
        }
    }

    private fun buildUI(context: Context, db: AppDatabase, rules: List<BehavioralRule>, closedCount: Int, openCount: Int, recentObs: List<ManualTradeObservation>) {
        val layout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 20) }
        fun addHeader(text: String, color: String = "#00BCD4") { layout.addView(TextView(context).apply { this.text = text; textSize = 13f; setTextColor(Color.parseColor(color)); setTypeface(null, Typeface.BOLD); setPadding(0, 16, 0, 8) }) }

        layout.addView(TextView(context).apply { text = "🧠 OWNER TRADING PROFILE"; textSize = 16f; setTextColor(Color.parseColor("#FF9800")); setTypeface(null, Typeface.BOLD) })
        layout.addView(TextView(context).apply { text = "Closed: $closedCount | Open: $openCount"; textSize = 11f; setTextColor(Color.parseColor("#B0BEC5")); setPadding(0, 4, 0, 4) })

        addHeader("📜 BEHAVIORAL RULES (Derived)")
        if (rules.isEmpty()) { layout.addView(TextView(context).apply { text = "Belum ada rule."; textSize = 11f; setTextColor(Color.GRAY) }) }
        else {
            rules.forEach { rule ->
                val row = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(8, 8, 8, 8); setBackgroundColor(Color.parseColor("#1E1E1E")); layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 8 } }
                val wrColor = if (rule.winRate >= 0.5f) Color.parseColor("#00E676") else Color.parseColor("#FF5252")
                val typeTag = if (rule.ruleType == "ENTRY_BUY") "🟢 BUY" else "🔴 SELL"
                row.addView(TextView(context).apply { text = "$typeTag | WR ${(rule.winRate * 100).toInt()}% (${rule.sampleCount} trades)"; textSize = 12f; setTextColor(wrColor); setTypeface(null, Typeface.BOLD) })
                row.addView(TextView(context).apply { text = rule.description; textSize = 10f; setTextColor(Color.WHITE); setPadding(0, 4, 0, 4) })
                try { val json = JSONObject(rule.conditionsJson); row.addView(TextView(context).apply { text = "Cond: RSI~${json.optString("rsiH1Target")} | Stoch~${json.optString("stochKTarget")} | Regime: ${json.optString("regime")}"; textSize = 9f; setTextColor(Color.parseColor("#9E9E9E")); typeface = Typeface.MONOSPACE }) } catch (_: Exception) {}
                layout.addView(row)
            }
        }

        addHeader("📓 RECENT OBSERVATIONS")
        if (recentObs.isEmpty()) { layout.addView(TextView(context).apply { text = "Belum ada observasi."; textSize = 11f; setTextColor(Color.GRAY) }) }
        else {
            recentObs.forEach { obs ->
                val row = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(8, 6, 8, 6); setBackgroundColor(if (obs.outcome == null) Color.parseColor("#2C2C2C") else Color.parseColor("#1A1A1A")); layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 4 } }
                val side = if (obs.decision == "BUY") "🟢 BUY" else "🔴 SELL"; val status = when (obs.outcome) { "WIN" -> "✅ WIN (${obs.pnlPoints}pts)"; "LOSS" -> "❌ LOSS (${obs.pnlPoints}pts)"; "BE" -> "⚪ BE"; else -> "⏳ OPEN" }
                val statusColor = when (obs.outcome) { "WIN" -> Color.parseColor("#00E676"); "LOSS" -> Color.parseColor("#FF5252"); else -> Color.parseColor("#FFD54F") }
                // ✅ FIX #2: field 'linkedPositionId' tidak ada di entity ManualTradeObservation —
                //    tampilan hedge-link dinonaktifkan (aktifkan kembali setelah migrasi skema)
                val hedgeStr = ""
                row.addView(TextView(context).apply { text = "$side @${String.format(Locale.US, "%.2f", obs.entryPrice)}$hedgeStr"; textSize = 11f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD) })
                row.addView(TextView(context).apply { text = "$status | Regime: ${obs.regime} | Stoch: ${String.format(Locale.US, "%.1f", obs.stochK ?: 0.0)}"; textSize = 9f; setTextColor(statusColor); setPadding(0, 2, 0, 0) })
                layout.addView(row)
            }
        }

        val scroll = ScrollView(context).apply { addView(layout) }
        val dialog = AlertDialog.Builder(context).setTitle("🧠 Trading Profile").setView(scroll).setPositiveButton("Tutup", null)
            .setNeutralButton("🔄 Derive Now") { _, _ ->
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        BehavioralPatternDeriver.deriveRules(context, db) { }
                        withContext(Dispatchers.Main) { dismissAll(); show(context, db) }
                    } catch (_: Exception) {}
                }
            }.create()
        dialog.show(); activeDialogs.add(dialog)
    }
    private fun isSafe(context: Context): Boolean { val activity = context as? Activity ?: return true; return !activity.isFinishing && !activity.isDestroyed }
}
