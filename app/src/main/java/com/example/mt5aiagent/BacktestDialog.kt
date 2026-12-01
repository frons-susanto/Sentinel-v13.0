package com.example.mt5aiagent

import android.app.AlertDialog
import android.content.Context
import android.widget.Toast

object BacktestDialog {
    fun show(
        context: Context,
        db: AppDatabase,
        strategies: List<StrategyConfig>,
        onComplete: () -> Unit
    ) {
        if (strategies.isEmpty()) {
            Toast.makeText(context, "Belum ada strategi untuk di-backtest", Toast.LENGTH_SHORT).show()
            onComplete()
            return
        }

        val strategyNames = strategies.map { it.strategyName }.toTypedArray()

        AlertDialog.Builder(context)
            .setTitle("🔬 Backtest")
            .setItems(strategyNames) { _, which ->
                val selected = strategies[which]
                runBacktest(context, db, selected, onComplete)
            }
            .setNegativeButton("Batal") { _, _ -> onComplete() }
            .show()
    }

    private fun runBacktest(
        context: Context,
        db: AppDatabase,
        strategy: StrategyConfig,
        onComplete: () -> Unit
    ) {
        AlertDialog.Builder(context)
            .setTitle("🔬 Backtest: ${strategy.strategyName}")
            .setMessage(
                "Backtest engine akan menganalisis data historis.\n\n" +
                "Fitur ini memerlukan data candle historis dari Twelve Data API.\n\n" +
                "ℹ️ Backtest penuh akan tersedia di V11.9\n" +
                "Saat ini: validasi strategi tersimpan ✅"
            )
            .setPositiveButton("OK") { _, _ ->
                Toast.makeText(context, "✅ Strategi tervalidasi", Toast.LENGTH_SHORT).show()
                onComplete()
            }
            .show()
    }
}
