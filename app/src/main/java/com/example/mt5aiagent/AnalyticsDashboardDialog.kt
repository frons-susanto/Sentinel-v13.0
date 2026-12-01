package com.example.mt5aiagent

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

object AnalyticsDashboardDialog {
    fun show(context: Context, db: AppDatabase) {
        // ✅ FIX: AppCompatActivity = LifecycleOwner (android.app.Activity BUKAN)
        val activity = context as? AppCompatActivity ?: return
        if (activity.isFinishing || activity.isDestroyed) return

        activity.lifecycleScope.launch {
            try {
                val trades = withContext(Dispatchers.IO) { db.masterDao().getClosedTrades(500) }
                val stats = withContext(Dispatchers.IO) { PerformanceAnalyzer.analyze(trades) }
                val rules = withContext(Dispatchers.IO) {
                    try { db.masterDao().getActiveBehavioralRules() } catch (_: Exception) { emptyList<BehavioralRule>() }
                }
                val training = withContext(Dispatchers.IO) {
                    try { db.masterDao().getAllTrainingExamples() } catch (_: Exception) { emptyList<TrainingExample>() }
                }
                val manualObs = withContext(Dispatchers.IO) {
                    try { db.masterDao().getClosedManualObservations(100) } catch (_: Exception) { emptyList<ManualTradeObservation>() }
                }

                if (activity.isFinishing || activity.isDestroyed) return@launch

                val layout = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(40, 20, 40, 20)
                }

                layout.addView(TextView(activity).apply {
                    text = "📈 ANALYTICS V12.0"
                    textSize = 14f
                    setTextColor(Color.parseColor("#2196F3"))
                    setTypeface(null, Typeface.BOLD)
                })

                if (stats != null) {
                    layout.addView(TextView(activity).apply {
                        text = "\n═══ PERFORMANCE ═══\n" +
                               "• Total Trades: ${stats.totalTrades}\n" +
                               "• Win Rate: ${String.format(Locale.US, "%.1f", stats.winRate)}%\n" +
                               "• Avg Win: ${String.format(Locale.US, "%.0f", stats.avgWin)} pts\n" +
                               "• Avg Loss: ${String.format(Locale.US, "%.0f", stats.avgLoss)} pts\n" +
                               "• Expectancy: ${String.format(Locale.US, "%.1f", stats.expectancy)} pts\n" +
                               "• Profit Factor: ${String.format(Locale.US, "%.2f", stats.profitFactor)}\n" +
                               "• Best Setup: ${stats.bestSetup}\n" +
                               "• Worst Setup: ${stats.worstSetup}"
                        textSize = 11f
                        setTextColor(Color.WHITE)
                        typeface = Typeface.MONOSPACE
                    })
                } else {
                    layout.addView(TextView(activity).apply {
                        text = "\n📊 Belum cukup data (min 5 closed trades)"
                        textSize = 11f
                        setTextColor(Color.GRAY)
                    })
                }

                layout.addView(TextView(activity).apply {
                    text = "\n═══ LEARNING ═══\n" +
                           "• Behavioral Rules: ${rules.size}\n" +
                           "• Training Examples: ${training.size}\n" +
                           "• Manual Observations: ${manualObs.size}"
                    textSize = 11f
                    setTextColor(Color.parseColor("#FFD54F"))
                    setPadding(0, 8, 0, 8)
                })

                if (rules.isNotEmpty()) {
                    layout.addView(TextView(activity).apply {
                        text = "═══ TOP RULES ═══"
                        textSize = 11f
                        setTextColor(Color.parseColor("#00BCD4"))
                    })
                    rules.take(5).forEach { rule ->
                        val icon = if (rule.winRate >= 0.6f) "🟢" else if (rule.winRate < 0.4f) "🔴" else "🟡"
                        layout.addView(TextView(activity).apply {
                            text = "$icon ${rule.description} (WR ${(rule.winRate * 100).toInt()}%, n=${rule.sampleCount})"
                            textSize = 10f
                            setTextColor(Color.parseColor("#B0BEC5"))
                        })
                    }
                }

                val scroll = ScrollView(activity).apply { addView(layout) }
                AlertDialog.Builder(activity)
                    .setTitle("📈 Analytics Dashboard")
                    .setView(scroll)
                    .setPositiveButton("Tutup", null)
                    .show()

            } catch (e: Exception) {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    Toast.makeText(activity, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
