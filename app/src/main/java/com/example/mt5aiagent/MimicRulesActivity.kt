package com.example.mt5aiagent

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MimicRulesActivity : AppCompatActivity() {

    private lateinit var tvTotalRules: TextView
    private lateinit var tvActiveRules: TextView
    private lateinit var tvAvgWinRate: TextView
    private lateinit var tvAvgConfidence: TextView
    private lateinit var tvFilterInfo: TextView
    private lateinit var tvMinConfidenceLabel: TextView
    private lateinit var containerRules: LinearLayout
    private lateinit var btnRefresh: Button
    private lateinit var btnClearAll: Button
    private lateinit var btnResetFilter: Button
    private lateinit var spinnerFilterSymbol: Spinner
    private lateinit var spinnerFilterRegime: Spinner
    private lateinit var spinnerFilterAction: Spinner
    private lateinit var spinnerFilterStatus: Spinner
    private lateinit var seekBarMinConfidence: SeekBar
    private lateinit var switchAutoExecute: Switch

    private var allRules: List<MimicTradingEngine.MimicRule> = emptyList()
    private var filteredRules: List<MimicTradingEngine.MimicRule> = emptyList()
    private var selectedSymbol = ALL
    private var selectedRegime = ALL
    private var selectedAction = ALL
    private var selectedStatus = ALL
    private var minConfidencePercent = 0
    private var suppressSpinnerCallback = false

    companion object {
        private const val ALL = "ALL"
        private val REGIME_OPTIONS = listOf(ALL, "TREND_UP", "TREND_DOWN", "SIDEWAYS", "HIGH_VOLATILITY", "LOW_VOLATILITY", "UNKNOWN")
        private val ACTION_OPTIONS = listOf(ALL, "BUY", "SELL")
        private val STATUS_OPTIONS = listOf(ALL, "ACTIVE", "DISABLED", "EXPIRED")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_mimic_rules)
        MimicTradingEngine.init(applicationContext)
        bindViews(); setupStaticSpinners(); setupListeners(); loadRules()
    }

    private fun bindViews() {
        tvTotalRules = findViewById(R.id.tvTotalRules)
        tvActiveRules = findViewById(R.id.tvActiveRules)
        tvAvgWinRate = findViewById(R.id.tvAvgWinRate)
        tvAvgConfidence = findViewById(R.id.tvAvgConfidence)
        tvFilterInfo = findViewById(R.id.tvFilterInfo)
        tvMinConfidenceLabel = findViewById(R.id.tvMinConfidenceLabel)
        containerRules = findViewById(R.id.containerRules)
        btnRefresh = findViewById(R.id.btnRefresh)
        btnClearAll = findViewById(R.id.btnClearAll)
        btnResetFilter = findViewById(R.id.btnResetFilter)
        spinnerFilterSymbol = findViewById(R.id.spinnerFilterSymbol)
        spinnerFilterRegime = findViewById(R.id.spinnerFilterRegime)
        spinnerFilterAction = findViewById(R.id.spinnerFilterAction)
        spinnerFilterStatus = findViewById(R.id.spinnerFilterStatus)
        seekBarMinConfidence = findViewById(R.id.seekBarMinConfidence)
        switchAutoExecute = findViewById(R.id.switchAutoExecute)
    }

    private fun setupStaticSpinners() {
        attachSpinner(spinnerFilterRegime, REGIME_OPTIONS, selectedRegime) { selectedRegime = it; applyFilter() }
        attachSpinner(spinnerFilterAction, ACTION_OPTIONS, selectedAction) { selectedAction = it; applyFilter() }
        attachSpinner(spinnerFilterStatus, STATUS_OPTIONS, selectedStatus) { selectedStatus = it; applyFilter() }
        attachSpinner(spinnerFilterSymbol, listOf(ALL), ALL) { selectedSymbol = it; applyFilter() }
    }

    private fun attachSpinner(spinner: Spinner, options: List<String>, current: String, onSelected: (String) -> Unit) {
        val adapter = ArrayAdapter(this, R.layout.item_spinner_selected_dark, options).apply {
            setDropDownViewResource(R.layout.item_spinner_dropdown_dark)
        }
        suppressSpinnerCallback = true
        spinner.adapter = adapter
        spinner.setSelection(options.indexOf(current).let { if (it >= 0) it else 0 }, false)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressSpinnerCallback) return
                options.getOrNull(position)?.let(onSelected)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        spinner.post { suppressSpinnerCallback = false }
    }

    private fun setupListeners() {
        btnRefresh.setOnClickListener { loadRules() }
        btnClearAll.setOnClickListener { confirmClearAll() }
        btnResetFilter.setOnClickListener { resetFilters() }
        seekBarMinConfidence.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                minConfidencePercent = progress
                tvMinConfidenceLabel.text = String.format(Locale.US, "Min Confidence: %d%%", progress)
                if (fromUser) applyFilter()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) { applyFilter() }
        })
        switchAutoExecute.isChecked = MimicTradingEngine.autoExecuteEnabled
        switchAutoExecute.setOnCheckedChangeListener { _, checked ->
            MimicTradingEngine.autoExecuteEnabled = checked
            Toast.makeText(this, if (checked) "Auto-Execute Mimic AKTIF" else "Auto-Execute Mimic NONAKTIF", Toast.LENGTH_SHORT).show()
        }
    }

    private fun resetFilters() {
        selectedSymbol = ALL; selectedRegime = ALL; selectedAction = ALL; selectedStatus = ALL; minConfidencePercent = 0
        seekBarMinConfidence.progress = 0
        tvMinConfidenceLabel.text = "Min Confidence: 0%"
        setupStaticSpinners(); refreshSymbolSpinner(); applyFilter()
        Toast.makeText(this, "Filter direset", Toast.LENGTH_SHORT).show()
    }

    private fun loadRules() {
        lifecycleScope.launch {
            try {
                allRules = withContext(Dispatchers.IO) { MimicTradingEngine.getAllRules() }
                refreshSymbolSpinner(); updateStatistics(); applyFilter()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { Toast.makeText(this@MimicRulesActivity, "Load error: ${e.message}", Toast.LENGTH_SHORT).show() }
        }
    }

    private fun refreshSymbolSpinner() {
        val options = mutableListOf(ALL); options.addAll(allRules.map { it.symbol }.distinct().sorted())
        if (selectedSymbol != ALL && selectedSymbol !in options) selectedSymbol = ALL
        attachSpinner(spinnerFilterSymbol, options, selectedSymbol) { selectedSymbol = it; applyFilter() }
    }

    private fun applyFilter() {
        val threshold = minConfidencePercent / 100f
        filteredRules = allRules.filter { r ->
            (selectedSymbol == ALL || r.symbol == selectedSymbol) &&
            (selectedRegime == ALL || r.regime == selectedRegime) &&
            (selectedAction == ALL || r.action == selectedAction) &&
            when (selectedStatus) { "ACTIVE" -> r.isActive && !r.isExpired; "DISABLED" -> !r.isActive; "EXPIRED" -> r.isExpired; else -> true } &&
            r.confidence >= threshold
        }.sortedByDescending { it.confidence }
        renderRules(); renderFilterInfo()
    }

    private fun renderFilterInfo() {
        val active = mutableListOf<String>()
        if (selectedSymbol != ALL) active.add("Symbol=$selectedSymbol")
        if (selectedRegime != ALL) active.add("Regime=$selectedRegime")
        if (selectedAction != ALL) active.add("Action=$selectedAction")
        if (selectedStatus != ALL) active.add("Status=$selectedStatus")
        if (minConfidencePercent > 0) active.add("Conf>=$minConfidencePercent%")
        val desc = if (active.isEmpty()) "No filter" else active.joinToString(" | ")
        tvFilterInfo.text = String.format(Locale.US, "%s -> %d/%d rules", desc, filteredRules.size, allRules.size)
    }

    private fun updateStatistics() {
        val s = MimicTradingEngine.getStats()
        tvTotalRules.text = String.format(Locale.US, "Total: %d", s.totalRules)
        tvActiveRules.text = String.format(Locale.US, "Active: %d", s.activeRules)
        tvAvgWinRate.text = String.format(Locale.US, "WR: %.1f%%", s.avgWinRate * 100f)
        tvAvgConfidence.text = String.format(Locale.US, "Conf: %.1f%%", s.avgConfidence * 100f)
    }

    private fun renderRules() {
        containerRules.removeAllViews()
        if (filteredRules.isEmpty()) {
            containerRules.addView(TextView(this).apply {
                text = if (allRules.isEmpty()) "Belum ada mimic rule.\nLakukan trading manual (min 5 trade per pola)." else "Tidak ada rule yang cocok dengan filter."
                setTextColor(Color.parseColor("#B3B3B3")); textSize = 13f; gravity = Gravity.CENTER; setPadding(24, 64, 24, 64)
            })
            return
        }
        filteredRules.forEach { containerRules.addView(buildRuleCard(it)) }
    }

    private fun buildRuleCard(rule: MimicTradingEngine.MimicRule): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#1E1E1E")); setPadding(20, 20, 20, 20)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 6, 0, 6) }
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply { text = rule.symbol; setTextColor(Color.WHITE); textSize = 16f; setPadding(0, 0, 10, 0) })
        header.addView(TextView(this).apply {
            text = rule.action; textSize = 12f; setPadding(10, 4, 10, 4)
            if (rule.action == "BUY") { setTextColor(Color.parseColor("#00E676")); setBackgroundColor(Color.parseColor("#1B5E20")) }
            else { setTextColor(Color.parseColor("#FF8A80")); setBackgroundColor(Color.parseColor("#B71C1C")) }
        })
        header.addView(TextView(this).apply {
            text = String.format(Locale.US, "%.0f%%", rule.confidence * 100f); setTextColor(confidenceColor(rule.confidence)); textSize = 15f; gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        card.addView(header)

        val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 12, 0, 0) }
        val statusText = when { rule.isExpired -> "Expired"; !rule.isActive -> "Disabled"; else -> "Active" }
        listOf(
            "Regime" to rule.regime,
            "RSI Range" to String.format(Locale.US, "%.0f - %.0f", rule.rsiMin, rule.rsiMax),
            "Timeframe" to rule.timeframe,
            "Win Rate" to String.format(Locale.US, "%.1f%%", rule.winRate * 100f),
            "Sample" to String.format(Locale.US, "%d (%d resolved)", rule.sampleSize, rule.resolvedCount),
            "Avg Profit" to String.format(Locale.US, "%.1f pts", rule.avgProfit),
            "Status" to statusText
        ).forEach { (label, value) ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 3, 0, 3) }
            row.addView(TextView(this).apply { text = "$label:"; setTextColor(Color.parseColor("#B3B3B3")); textSize = 12f; layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) })
            row.addView(TextView(this).apply { text = value; textSize = 12f; gravity = Gravity.END; setTextColor(if (label == "Status" && value != "Active") Color.parseColor("#FF9800") else Color.WHITE) })
            details.addView(row)
        }
        card.addView(details)

        if (rule.resolvedCount == 0) {
            card.addView(TextView(this).apply { text = "Belum ada hasil tertutup - confidence 0%, tidak auto-eksekusi."; setTextColor(Color.parseColor("#FF9800")); textSize = 10f; setPadding(0, 8, 0, 0) })
        }

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; setPadding(0, 12, 0, 0) }
        actions.addView(Button(this).apply {
            text = if (rule.isActive) "Disable" else "Enable"; textSize = 11f; setTextColor(Color.WHITE)
            setBackgroundColor(if (rule.isActive) Color.parseColor("#FF9800") else Color.parseColor("#4CAF50"))
            setOnClickListener { toggleRule(rule) }
        })
        actions.addView(Button(this).apply {
            text = "Delete"; textSize = 11f; setTextColor(Color.WHITE); setBackgroundColor(Color.parseColor("#F44336"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(10, 0, 0, 0) }
            setOnClickListener { confirmDelete(rule) }
        })
        card.addView(actions)
        return card
    }

    private fun confidenceColor(c: Float): Int = when {
        c >= 0.8f -> Color.parseColor("#00E676"); c >= 0.6f -> Color.parseColor("#FFEB3B")
        c >= 0.4f -> Color.parseColor("#FF9800"); else -> Color.parseColor("#F44336")
    }

    private fun toggleRule(rule: MimicTradingEngine.MimicRule) {
        lifecycleScope.launch {
            try {
                val ok = withContext(Dispatchers.IO) { MimicTradingEngine.toggleRule(rule.id) }
                Toast.makeText(this@MimicRulesActivity, if (ok) "Rule diubah" else "Rule tidak ditemukan", Toast.LENGTH_SHORT).show()
                loadRules()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { Toast.makeText(this@MimicRulesActivity, "Error: ${e.message}", Toast.LENGTH_SHORT).show() }
        }
    }

    private fun confirmDelete(rule: MimicTradingEngine.MimicRule) {
        AlertDialog.Builder(this).setTitle("Hapus Rule").setMessage("Hapus ${rule.symbol} ${rule.action} (${rule.regime})?")
            .setPositiveButton("Hapus") { _, _ ->
                lifecycleScope.launch {
                    try { withContext(Dispatchers.IO) { MimicTradingEngine.deleteRule(rule.id) }; loadRules() }
                    catch (e: CancellationException) { throw e } catch (e: Exception) { Toast.makeText(this@MimicRulesActivity, "Error: ${e.message}", Toast.LENGTH_SHORT).show() }
                }
            }.setNegativeButton("Batal", null).show()
    }

    private fun confirmClearAll() {
        AlertDialog.Builder(this).setTitle("Clear All Rules").setMessage("Hapus SEMUA mimic rule? Observasi tetap disimpan.")
            .setPositiveButton("Hapus Semua") { _, _ ->
                lifecycleScope.launch {
                    try { withContext(Dispatchers.IO) { MimicTradingEngine.clearAllRules() }; loadRules() }
                    catch (e: CancellationException) { throw e } catch (e: Exception) { Toast.makeText(this@MimicRulesActivity, "Error: ${e.message}", Toast.LENGTH_SHORT).show() }
                }
            }.setNegativeButton("Batal", null).show()
    }

    override fun onResume() {
        super.onResume()
        switchAutoExecute.isChecked = MimicTradingEngine.autoExecuteEnabled
        loadRules()
    }
}
