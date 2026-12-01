package com.example.mt5aiagent

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object PatternStatsDialog {
    private var currentDialog: AlertDialog? = null

    fun dismissAll() {
        try { currentDialog?.dismiss() } catch (_: Exception) { }
        currentDialog = null
    }

    fun show(context: Context, db: AppDatabase, scope: CoroutineScope? = null) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val agg = PatternMemoryTracker.getAllStats(context)
                val ctxStats = PatternMemoryTracker.getAllContextStats(context)
                val cfg = PatternGovernanceConfig.load(context)

                withContext(Dispatchers.Main) {
                    if (context is Activity && (context.isFinishing || context.isDestroyed)) return@withContext

                    val layout = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(40, 20, 40, 20)
                    }

                    layout.addView(TextView(context).apply {
                        text = "🎯 PATTERN ACCURACY V11.7"
                        textSize = 14f
                        setTextColor(Color.parseColor("#00BCD4"))
                        setTypeface(null, Typeface.BOLD)
                    })

                    layout.addView(TextView(context).apply {
                        text = "\nTotal Patterns: ${agg.size}\nTotal Contexts: ${ctxStats.size}"
                        textSize = 11f
                        setTextColor(Color.parseColor("#B0BEC5"))
                        setPadding(0, 8, 0, 8)
                    })

                    layout.addView(TextView(context).apply {
                        text = "═══ AGGREGATE ═══"
                        textSize = 12f
                        setTextColor(Color.parseColor("#FFD54F"))
                        setPadding(0, 8, 0, 4)
                    })

                    if (agg.isEmpty()) {
                        layout.addView(TextView(context).apply {
                            text = "Belum ada data trade"
                            textSize = 11f
                            setTextColor(Color.GRAY)
                        })
                    } else {
                        agg.take(10).forEach { s ->
                            val wrColor = when {
                                s.winRate >= 0.6f -> Color.parseColor("#00E676")
                                s.winRate < 0.4f -> Color.parseColor("#FF5252")
                                else -> Color.parseColor("#FFD54F")
                            }
                            layout.addView(TextView(context).apply {
                                text = "${s.name}: WR ${(s.winRate * 100).toInt()}% (${s.wins}W/${s.losses}L)"
                                textSize = 11f
                                setTextColor(wrColor)
                                typeface = Typeface.MONOSPACE
                                setPadding(0, 2, 0, 2)
                            })
                        }
                    }

                    val scroll = ScrollView(context).apply { addView(layout) }
                    currentDialog = AlertDialog.Builder(context)
                        .setTitle("🎯 Pattern Stats")
                        .setView(scroll)
                        .setPositiveButton("Tutup", null)
                        .setNegativeButton("Reset Data") { _, _ ->
                            AutoDisableManager.reset(context)
                            Toast.makeText(context, "✅ Reset", Toast.LENGTH_SHORT).show()
                        }
                        .show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
