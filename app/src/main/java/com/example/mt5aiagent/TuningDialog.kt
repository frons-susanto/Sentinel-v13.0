package com.example.mt5aiagent

import android.app.AlertDialog
import android.content.Context
import android.widget.Toast

object TuningDialog {
    fun show(context: Context, db: AppDatabase, strategy: StrategyConfig?, onSave: () -> Unit) {
        AlertDialog.Builder(context)
            .setTitle("🎛️ Tuning")
            .setMessage("Tuning untuk: ${strategy?.strategyName ?: "Default"}\n(Fitur Tuning lanjutan di V11.8)")
            .setPositiveButton("OK", null)
            .show()
    }
}
