package com.example.mt5aiagent

import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ManualTradingActivity : AppCompatActivity() {
    private lateinit var db: AppDatabase
    private lateinit var tvList: TextView
    private lateinit var etReason: EditText
    private var lastDetectedTradeId: Long = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_manual_trading)

        db = AppDatabase.getDatabase(this)
        tvList = findViewById(R.id.tvManualTradeList)
        etReason = findViewById(R.id.etOverrideReason)

        findViewById<Button>(R.id.btnScanManualTrade).setOnClickListener { scanManualTrades() }
        findViewById<Button>(R.id.btnSubmitOverride).setOnClickListener { submitOverride() }
    }

    private fun scanManualTrades() {
        lifecycleScope.launch {
            try {
                val openObs = withContext(Dispatchers.IO) { db.masterDao().getOpenManualObservations() }
                if (openObs.isEmpty()) {
                    tvList.text = "Tidak ada trade manual yang terbuka."
                    return@launch
                }
                lastDetectedTradeId = openObs.first().id
                val sb = StringBuilder()
                openObs.forEach { obs ->
                    sb.append("ID: ${obs.id} | ${obs.decision} @ ${obs.entryPrice}\n")
                    sb.append("Status: ${obs.outcome ?: "OPEN"}\n")
                    sb.append("Regime: ${obs.regime ?: "UNKNOWN"}\n")
                    sb.append("Catatan: ${obs.notes.ifBlank { "(kosong)" }}\n\n")
                }
                tvList.text = sb.toString()
                Toast.makeText(this@ManualTradingActivity, "Trade terdeteksi: ${openObs.size}", Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { tvList.text = "Error: ${e.message}" }
        }
    }

    private fun submitOverride() {
        val reason = etReason.text.toString().trim()
        if (reason.isEmpty()) { Toast.makeText(this, "Isi alasan terlebih dahulu", Toast.LENGTH_SHORT).show(); return }
        if (lastDetectedTradeId == 0L) { Toast.makeText(this, "Scan trade dulu", Toast.LENGTH_SHORT).show(); return }

        lifecycleScope.launch {
            try {
                val obs = withContext(Dispatchers.IO) { db.masterDao().getManualObservationById(lastDetectedTradeId) }
                if (obs != null) {
                    SymbioticFeedbackEngine.recordUserOverride(
                        context = this@ManualTradingActivity, db = db,
                        observationId = lastDetectedTradeId, action = obs.decision,
                        regime = obs.regime ?: "UNKNOWN", rsi = obs.rsiH1 ?: 50.0,
                        userReason = reason,
                        onLog = { msg -> runOnUiThread { tvList.append("\n$msg") } }
                    )
                    Toast.makeText(this@ManualTradingActivity, "✅ Alasan diajarkan ke RL!", Toast.LENGTH_SHORT).show()
                    etReason.text.clear()
                } else Toast.makeText(this@ManualTradingActivity, "Trade tidak ditemukan", Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { Toast.makeText(this@ManualTradingActivity, "Error: ${e.message}", Toast.LENGTH_SHORT).show() }
        }
    }
}
