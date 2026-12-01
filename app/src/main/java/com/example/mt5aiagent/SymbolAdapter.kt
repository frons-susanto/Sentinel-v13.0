package com.example.mt5aiagent

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class SymbolAdapter(private val context: Context) {

    fun createSymbolRow(
        symbol: SymbolConfig,
        onActivate: () -> Unit,
        onDelete: () -> Unit
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(8, 10, 8, 10)
            setBackgroundColor(
                if (symbol.isActive) Color.parseColor("#1B5E20")
                else Color.parseColor("#2C2C2C")
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 4 }
        }

        val infoColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val activeBadge = if (symbol.isActive) "🟢 " else "⚪ "
        val typeIcon = when {
            symbol.isCrypto() -> "₿ "
            symbol.isMetal() -> "🥇 "
            symbol.isForex() -> "💱 "
            else -> "📊 "
        }

        // ✅ FIX UTAMA: 'displayName' adalah properti, bukan method getDisplayName().
        // orEmpty() aman untuk String maupun String?, ifBlank fallback ke symbolName.
        val display = symbol.displayName.orEmpty().ifBlank { symbol.symbolName }

        infoColumn.addView(TextView(context).apply {
            text = "$activeBadge$typeIcon$display"
            textSize = 13f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
        })

        infoColumn.addView(TextView(context).apply {
            text = "${symbol.symbolName} | ${symbol.getPipLabel()}"
            textSize = 10f
            setTextColor(Color.parseColor("#B0BEC5"))
        })

        row.addView(infoColumn)

        if (!symbol.isActive) {
            val btnActivate = Button(context).apply {
                text = "▶️"
                textSize = 14f
                setPadding(0, 0, 0, 0)
                backgroundTintList = android.content.res.ColorStateList.valueOf(
                    Color.parseColor("#4CAF50")
                )
                layoutParams = LinearLayout.LayoutParams(80, 80).apply { marginEnd = 4 }
                setOnClickListener { onActivate() }
            }
            row.addView(btnActivate)
        }

        val btnDelete = Button(context).apply {
            text = "🗑️"
            textSize = 14f
            setPadding(0, 0, 0, 0)
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                Color.parseColor("#D32F2F")
            )
            layoutParams = LinearLayout.LayoutParams(80, 80)
            setOnClickListener { onDelete() }
        }
        row.addView(btnDelete)

        return row
    }
}
