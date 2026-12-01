package com.example.mt5aiagent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.util.Calendar
import java.util.Collections
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var tvAiStatus: TextView
    private lateinit var tvLiveLog: TextView
    private lateinit var btnToggleService: Button
    private lateinit var btnEmergencyStop: Button
    private lateinit var spinnerStrategy: Spinner
    private lateinit var spinnerLotMode: Spinner
    private lateinit var panelAdvisory: LinearLayout
    private lateinit var tvAdvisoryMsg: TextView
    private lateinit var tvDashWR: TextView
    private lateinit var tvDashTrades: TextView
    private lateinit var tvDashDD: TextView
    private lateinit var tvDashPF: TextView
    private lateinit var tvDashRegime: TextView
    private lateinit var tvDashEmotion: TextView
    private lateinit var tvDashConsensus: TextView
    private lateinit var tvDashStrategy: TextView
    private lateinit var etCommandInput: EditText
    private lateinit var btnSendCommand: Button

    private var currentStrategies: List<StrategyConfig> = emptyList()

    @Volatile private var isServiceActive = false
    @Volatile private var isPaused = false
    @Volatile private var lastAiDecision = "BUY"
    @Volatile private var lastManualTouchMs = 0L
    private val manualTouchCooldownMs = 6_000L
    private val pendingMaxAgeMs = 180_000L

    private var fastEyeJob: Job? = null
    private var slowGroqJob: Job? = null
    private var dashboardRefreshJob: Job? = null
    private var adaptationJob: Job? = null
    private var marketWatchJob: Job? = null
    private var hedgeGridJob: Job? = null
    private var manualTradeMonitor: ManualTradeMonitor? = null
    private var coPilotAdvisor: CoPilotAdvisor? = null
    @Volatile private var isGroqThinking = false
    @Volatile private var lastMarketState: String = "IDLE"

    private var fastMonitor: FastPriceMonitor? = null
    private var precisionEngine: PrecisionEntryEngine? = null
    private var quotaSaver: QuotaSaver? = null
    private var trailingTracker: TrailingStopTracker? = null
    private var newsPauseManager: NewsPauseManager? = null
    private var outcomeTracker: TradeOutcomeTracker? = null
    private var entryQualityTracker: EntryQualityTracker? = null
    private var hybridOrchestrator: HybridOrchestrator? = null

    @Volatile private var forceAnalysisNow = false
    @Volatile private var lastKnownPrice: Double? = null
    @Volatile private var lastAnalysisCompleteTime = 0L
    @Volatile private var activeStrategyTriggerJson: String = "[]"
    @Volatile private var activeSymbol: String = "XAUUSD"
    private val localPriceBuffer = ArrayDeque<Double>()
    private var cachedNewsData: String = "Memuat..."

    @Volatile private var activeStrategyPrompt: String = ""
    @Volatile private var activeTimeframes: List<String> = listOf("M5", "M15", "H1")
    @Volatile private var activeLotPrompt: String = "MT5"
    @Volatile private var activeLotValue: String = "MT5"

    @Volatile private var lastCachedStats: PerformanceAnalyzer.Stats? = null
    @Volatile private var lastStatsUpdateTime = 0L
    @Volatile private var lastHybridDecision: HybridOrchestrator.FinalDecision? = null
    @Volatile private var lastAnalysisResult: GroqAnalysisResult? = null
    @Volatile private var totalTradesCounter = 0
    @Volatile private var winsCounter = 0

    private val scaleStates = mutableMapOf<Long, PartialScaleEngine.ScaleState>()
    private val scaleInPlans = mutableMapOf<Long, PartialScaleEngine.ScaleInPlan>()
    private val scaleOutPlans = mutableMapOf<Long, PartialScaleEngine.ScaleOutPlan>()
    @Volatile private var lastScaleCheckMs = 0L
    @Volatile private var isScaleHedgeRunning = false

    private data class PendingExecution(
        val decision: HybridOrchestrator.FinalDecision,
        val snapshots: Map<String, IndicatorReader.Snapshot>,
        val confluence: String,
        val targetEntryPrice: Double,
        val targetTriggerPrice: Double,
        val timestamp: Long,
        val patternReportStr: String = "",
        val aggregatorReport: PatternAggregator.Report? = null,
        val appliedExampleIds: String = ""
    )

    private data class LearnedLabelInstruction(val packageName: String, val actionKey: String, val buttonLabel: String)
    private data class AdjustedOrderParams(val allowed: Boolean, val slPoints: Int, val tpPoints: Int, val reason: String)

    private val pendingLock = Any()
    @Volatile private var pendingExecution: PendingExecution? = null
    @Volatile private var wasDeferredByCooldown = false

    private lateinit var db: AppDatabase
    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var isVoiceEnabled = true
    private var masterPackageName = "net.metaquotes.metatrader5"
    private lateinit var prefs: SharedPreferences
    private val dynamicBrokers = CopyOnWriteArrayList<BrokerConfig>()
    private val logHistory = CopyOnWriteArrayList<String>()
    private var voiceListener: VoiceCommandListener? = null
    private var voiceTrainingRecorder: VoiceTrainingRecorder? = null
    private val conversationHistory = mutableListOf<GroqCommandParser.ChatMessage>()
    private var attachedImageBase64: String? = null

    companion object {
        private const val REQ_AUDIO = 101
        private const val REQ_AUDIO_ONLY = 103
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev != null && (ev.action == MotionEvent.ACTION_DOWN || ev.action == MotionEvent.ACTION_POINTER_DOWN)) lastManualTouchMs = System.currentTimeMillis()
        return super.dispatchTouchEvent(ev)
    }

    private fun getExternalActivityMs(): Long = try { ExternalActivityTracker.lastExternalActivityMs } catch (_: Exception) { 0L }
    private fun setBotPerformingAction(active: Boolean) { try { ExternalActivityTracker.isBotPerformingAction = active } catch (_: Exception) { } }
    private fun getLastManualActivityMs(): Long = maxOf(lastManualTouchMs, getExternalActivityMs())
    private fun isAnyManualActivityCoolingDown(): Boolean = (System.currentTimeMillis() - getLastManualActivityMs()) < manualTouchCooldownMs
    private fun isMasterBroker(broker: BrokerConfig): Boolean = broker.packageName.equals(masterPackageName, true) || broker.role.equals("MASTER", true)

    private fun loadCustomBrokerOrder(): List<String> {
        val raw = prefs.getString("CUSTOM_BROKER_ORDER_JSON", null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList { for (i in 0 until arr.length()) { val p = arr.optString(i, "").trim(); if (p.isNotEmpty() && none { it.equals(p, true) }) add(p) } }
        } catch (_: Exception) { emptyList() }
    }

    private fun saveCustomBrokerOrder(orderedPackages: List<String>) {
        val clean = orderedPackages.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val arr = JSONArray(); clean.forEach { arr.put(it) }
        prefs.edit().putString("CUSTOM_BROKER_ORDER_JSON", arr.toString()).apply()
    }

    private fun orderBrokersForDispatch(brokers: List<BrokerConfig>): List<BrokerConfig> {
        val prioritize = prefs.getBoolean("PRIORITIZE_MASTER_BROKER", true)
        val idxMap = loadCustomBrokerOrder().mapIndexed { i, p -> p.lowercase(Locale.ROOT) to i }.toMap()
        return brokers.sortedWith(
            compareBy<BrokerConfig> { b -> if (prioritize) { if (isMasterBroker(b)) 0 else 1 } else 0 }
                .thenBy { b -> idxMap[b.packageName.lowercase(Locale.ROOT)] ?: Int.MAX_VALUE }
                .thenBy { it.id }
        )
    }

    private fun adjustSlTpForBrokerDeviation(decision: String, baseSlPoints: Int, baseTpPoints: Int, masterReferencePrice: Double?, brokerObservedPrice: Double?, pointSize: Double = 0.01, maxAllowedDeviationPoints: Int = 120, minSlPoints: Int = 15): AdjustedOrderParams {
        if (decision != "BUY" && decision != "SELL") return AdjustedOrderParams(true, baseSlPoints, baseTpPoints, "Non-directional order")
        if (baseSlPoints <= 0 && baseTpPoints <= 0) return AdjustedOrderParams(true, baseSlPoints, baseTpPoints, "Unbounded SL/TP")
        if (masterReferencePrice == null || masterReferencePrice <= 0.0 || brokerObservedPrice == null || brokerObservedPrice <= 0.0) {
            val safeSl = if (baseSlPoints > 0) baseSlPoints.coerceAtLeast(minSlPoints) else 0
            return AdjustedOrderParams(true, safeSl, baseTpPoints, "Menggunakan acuan MT5")
        }
        val diff = (brokerObservedPrice - masterReferencePrice) / pointSize
        val absDiff = kotlin.math.abs(diff).toInt()
        if (absDiff > maxAllowedDeviationPoints) return AdjustedOrderParams(false, baseSlPoints, baseTpPoints, "Selisih harga $absDiff pts > batas $maxAllowedDeviationPoints pts")
        val off = when (decision) { "BUY" -> if (diff > 0.0) kotlin.math.ceil(diff).toInt() else 0; "SELL" -> if (diff < 0.0) kotlin.math.ceil(-diff).toInt() else 0; else -> 0 }
        val sl = if (baseSlPoints > 0) (baseSlPoints + off).coerceAtLeast(minSlPoints) else 0
        val tp = if (baseTpPoints > 0) (baseTpPoints - off).coerceAtLeast(sl.coerceAtLeast(minSlPoints)) else 0
        return AdjustedOrderParams(true, sl, tp, "SL=$sl, TP=$tp")
    }

    private fun resolveTargetPackageForLabel(rawInput: String): String {
        val explicit = Regex("""([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+){2,})""").find(rawInput)?.value?.trim()
        if (!explicit.isNullOrBlank()) return explicit
        return dynamicBrokers.firstOrNull { it.packageName.isNotBlank() && !it.packageName.equals(masterPackageName, true) }?.packageName ?: masterPackageName
    }

    private fun detectActionKeyFromText(text: String): String? {
        val l = text.lowercase(Locale.ROOT)
        return when {
            Regex("""\b(buy|beli|long)\b""").containsMatchIn(l) -> "ORDER_BUY"
            Regex("""\b(sell|jual|short)\b""").containsMatchIn(l) -> "ORDER_SELL"
            Regex("""\b(close all|tutup semua|exit all)\b""").containsMatchIn(l) -> "CLOSE_ALL"
            Regex("""\b(close|tutup|exit|selesai)\b""").containsMatchIn(l) -> "CLOSE_POSITION"
            Regex("""\b(modify|ubah|sl|stop loss)\b""").containsMatchIn(l) -> "MODIFY_SL"
            Regex("""\b(new order|order baru|buka order|menu order)\b""").containsMatchIn(l) -> "OPEN_ORDER_MENU"
            else -> null
        }
    }

    private fun extractButtonLabelInstruction(rawInput: String): LearnedLabelInstruction? {
        val actionKey = detectActionKeyFromText(rawInput) ?: return null
        val patterns = listOf(
            Regex("""(?:tombol|label|button)\s+[a-zA-Z0-9_ ]+?\s+(?:namanya|nama|adalah|pakai|tulisan|teks)\s+["']?([^"'\r\n.]+)["']?""", RegexOption.IGNORE_CASE),
            Regex("""(?:ganti|ubah|set)\s+(?:tombol|label|button)\s+[a-zA-Z0-9_ ]+?\s+(?:ke|jadi|menjadi)\s+["']?([^"'\r\n.]+)["']?""", RegexOption.IGNORE_CASE)
        )
        for (r in patterns) {
            val cand = r.find(rawInput)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val words = cand.split(Regex("""\s+""")).filter { it.isNotBlank() }.take(4).joinToString(" ").trim()
            if (words.isNotEmpty() && words.length <= 40) return LearnedLabelInstruction(resolveTargetPackageForLabel(rawInput), actionKey, words)
        }
        return null
    }

    private fun trySaveButtonLabelFromInstruction(rawInput: String): Boolean {
        val p = extractButtonLabelInstruction(rawInput) ?: return false
        return try {
            ExecutionMapStore.learnLabel(this@MainActivity, p.packageName, p.actionKey, p.buttonLabel, true)
            appendLog("Map label tersimpan: [${p.packageName}] ${p.actionKey} -> \"${p.buttonLabel}\""); true
        } catch (e: Exception) { appendLog("Gagal simpan label map: ${e.message}"); false }
    }

    private fun safeCalculateAtr(candles: List<*>?): Double? {
        return try {
            if (candles == null || candles.isEmpty()) return null
            val m = Class.forName("com.example.mt5aiagent.PartialScaleEngineAtHelper").methods.firstOrNull { it.name == "calculateAtr" } ?: return null
            m.invoke(null, candles) as? Double
        } catch (_: Exception) { null }
    }

    private val strategyImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) try { StrategyEditorState.activeEditor?.handlePickedImage(uri) } catch (_: Exception) { } }
    private val trainingDataImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) try { TrainingDataDialog.handlePickedImage(this, uri) } catch (_: Exception) { } }
    private val commandImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            var orig: Bitmap? = null; var prev: Bitmap? = null
            try {
                contentResolver.openInputStream(uri)?.use { orig = BitmapFactory.decodeStream(it) }
                val b = orig
                if (b != null) {
                    attachedImageBase64 = GroqEngine.bitmapToBase64Optimized(b)
                    prev = Bitmap.createScaledBitmap(b, 200, 200, true)
                    withContext(Dispatchers.Main) { findViewById<ImageView>(R.id.ivAttachedPreview)?.apply { setImageBitmap(prev); visibility = View.VISIBLE } }
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { e.printStackTrace() }
            finally { try { orig?.recycle() } catch (_: Exception) { } }
        }
    }

    override fun onResume() {
        super.onResume()
        try { MT5AccessibilityService.masterPackageName = masterPackageName; MT5AccessibilityService.instance?.setLogCallback { m -> appendLog(m) } } catch (_: Exception) { }
        updateDashboard()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        NotificationManager.initChannels(this)
        db = AppDatabase.getDatabase(this)
        tts = TextToSpeech(this, this)
        KillSwitchManager.restoreState(this)
        prefs = getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)
        masterPackageName = prefs.getString("MASTER_PACKAGE_NAME", "net.metaquotes.metatrader5") ?: "net.metaquotes.metatrader5"
        MT5AccessibilityService.masterPackageName = masterPackageName

        tvAiStatus = findViewById(R.id.tvAiStatus)
        tvLiveLog = findViewById(R.id.tvLiveLog)
        btnToggleService = findViewById(R.id.btnToggleService)
        btnEmergencyStop = findViewById(R.id.btnEmergencyStop)
        spinnerStrategy = findViewById(R.id.spinnerStrategy)
        spinnerLotMode = findViewById(R.id.spinnerLotMode)
        panelAdvisory = findViewById(R.id.panelAdvisory)
        tvAdvisoryMsg = findViewById(R.id.tvAdvisoryMsg)
        tvDashWR = findViewById(R.id.tvDashWR)
        tvDashTrades = findViewById(R.id.tvDashTrades)
        tvDashDD = findViewById(R.id.tvDashDD)
        tvDashPF = findViewById(R.id.tvDashPF)
        tvDashRegime = findViewById(R.id.tvDashRegime)
        tvDashEmotion = findViewById(R.id.tvDashEmotion)
        tvDashConsensus = findViewById(R.id.tvDashConsensus)
        tvDashStrategy = findViewById(R.id.tvDashStrategy)
        etCommandInput = findViewById(R.id.etCommandInput)
        btnSendCommand = findViewById(R.id.btnSendCommand)

        val initLog = tvLiveLog.text?.toString()?.trim().orEmpty()
        if (initLog.isNotEmpty()) initLog.lines().forEach { if (it.isNotBlank()) logHistory.add(it) }
        if (KillSwitchManager.isActive()) appendLog("KILL SWITCH ACTIVE dari sesi sebelumnya")
        try { RlPolicyReader.loadPolicy(this); appendLog("RL Policy loaded") } catch (_: Exception) { }

        loadBrokersFromDB(); loadStrategiesFromDB(); loadSymbolsFromDB()
        lifecycleScope.launch { try { DataCleanupManager.startAutoCleanup(this@MainActivity, db) { m -> appendLog(m) } } catch (_: Exception) { } }
        setupStrategySpinner(); setupLotModeSpinner(); initVoiceCommand(); initVoiceTraining(); setupCommandInput(); requestAllPermissions(); updateDashboard()
        isVoiceEnabled = prefs.getBoolean("VOICE_CONFIRM_ENABLED", true)

        findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.switchVoiceConfirm)?.apply {
            isChecked = isVoiceEnabled
            setOnCheckedChangeListener { _, c -> isVoiceEnabled = c; prefs.edit().putBoolean("VOICE_CONFIRM_ENABLED", c).apply() }
        }

        // ═══ VOICE COMMAND (toggle dengar) ═══
        val btnVoice = findViewById<Button>(R.id.btnVoiceCommand)
        btnVoice?.setOnClickListener {
            val vl = voiceListener
            if (vl == null) { Toast.makeText(this, "Voice listener belum siap", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO_ONLY)
                Toast.makeText(this, "Izinkan mikrofon dulu, lalu tekan lagi", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            if (vl.isListeningFlow.value) { vl.stopListening(); appendLog("Voice: berhenti mendengar") }
            else { vl.startListening(); appendLog("Voice: mendengarkan - bicara sekarang") }
        }
        lifecycleScope.launch {
            try {
                voiceListener?.isListeningFlow?.collect { listening ->
                    withContext(Dispatchers.Main) {
                        btnVoice?.text = if (listening) "\uD83D\uDD34" else "\uD83C\uDFA4"
                        btnVoice?.backgroundTintList = ContextCompat.getColorStateList(this@MainActivity, if (listening) android.R.color.holo_red_dark else android.R.color.holo_purple)
                    }
                }
            } catch (e: CancellationException) { throw e }
        }

        findViewById<Button>(R.id.btnSettings)?.setOnClickListener { showSettingsDialog() }
        findViewById<Button>(R.id.btnBrokerDashboard)?.setOnClickListener { showBrokerDashboardDialog() }
        findViewById<Button>(R.id.btnMarketSleep)?.setOnClickListener { toggleMarketSleep() }
        findViewById<Button>(R.id.btnSymbolManager)?.setOnClickListener { showSymbolDialog() }
        findViewById<Button>(R.id.btnTrainingMode)?.setOnClickListener { showTrainingModeDialog() }
        findViewById<Button>(R.id.btnManualProfile)?.setOnClickListener { try { startActivity(Intent(this, ManualTradingActivity::class.java)) } catch (e: Exception) { appendLog("Manual Profile: ${e.message}") } }
        findViewById<Button>(R.id.btnManualRecord)?.setOnClickListener {
            lifecycleScope.launch {
                try {
                    val mon = manualTradeMonitor
                    if (mon == null) Toast.makeText(this@MainActivity, "Mulai otonom dulu", Toast.LENGTH_LONG).show()
                    else { mon.triggerManualRecord(); Toast.makeText(this@MainActivity, "Merekam posisi manual...", Toast.LENGTH_SHORT).show() }
                } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Manual record: ${e.message}") }
            }
        }

        findViewById<Button>(R.id.btnNewStrategy)?.setOnClickListener {
            try { StrategyEditorDialog(this, db, strategyImageLauncher) { loadStrategiesFromDB() }.show() }
            catch (e: Exception) { appendLog("New Strategy: ${e.message}") }
        }
        findViewById<Button>(R.id.btnBacktest)?.setOnClickListener {
            lifecycleScope.launch {
                try { val strats = withContext(Dispatchers.IO) { db.masterDao().getAllStrategies() }; BacktestDialog.show(this@MainActivity, db, strats) { appendLog("Backtest selesai") } }
                catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Backtest: ${e.message}") }
            }
        }
        findViewById<Button>(R.id.btnAnalytics)?.setOnClickListener { try { AnalyticsDashboardDialog.show(this, db) } catch (e: Exception) { appendLog("Analytics: ${e.message}") } }
        findViewById<Button>(R.id.btnTuning)?.setOnClickListener {
            try { val pos = spinnerStrategy.selectedItemPosition; val curr = currentStrategies.getOrNull(pos) ?: currentStrategies.firstOrNull(); TuningDialog.show(this, db, curr) { loadStrategiesFromDB() } }
            catch (e: Exception) { appendLog("Tuning: ${e.message}") }
        }
        findViewById<Button>(R.id.btnPatternStats)?.setOnClickListener { try { PatternStatsDialog.show(this, db, lifecycleScope) } catch (e: Exception) { appendLog("Pattern Stats: ${e.message}") } }
        findViewById<Button>(R.id.btnTrainingData)?.setOnClickListener {
            try { TrainingDataDialog.show(this, db, trainingDataImageLauncher) { appendLog("Training data ditutup") } }
            catch (e: Exception) { appendLog("Training Data: ${e.message}") }
        }

        findViewById<Button>(R.id.btnQuickStatus)?.setOnClickListener { processNaturalLanguageCommand("Cek saldo, posisi, dan status sistem.") }
        findViewById<Button>(R.id.btnQuickPause)?.setOnClickListener { isPaused = true; updateDashboard(); appendLog("Eksekusi ditahan") }
        findViewById<Button>(R.id.btnQuickResume)?.setOnClickListener { isPaused = false; updateDashboard(); appendLog("Eksekusi dilanjutkan") }
        findViewById<Button>(R.id.btnQuickAnalyze)?.setOnClickListener { forceAnalysisNow = true; processNaturalLanguageCommand("Analisis pasar sekarang") }
        findViewById<Button>(R.id.btnAttachImage)?.setOnClickListener { commandImageLauncher.launch("image/*") }

        btnToggleService.setOnClickListener {
            if (KillSwitchManager.isActive()) {
                AlertDialog.Builder(this).setTitle("KILL SWITCH ACTIVE").setMessage("Reset Kill Switch?")
                    .setPositiveButton("RESET") { _, _ -> KillSwitchManager.deactivate(this); btnToggleService.isEnabled = true; btnToggleService.text = "Mulai Otonom 24/7 (V12.0)"; btnToggleService.backgroundTintList = ContextCompat.getColorStateList(this, android.R.color.holo_green_dark); appendLog("Kill Switch reset") }
                    .setNegativeButton("Batal", null).show()
                return@setOnClickListener
            }
            if (!isServiceActive) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) { Toast.makeText(this, "Butuh Android 11+", Toast.LENGTH_LONG).show(); return@setOnClickListener }
                if (MT5AccessibilityService.instance == null) { Toast.makeText(this, "Aktifkan Aksesibilitas dulu!", Toast.LENGTH_LONG).show(); appendLog("Aksesibilitas belum aktif"); return@setOnClickListener }
                val si = Intent(this, TradingAgentService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(si) else startService(si)
                isServiceActive = true; isPaused = false
                btnToggleService.text = "Matikan Layanan"; btnToggleService.backgroundTintList = ContextCompat.getColorStateList(this, android.R.color.holo_red_dark)
                startAiAutonomousLoop(); appendLog("Sentinel X V12.0 Aktif"); speakOut("Sistem V12.0 aktif")
            } else stopServiceState(stopForegroundService = true)
        }

        btnEmergencyStop.setOnClickListener { showEmergencyConfirmation() }

        findViewById<Button>(R.id.btnPauseExec)?.setOnClickListener { panelAdvisory.visibility = View.GONE; isPaused = true; updateDashboard(); appendLog("Eksekusi ditahan") }
        findViewById<Button>(R.id.btnForceExec)?.setOnClickListener {
            val decide = lastAiDecision
            AlertDialog.Builder(this).setTitle("Paksa Eksekusi").setMessage("Eksekusi $decide?")
                .setPositiveButton("Ya") { _, _ -> panelAdvisory.visibility = View.GONE; isPaused = false
                    lifecycleScope.launch(Dispatchers.IO) { try { val r = lastAnalysisResult; executeInstitutionalDispatch(decide, r?.lotSize ?: "MT5", r?.slPoints ?: 0, r?.tpPoints ?: 0) } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Force: ${e.message}") } } }
                .setNegativeButton("Batal", null).show()
        }

        try { MT5AccessibilityService.instance?.setLogCallback { m -> appendLog(m) } } catch (_: Exception) { }
        lifecycleScope.launch(Dispatchers.IO) {
            try { MlPatternDetector.initialize(this@MainActivity); appendLog("ML Pattern: ${MlPatternDetector.getStatus()}"); appendLog("GPU Info: ${MlPatternDetector.getGpuInfo()}"); val tc = try { db.masterDao().getActiveTrainingCount() } catch (_: Exception) { 0 }; if (tc > 0) appendLog("Training: $tc active") }
            catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("ML init: ${e.message}") }
        }
        try { OcrHealthMonitor.registerFailingCallback { k -> appendLog("OCR FAILING: $k"); try { speakOut("O-C-R gagal") } catch (_: Exception) { } } } catch (_: Exception) { }
        updateMarketSleepButton()
    }

    private fun toggleMarketSleep() {
        val nv = !prefs.getBoolean("MARKET_SLEEP_ENABLED", false)
        prefs.edit().putBoolean("MARKET_SLEEP_ENABLED", nv).apply()
        updateMarketSleepButton(); lastMarketState = "IDLE"
        try { PreCloseManager.resetState() } catch (_: Exception) { }
        updateDashboard(); appendLog(if (nv) "Auto-sleep ENABLED" else "Auto-sleep DISABLED")
    }

    private fun updateMarketSleepButton() {
        runOnUiThread { try {
            val en = prefs.getBoolean("MARKET_SLEEP_ENABLED", false)
            val b = findViewById<Button>(R.id.btnMarketSleep) ?: return@runOnUiThread
            b.text = if (en) "\uD83C\uDF19" else "\u2600\uFE0F"
            b.backgroundTintList = ContextCompat.getColorStateList(this, if (en) android.R.color.holo_purple else android.R.color.darker_gray)
        } catch (_: Exception) { } }
    }

    private fun requestAllPermissions() {
        val p = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) p.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) p.add(Manifest.permission.POST_NOTIFICATIONS)
        if (p.isNotEmpty()) requestPermissions(p.toTypedArray(), REQ_AUDIO)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_AUDIO || requestCode == REQ_AUDIO_ONLY) { if (!(grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED)) appendLog("Izin mikrofon ditolak") }
    }

    override fun onDestroy() {
        try { PatternStatsDialog.dismissAll() } catch (_: Exception) { }
        try { TrainingDataDialog.dismissAll() } catch (_: Exception) { }
        try { ManualTradeDashboardDialog.dismissAll() } catch (_: Exception) { }
        try { StrategyEditorState.clear() } catch (_: Exception) { }
        stopServiceState(stopForegroundService = false)
        try { MT5AccessibilityService.instance?.setLogCallback(null) } catch (_: Exception) { }
        try { voiceListener?.destroy() } catch (_: Exception) { }
        try { voiceTrainingRecorder?.destroy() } catch (_: Exception) { }
        try { MlPatternDetector.release() } catch (_: Exception) { }
        try { tts?.stop() } catch (_: Exception) { }
        try { tts?.shutdown() } catch (_: Exception) { }
        super.onDestroy()
    }

    private fun updateDashboard() {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            val s = lastCachedStats
            tvDashWR.text = if (s != null) String.format(Locale.US, "%.0f%%", s.winRate) else "--"
            tvDashTrades.text = if (s != null) s.totalTrades.toString() else "--"
            tvDashPF.text = if (s != null) String.format(Locale.US, "%.2f", s.profitFactor) else "--"
            val d = lastHybridDecision
            tvDashRegime.text = if (d != null) "Regime: ${d.regime.name}" else "Regime: --"
            tvDashEmotion.text = if (d != null) "Emotion: ${d.emotion.name} (${(d.emotionIntensity * 100).toInt()}%)" else "Emotion: --"
            tvDashConsensus.text = if (d != null) "Consensus: ${(d.consensusScore * 100).toInt()}% -> ${d.decision}" else "Consensus: --"
            tvAiStatus.text = when { KillSwitchManager.isActive() -> "SNTL: KILL"; !isServiceActive -> "SNTL: IDLE"; isPaused -> "SNTL: PAUSED"; else -> "SNTL: ON" }
            val circuit = try { GroqEngine.getCircuitStatus() } catch (_: Exception) { "OK" }
            tvDashStrategy.text = "Quota: ${quotaSaver?.getRemainingToday() ?: 0} | Groq: $circuit | Sym: $activeSymbol"
        }
        lifecycleScope.launch(Dispatchers.IO) {
            try { val dd = calculateDrawdown(); withContext(Dispatchers.Main) { if (!isFinishing && !isDestroyed) tvDashDD.text = if (dd > 0) String.format(Locale.US, "-%.1f%%", dd) else "0%" } } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            try { val ac = db.masterDao().getClosedTrades(500); totalTradesCounter = ac.size; winsCounter = ac.count { it.outcome == "WIN" } } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
    }

    private suspend fun calculateDrawdown(): Double = withContext(Dispatchers.IO) {
        try {
            val t = db.masterDao().getClosedTrades(500).sortedBy { it.timestamp }
            if (t.isEmpty()) return@withContext 0.0
            var eq = 0.0; var pk = 0.0; var md = 0.0
            for (tr in t) { eq += (tr.pnlPoints ?: 0).toDouble(); if (eq > pk) pk = eq; val dd = pk - eq; if (dd > md) md = dd }
            if (pk > 0) (md / pk) * 100.0 else 0.0
        } catch (e: CancellationException) { throw e } catch (_: Exception) { 0.0 }
    }

    private fun stopServiceState(stopForegroundService: Boolean = true) {
        synchronized(pendingLock) { pendingExecution = null; wasDeferredByCooldown = false }
        setBotPerformingAction(false)
        fastEyeJob?.cancel(); fastEyeJob = null; slowGroqJob?.cancel(); slowGroqJob = null
        dashboardRefreshJob?.cancel(); dashboardRefreshJob = null; adaptationJob?.cancel(); adaptationJob = null
        marketWatchJob?.cancel(); marketWatchJob = null; hedgeGridJob?.cancel(); hedgeGridJob = null
        manualTradeMonitor?.stop(); manualTradeMonitor = null; coPilotAdvisor?.stop(); coPilotAdvisor = null
        try { voiceListener?.stopListening() } catch (_: Exception) { }
        try { BotTradeTracker.reset() } catch (_: Exception) { }
        try { ManualTradeMonitor.resetLedger() } catch (_: Exception) { }
        try { GroqResponseCache.clear() } catch (_: Exception) { }
        lastMarketState = "IDLE"
        try { PreCloseManager.resetState() } catch (_: Exception) { }
        try { AutoHedgeEngine.reset() } catch (_: Exception) { }
        try { AutoHedgeGridEngine.reset() } catch (_: Exception) { }
        try { SymbioticFeedbackEngine.reset() } catch (_: Exception) { }
        try { HedgeRecoveryEngine.clearAll() } catch (_: Exception) { }
        synchronized(scaleStates) { scaleStates.clear() }; synchronized(scaleInPlans) { scaleInPlans.clear() }; synchronized(scaleOutPlans) { scaleOutPlans.clear() }
        precisionEngine?.stop(); precisionEngine = null; trailingTracker = null; hybridOrchestrator = null
        entryQualityTracker?.shutdown(); entryQualityTracker = null; outcomeTracker?.stop(); outcomeTracker = null
        fastMonitor?.stop(); fastMonitor = null; quotaSaver = null; newsPauseManager = null
        forceAnalysisNow = false; lastKnownPrice = null; lastAnalysisCompleteTime = 0L; isServiceActive = false; isPaused = false
        try { RealTimeEyeTracker.resetState() } catch (_: Exception) { }
        try { EventTrigger.reset() } catch (_: Exception) { }
        try { EventBus.clearAll() } catch (_: Exception) { }
        isGroqThinking = false
        try { OcrHealthMonitor.reset() } catch (_: Exception) { }
        try { IndicatorCalibrator.cancelWizard() } catch (_: Exception) { }
        try { WickAnalyzer.invalidateCache() } catch (_: Exception) { }
        if (stopForegroundService) try { stopService(Intent(this, TradingAgentService::class.java)) } catch (_: Exception) { }
        if (::btnToggleService.isInitialized) { btnToggleService.text = "Mulai Otonom 24/7 (V12.0)"; btnToggleService.backgroundTintList = ContextCompat.getColorStateList(this, android.R.color.holo_green_dark) }
        updateDashboard(); appendLog("Layanan dihentikan")
    }

    private fun trapIsAgainstDecision(trapType: String, decision: String): Boolean {
        val bear = trapType.contains("BULL_TRAP") || trapType.contains("FAKE_BREAKOUT_UP") || trapType.contains("STOP_HUNT_UP") || trapType.contains("LIQUIDITY_SWEEP_UP")
        val bull = trapType.contains("BEAR_TRAP") || trapType.contains("FAKE_BREAKOUT_DOWN") || trapType.contains("STOP_HUNT_DOWN") || trapType.contains("LIQUIDITY_SWEEP_DOWN")
        return (bear && decision == "BUY") || (bull && decision == "SELL")
    }

    private fun showEmergencyConfirmation() {
        AlertDialog.Builder(this).setTitle("EMERGENCY")
            .setMessage("Pilih tindakan:\n- CLOSE ALL: Tutup semua posisi\n- KILL SWITCH: Stop SEMUA activity\n- Batal")
            .setPositiveButton("CLOSE ALL") { _, _ -> executeEmergencyClose() }
            .setNeutralButton("KILL SWITCH") { _, _ -> executeKillSwitch() }
            .setNegativeButton("Batal", null).show()
    }

    private fun executeEmergencyClose() {
        appendLog("EMERGENCY CLOSE initiated"); speakOut("Menutup paksa seluruh posisi")
        lifecycleScope.launch(Dispatchers.IO) {
            setBotPerformingAction(true)
            try {
                val svc = MT5AccessibilityService.instance ?: run { appendLog("Aksesibilitas tidak aktif"); return@launch }
                val ob = orderBrokersForDispatch(db.masterDao().getAllBrokers())
                if (ob.isEmpty()) { appendLog("Daftar broker kosong untuk emergency close"); return@launch }
                appendLog("Urutan Emergency Close: ${ob.joinToString(" -> ") { it.brokerName }}")
                var tc = 0; var away = false
                for (b in ob) { try { if (!isMasterBroker(b)) { if (!openTargetApp(b.packageName)) { appendLog("Gagal membuka ${b.brokerName}"); continue }; away = true; delay(1500L) }; if (svc.executeInstitutionalOrder(b.packageName, "CLOSE_ALL", db, "MT5", 0, 0)) tc++ } catch (_: Exception) { } }
                if (away) { delay(500L); openTargetApp(masterPackageName) }
                withContext(Dispatchers.Main) { appendLog("$tc/${ob.size} broker ditutup"); Toast.makeText(this@MainActivity, "Emergency close selesai", Toast.LENGTH_LONG).show(); try { NotificationManager.notifyEmergencyClose(this@MainActivity, tc, ob.size) } catch (_: Exception) { } }
                stopServiceState(stopForegroundService = true)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Emergency: ${e.message}") }
            finally { delay(400L); setBotPerformingAction(false) }
        }
    }

    private fun executeKillSwitch() {
        AlertDialog.Builder(this).setTitle("KILL SWITCH").setMessage("Bot akan berhenti TOTAL sampai reset. Lanjutkan?")
            .setPositiveButton("AKTIFKAN") { _, _ -> KillSwitchManager.activate(this); stopServiceState(stopForegroundService = true); appendLog("KILL SWITCH ACTIVATED"); speakOut("Kill switch aktif. Bot berhenti total."); btnToggleService.isEnabled = false; btnToggleService.text = "KILL SWITCH ACTIVE"; btnToggleService.backgroundTintList = ContextCompat.getColorStateList(this, android.R.color.holo_red_dark); Toast.makeText(this, "Kill Switch aktif", Toast.LENGTH_LONG).show() }
            .setNegativeButton("Batal", null).show()
    }

    private suspend fun processPendingExecution(pending: PendingExecution) {
        if (!isServiceActive || isPaused) return
        if (System.currentTimeMillis() - pending.timestamp > pendingMaxAgeMs) { appendLog("Pending precision kedaluwarsa (>3 menit), dibatalkan"); return }
        if (isAnyManualActivityCoolingDown()) { synchronized(pendingLock) { if (pendingExecution == null) { pendingExecution = pending; wasDeferredByCooldown = true } }; appendLog("Pending precision ditahan: cooldown aktivitas manual"); return }
        if (prefs.getBoolean("MARKET_SLEEP_ENABLED", false)) { val ms = MarketScheduleManager.getState(MarketScheduleManager.Config(enabled = true)); if (ms != MarketScheduleManager.State.OPEN) { appendLog("Precision dibatalkan: market ${ms.name}"); return } }
        val entry = lastKnownPrice ?: pending.targetEntryPrice
        if (entry >= 100) {
            appendLog("Precision FIRE @ $entry")
            val lot = applyEmotionMultiplier(activeLotValue, pending.decision.emotionMultiplier)
            if (executeInstitutionalDispatchAndReport(pending.decision.decision, lot, pending.decision.slPoints, pending.decision.tpPoints))
                saveTradeWithHybridContext(pending.decision, pending.snapshots, pending.confluence, lot, entry, pending.patternReportStr, pending.aggregatorReport, pending.appliedExampleIds)
        }
    }

    private fun checkScaleOutAndHedge(currentPrice: Double, serviceInstance: MT5AccessibilityService) {
        if (isScaleHedgeRunning || isAnyManualActivityCoolingDown()) return
        isScaleHedgeRunning = true
        lifecycleScope.launch(Dispatchers.IO) {
            setBotPerformingAction(true)
            try {
                if (isAnyManualActivityCoolingDown()) return@launch
                val ot = db.masterDao().getUnclosedTrades()
                for (tr in ot) {
                    if (isAnyManualActivityCoolingDown()) break
                    try {
                        val plan = synchronized(scaleOutPlans) { scaleOutPlans[tr.id] } ?: continue
                        val st = synchronized(scaleStates) { scaleStates[tr.id] } ?: continue
                        if (st.isFullyClosed) continue
                        val isBuy = tr.decision.contains("BUY", true)
                        val ne = PartialScaleEngine.checkNextExit(plan, st, currentPrice, tr.entryPrice, isBuy) ?: continue
                        val cp = ne.lotPercent.toInt(); val vol = tr.lotSize.toDoubleOrNull() ?: 0.02
                        appendLog("Scale-OUT: $cp% @ ${ne.profitTargetPoints}pts")
                        if (serviceInstance.closePartialPosition(masterPackageName, tr.entryPrice, cp, vol, isBuy)) {
                            synchronized(scaleStates) { scaleStates[tr.id] = PartialScaleEngine.updateStateAfterExit(st, ne, vol) }
                            appendLog("Partial closed $cp% (${ne.triggerCondition})")
                            if (synchronized(scaleStates) { scaleStates[tr.id] }?.isFullyClosed == true) { synchronized(scaleOutPlans) { scaleOutPlans.remove(tr.id) }; synchronized(scaleStates) { scaleStates.remove(tr.id) }; finalizeClosedTrade(tr, currentPrice, "SCALE_OUT_FULL") }
                        }
                    } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Scale-out #${tr.id}: ${e.message}") }
                }
                for (tr in ot) {
                    if (isAnyManualActivityCoolingDown()) break
                    try {
                        val plan = HedgeRecoveryEngine.analyzeForHedge(tr, currentPrice)
                        if (plan != null && plan.shouldHedge) {
                            appendLog(HedgeRecoveryEngine.formatPlanForPrompt(plan)); HedgeRecoveryEngine.activateRecovery(plan, tr, currentPrice)
                            if (executeInstitutionalDispatchAndReport(plan.hedgeDecision, plan.hedgeLot, plan.hedgeSLPoints, plan.hedgeTPPoints)) { appendLog("Hedge opened: ${plan.hedgeDecision} ${plan.hedgeLot}"); NotificationManager.notifyTradeOpened(this@MainActivity, activeSymbol, plan.hedgeDecision, plan.hedgeLot, currentPrice, plan.hedgeSLPoints, plan.hedgeTPPoints) }
                            else { HedgeRecoveryEngine.deactivateRecovery(tr.id); appendLog("Hedge execution failed") }
                        }
                        val ast = HedgeRecoveryEngine.getActiveRecovery(tr.id)
                        if (ast != null && !isAnyManualActivityCoolingDown()) {
                            val cs = HedgeRecoveryEngine.checkRecoveryClose(ast, currentPrice)
                            if (cs != null && cs.shouldClose) {
                                appendLog("RECOVERY CLOSE: ${cs.reason}")
                                if (serviceInstance.closePositionAt(masterPackageName, ast.hedgeEntryPrice, ast.hedgeDecision == "BUY")) { serviceInstance.closePositionAt(masterPackageName, tr.entryPrice, tr.decision.contains("BUY", true)); HedgeRecoveryEngine.deactivateRecovery(tr.id); finalizeClosedTrade(tr, currentPrice, "RECOVERY_CLOSE"); appendLog("Recovery complete (${cs.urgency})") }
                            }
                        }
                    } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Hedge #${tr.id}: ${e.message}") }
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Scale/Hedge: ${e.message}") }
            finally { delay(400L); setBotPerformingAction(false); isScaleHedgeRunning = false }
        }
    }

    private suspend fun finalizeClosedTrade(trade: TradeMemory, exitPrice: Double, reason: String) {
        try {
            val isBuy = trade.decision.contains("BUY", true)
            val raw = (exitPrice - trade.entryPrice) / 0.01
            val pnl = (if (isBuy) raw else -raw).toInt()
            val outcome = when { pnl > 0 -> "WIN"; pnl < 0 -> "LOSS"; else -> "BE" }
            db.masterDao().updateTradeOutcome(trade.id, outcome, pnl, System.currentTimeMillis())
            trailingTracker?.unregister(trade.id)
            appendLog("CLOSED: $outcome #${trade.id} ($pnl pts) [$reason]")
            try { NotificationManager.notifyTradeClosed(this@MainActivity, activeSymbol, outcome, pnl) } catch (_: Exception) { }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Finalize #${trade.id}: ${e.message}") }
    }

    private fun startAiAutonomousLoop() {
        val serviceInstance = MT5AccessibilityService.instance
        if (serviceInstance == null) { appendLog("Accessibility Service tidak aktif"); Toast.makeText(this, "Aktifkan Aksesibilitas dulu!", Toast.LENGTH_LONG).show(); isServiceActive = false; btnToggleService.text = "Mulai Otonom 24/7 (V12.0)"; btnToggleService.backgroundTintList = ContextCompat.getColorStateList(this, android.R.color.holo_green_dark); updateDashboard(); return }
        updateDashboard()
        quotaSaver = QuotaSaver(this); appendLog("QuotaSaver aktif - ${quotaSaver?.getRemainingToday()} kuota tersisa")
        newsPauseManager = NewsPauseManager(this)
        lifecycleScope.launch(Dispatchers.IO) { try { newsPauseManager?.refreshIfNeeded(force = true); appendLog("News: ${newsPauseManager?.getEventCount() ?: 0} events") } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
        trailingTracker = TrailingStopTracker(this, db) { m -> appendLog(m) }
        lifecycleScope.launch(Dispatchers.IO) { try { trailingTracker?.registerFromDb(); appendLog("Trailing: ${trailingTracker?.getActiveCount() ?: 0} aktif") } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
        fastMonitor = FastPriceMonitor(serviceInstance, { bid, ask ->
            val price = ask ?: bid
            if (price != null) {
                lastKnownPrice = price
                synchronized(localPriceBuffer) { localPriceBuffer.addLast(price); while (localPriceBuffer.size > 20) localPriceBuffer.removeFirst() }
                entryQualityTracker?.onPriceUpdate(price); hybridOrchestrator?.onPriceUpdate(price)
                val def = synchronized(pendingLock) { if (wasDeferredByCooldown && pendingExecution != null && !isAnyManualActivityCoolingDown()) { val p = pendingExecution; pendingExecution = null; wasDeferredByCooldown = false; p } else null }
                if (def != null) lifecycleScope.launch(Dispatchers.IO) { try { processPendingExecution(def) } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Resume deferred precision: ${e.message}") } }
                val now = System.currentTimeMillis()
                if (now - lastScaleCheckMs >= 5_000L && !isAnyManualActivityCoolingDown()) { lastScaleCheckMs = now; checkScaleOutAndHedge(price, serviceInstance) }
                val actions = if (!isAnyManualActivityCoolingDown()) trailingTracker?.onPriceUpdate(price) ?: emptyList() else emptyList()
                if (actions.isNotEmpty()) lifecycleScope.launch(Dispatchers.IO) {
                    setBotPerformingAction(true)
                    try { for (a in actions) { if (isAnyManualActivityCoolingDown()) { appendLog("Trailing ditunda karena aktivitas manual"); break }
                        if (a is TrailingStopTracker.Action.MoveSL) { appendLog(a.reason); if (serviceInstance.modifyPositionSL(masterPackageName, a.entryPrice, a.newSL, a.isBuy)) { appendLog("SL updated"); trailingTracker?.persistState(a.tradeId) } else appendLog("SL update gagal") }
                        else if (a is TrailingStopTracker.Action.PartialClose) { appendLog(a.reason); val tr = db.masterDao().getUnclosedTrades().firstOrNull { it.id == a.tradeId }; val vol = tr?.lotSize?.toDoubleOrNull() ?: 0.02; if (serviceInstance.closePartialPosition(masterPackageName, a.entryPrice, a.closePercent, vol, a.isBuy)) trailingTracker?.persistState(a.tradeId) else appendLog("Partial close gagal") } } }
                    catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Trailing: ${e.message}") }
                    finally { delay(400L); setBotPerformingAction(false) }
                }
            }
        }, { reason, type -> appendLog("TRIGGER [$type]: $reason"); forceAnalysisNow = true })
        fastMonitor?.updateTriggerSet(TriggerConditionEngine.parse(activeStrategyTriggerJson)); fastMonitor?.start(lifecycleScope)
        entryQualityTracker = EntryQualityTracker(db) { m -> appendLog(m) }
        lifecycleScope.launch(Dispatchers.IO) { try { db.masterDao().getUnclosedTrades().forEach { entryQualityTracker?.registerOpenTrade(it) } } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
        outcomeTracker = TradeOutcomeTracker(serviceInstance, db, masterPackageName) { m -> appendLog(m); try { if (m.contains("CLOSED:", true)) { val o = when { m.contains("WIN", true) -> "WIN"; m.contains("LOSS", true) -> "LOSS"; else -> "BE" }; NotificationManager.notifyTradeClosed(this@MainActivity, activeSymbol, o, 0) } } catch (_: Exception) { } }
        outcomeTracker?.start(lifecycleScope)
        hybridOrchestrator = HybridOrchestrator(this, db) { m -> appendLog(m) }; appendLog("Hybrid Orchestrator aktif")
        precisionEngine = PrecisionEntryEngine(serviceInstance, { m -> appendLog(m) }, {
            val pending = synchronized(pendingLock) { val p = pendingExecution; when { p == null -> null; isAnyManualActivityCoolingDown() -> { wasDeferredByCooldown = true; null }; else -> { pendingExecution = null; wasDeferredByCooldown = false; p } } }
            if (pending == null && isAnyManualActivityCoolingDown()) { appendLog("Precision ditunda: menunggu cooldown"); return@PrecisionEntryEngine }
            if (pending != null && isServiceActive) lifecycleScope.launch(Dispatchers.IO) { try { processPendingExecution(pending) } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Precision: ${e.message}") } }
        })
        precisionEngine?.configureStatePolling(10_000L, 3_000L, 500L); precisionEngine?.start(lifecycleScope); appendLog("Precision Engine aktif")
        manualTradeMonitor = ManualTradeMonitor(this, db, masterPackageName) { m -> appendLog(m) }; manualTradeMonitor?.start(lifecycleScope); appendLog("Manual Trade Learning active")
        coPilotAdvisor = CoPilotAdvisor(this, { m -> appendLog(m) }, { v -> speakOut(v) }, { true }); coPilotAdvisor?.start(lifecycleScope)
        lifecycleScope.launch(Dispatchers.IO) { try { while (isServiceActive && isActive) { delay(15 * 60_000L); if (isServiceActive && isActive) BehavioralPatternDeriver.deriveRules(this@MainActivity, db) { m -> appendLog(m) } } } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
        dashboardRefreshJob = lifecycleScope.launch(Dispatchers.IO) { try { updateDashboard(); while (isServiceActive && isActive) { delay(30_000L); updateDashboard() } } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Dashboard: ${e.message}") } }
        adaptationJob = lifecycleScope.launch(Dispatchers.IO) { try { delay(15 * 60 * 1000L); while (isServiceActive && isActive) { try { hybridOrchestrator?.runAdaptation(db.masterDao().getAllStrategies(), db.masterDao().getClosedTrades(500)); withContext(Dispatchers.Main) { loadStrategiesFromDB() } } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Adaptation: ${e.message}") }; delay(30 * 60 * 1000L) } } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Adaptation: ${e.message}") } }
        marketWatchJob = lifecycleScope.launch(Dispatchers.IO) {
            try { appendLog("Market Watch started"); delay(5_000L)
                while (isServiceActive && isActive) {
                    try {
                        PreCloseManager.checkAndAct(this@MainActivity, db, lastKnownPrice, { m -> appendLog(m) }, { reason ->
                            if (isAnyManualActivityCoolingDown()) { appendLog("CLOSE ALL ditunda karena aktivitas manual"); false }
                            else { appendLog("CLOSE ALL: $reason"); lifecycleScope.launch(Dispatchers.IO) { executeInstitutionalDispatchAndReport("CLOSE_ALL", "MT5", 0, 0) }; true }
                        })
                        updateDashboard()
                    } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Market watch: ${e.message}") }
                    delay(30_000L)
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Market watch: ${e.message}") }
        }
        hedgeGridJob = lifecycleScope.launch(Dispatchers.IO) { try { appendLog("Hedge Grid started"); delay(15_000L); while (isServiceActive && isActive) { try { val cp = lastKnownPrice; if (cp != null && cp > 100 && !isAnyManualActivityCoolingDown()) try { AutoHedgeGridEngine.checkAndRun(this@MainActivity, db, cp, { m -> appendLog(m) }, { d, l, s, t -> executeInstitutionalDispatchAndReport(d, l, s, t) }, { executeInstitutionalDispatchAndReport("CLOSE_ALL", "MT5", 0, 0) }) } catch (_: Exception) { } } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Hedge Grid: ${e.message}") }; delay(30_000L) } } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Hedge Grid: ${e.message}") } }
        fastEyeJob = lifecycleScope.launch(Dispatchers.IO) {
            try { RealTimeEyeTracker.resetState(); EventTrigger.reset(); EventBus.clearAll(); appendLog("FAST LOOP started"); var cc = 0
                while (isServiceActive && isActive) {
                    val cs = System.currentTimeMillis()
                    if (isPaused) { delay(500); continue }
                    if (prefs.getBoolean("MARKET_SLEEP_ENABLED", false)) { val ms = MarketScheduleManager.getState(MarketScheduleManager.Config(enabled = true)); if (ms == MarketScheduleManager.State.SLEEPING || ms == MarketScheduleManager.State.HARD_CLOSE) { delay(60_000L); continue }; val sr = try { PreCloseManager.getSleepReason() } catch (_: Exception) { "NONE" }; if (ms == MarketScheduleManager.State.PRE_CLOSE && (sr == "ALL_PROFIT_CLOSED" || sr == "HARD_CLOSED")) { delay(60_000L); continue } }
                    val bmp = try { serviceInstance.captureScreenshotSilent() } catch (_: Exception) { null }
                    if (bmp == null) { delay(2000); continue }
                    try {
                        val vr = RealTimeEyeTracker.scan(this@MainActivity, bmp); val lv = LocalVisionEngine.analyzeChart(this@MainActivity, bmp)
                        try { val ci = ChartOcrEngine.scanChartEnhanced(this@MainActivity, bmp); if (ci.hasAnyValue() && ChartOcrEngine.isReliable(ci)) { if (cc % 10 == 0) appendLog(ci.formatForPrompt()) } } catch (_: Exception) { }
                        var tempAgg: PatternAggregator.Report? = null
                        if (cc % 3 == 0) try {
                            val cr = CandleCache.get(this@MainActivity, activeSymbol, "15min", 20)
                            if (cr.candles.size >= 5) {
                                val agg = PatternAggregator.aggregate(this@MainActivity, cr.candles, bmp)
                                tempAgg = agg
                                try { val traps = TrapDetector.detect(cr.candles); if (traps.isNotEmpty()) { traps.forEach { t -> EventBus.push(EventBus.TradingEvent("TRAP_${t.trapType}", System.currentTimeMillis(), if (t.severity >= 2) 3 else 2, t.detail, "age=${t.candleAge}")) }; appendLog("${traps.size} trap(s): ${traps.joinToString(", ") { it.trapType }}") } }
                                catch (e: CancellationException) { throw e } catch (e: Exception) { if (cc % 30 == 0) appendLog("Trap: ${e.message}") }
                            }
                        } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                        val pushAgg = tempAgg
                        val pushed = EventTrigger.analyzeAndPush(vr, pushAgg, lv, lastKnownPrice)
                        if (pushed > 0) { val st = EventBus.getStats(); appendLog("$pushed event(s) | buffer: ${st.totalEvents} (H=${st.highPriority})") }
                        cc++
                    } catch (e: CancellationException) { throw e } catch (e: Exception) { if (cc % 30 == 0) appendLog("FAST: ${e.message}") }
                    finally { try { bmp.recycle() } catch (_: Exception) { } }
                    delay((2000L - (System.currentTimeMillis() - cs)).coerceAtLeast(500L))
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("FAST: ${e.message}") }
        }
        slowGroqJob = lifecycleScope.launch(Dispatchers.IO) {
            try { appendLog("SLOW LOOP started"); delay(10_000L)
                while (isServiceActive && isActive) {
                    delay(5000L)
                    synchronized(pendingLock) { val p = pendingExecution; if (p != null && System.currentTimeMillis() - p.timestamp > pendingMaxAgeMs) { pendingExecution = null; wasDeferredByCooldown = false; appendLog("Pending precision kedaluwarsa saat cooldown") } }
                    if (isPaused) { if (forceAnalysisNow) { forceAnalysisNow = false; appendLog("Analisis tertahan karena PAUSED") }; continue }
                    if (isGroqThinking) continue
                    if (prefs.getBoolean("MARKET_SLEEP_ENABLED", false)) { val ms = MarketScheduleManager.getState(MarketScheduleManager.Config(enabled = true)); if (ms == MarketScheduleManager.State.SLEEPING) { if (lastMarketState != "SLEEPING_LOGGED") { appendLog("SLEEPING"); lastMarketState = "SLEEPING_LOGGED" }; EventBus.markGroqCalled(); delay(60_000L); continue }; if (ms == MarketScheduleManager.State.PRE_CLOSE || ms == MarketScheduleManager.State.HARD_CLOSE) { appendLog("${ms.name} - no new entry"); EventBus.markGroqCalled(); delay(30_000L); continue }; if (lastMarketState == "SLEEPING_LOGGED") lastMarketState = "IDLE" }
                    val decision = EventBus.shouldCallGroq()
                    if (!decision.shouldCall && !forceAnalysisNow) continue
                    forceAnalysisNow = false; isGroqThinking = true
                    try {
                        appendLog("GROQ TRIGGER: ${decision.reason.ifBlank { "Manual/Forced analysis" }}")
                        val analyzer = MultiTimeframeAnalyzer(serviceInstance)
                        val snapshots = analyzer.analyze(activeTimeframes) { m -> appendLog(m) }
                        if (snapshots.isEmpty()) { appendLog("No snapshots"); continue }
                        var conf: MultiTfConfluence.ConfluenceResult? = null
                        try { val c = MultiTfConfluence.analyze(snapshots); conf = c; if (c.confidence >= 0.6f) appendLog(c.formatForPrompt()) } catch (_: Exception) { }
                        val indicatorData = analyzer.formatForPrompt(snapshots); val confluence = analyzer.detectConfluence(snapshots)
                        val h1 = snapshots["H1"]; val m5 = snapshots["M5"]; val m15 = snapshots["M15"]
                        val bmp = try { serviceInstance.captureScreenshotSilent() } catch (_: Exception) { null }
                        if (bmp == null) { appendLog("Groq screenshot gagal"); continue }
                        var tempAgg: PatternAggregator.Report? = null; var patternReportStr = ""
                        try {
                            val cr = CandleCache.get(this@MainActivity, activeSymbol, "15min", 20)
                            if (cr.candles.size >= 5) {
                                val agg = PatternAggregator.aggregate(this@MainActivity, cr.candles, bmp)
                                tempAgg = agg
                                if (agg.isValid) patternReportStr = PatternAggregator.formatForPrompt(agg)
                            }
                        } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                        val vr = RealTimeEyeTracker.scan(this@MainActivity, bmp); val vrs = RealTimeEyeTracker.formatForPrompt(vr)
                        try { bmp.recycle() } catch (_: Exception) { }
                        val recent = EventBus.getRecentEvents(3 * 60_000L)
                        val eventsStr = if (recent.isEmpty()) "(no events)" else recent.filter { !it.type.startsWith("TRAP_") }.joinToString("\n") { "  [${it.type}] ${it.details}" }.ifBlank { "(only trap)" }
                        val trapEvents = recent.filter { it.type.startsWith("TRAP_") }
                        val trapWarning = if (trapEvents.isNotEmpty()) trapEvents.take(5).joinToString("\n") { "  ${it.type.removePrefix("TRAP_")}: ${it.details.take(100)}" } else ""
                        val closedTrades = db.masterDao().getClosedTrades(500); val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                        val setupContext = SimilarityEngine.buildContextSnapshot(m5?.rsi, m15?.rsi, h1?.rsi, h1?.adx, m15?.stochD, m5?.stochK, if ((m5?.macdLine ?: 0.0) > (m5?.macdSignal ?: 0.0)) "bullish" else "bearish", confluence, hour)
                        val ragContext = SimilarityEngine.formatForPrompt(SimilarityEngine.findSimilar(closedTrades, setupContext, confluence, 5))
                        val activeDirectives = try { TrainingDataManager.loadActiveDirectives(db) } catch (_: Exception) { emptyList() }
                        val directivesStr = if (activeDirectives.isNotEmpty()) TrainingDataManager.formatDirectivesForPrompt(activeDirectives) else ""
                        val rules = try { db.masterDao().getActiveBehavioralRules() } catch (_: Exception) { emptyList() }
                        val behaviorStr = if (rules.isNotEmpty()) { val sb = StringBuilder("OWNER PATTERNS:\n"); rules.take(3).forEach { r -> if (r.winRate > 0.45f) sb.appendLine("- ${r.description} (WR ${(r.winRate * 100).toInt()}%)") }; sb.toString() } else ""
                        val macdHist = (m15?.macdLine ?: 0.0) - (m15?.macdSignal ?: 0.0)
                        val mlPrediction = MlDecisionEngine.predict(h1?.rsi ?: 50.0, m5?.stochK ?: 50.0, h1?.adx ?: 20.0, macdHist)
                        val rlPrediction = RlPolicyReader.getAction(lastHybridDecision?.regime?.name ?: "UNKNOWN", h1?.rsi ?: 50.0)
                        val expertContext = "ML: $mlPrediction | RL: $rlPrediction"
                        val confSnapshot = conf
                        val mtfContext = confSnapshot?.formatForPrompt() ?: ""
                        try { val rs = ModelRetrainTrigger.checkRetrainStatus(this@MainActivity, db); if (rs.shouldRetrain && rs.priority in listOf("HIGH", "CRITICAL")) appendLog("Model retrain recommended (${rs.priority})") } catch (_: Exception) { }
                        val richMarketContext = buildString {
                            appendLine("INDICATORS:"); appendLine(indicatorData); appendLine("\nCONFLUENCE: $confluence"); appendLine("\nPATTERNS:"); appendLine(patternReportStr); appendLine("\nEVENTS:"); appendLine(eventsStr)
                            if (trapWarning.isNotBlank()) { appendLine("\nTRAP WARNING:"); appendLine(trapWarning) }
                            appendLine("\nOCR:"); appendLine(vrs); if (mtfContext.isNotBlank()) appendLine("\n$mtfContext")
                            appendLine("\nNEWS: $cachedNewsData"); appendLine("\nPRICE: ${lastKnownPrice ?: "N/A"}"); appendLine("\nRAG:"); appendLine(ragContext)
                            if (directivesStr.isNotBlank()) { appendLine(); appendLine(directivesStr) }; if (behaviorStr.isNotBlank()) { appendLine(); appendLine(behaviorStr) }
                            appendLine(); appendLine("EXPERT: $expertContext")
                        }
                        val hybridDecision = hybridOrchestrator?.decide(db.masterDao().getAllStrategies(), richMarketContext, h1?.adx, estimateEquity(), db.masterDao().getUnclosedTrades().size, getEstimatedLotSize(), snapshots)
                        if (hybridDecision == null) { appendLog("Hybrid null"); quotaSaver?.recordError(); continue }
                        try { val strategies = db.masterDao().getAllStrategies().filter { it.enabled }; if (strategies.size > 1) { val bias = when { hybridDecision.decision == "BUY" -> "BULLISH"; hybridDecision.decision == "SELL" -> "BEARISH"; else -> "NEUTRAL" }; val agg = MultiStrategyManager.aggregateVotes(strategies.map { MultiStrategyManager.evaluateStrategy(it, bias, hybridDecision.regime.name) }); if (agg.conflictDetected) { appendLog("Strategy conflict - resolving..."); appendLog("Resolved: ${MultiStrategyManager.resolveConflict(agg)} (winner: ${agg.winningStrategy})") } } } catch (_: Exception) { }
                        try {
                            val guardian = GuardianSafetyEngine.validateAction(context = this@MainActivity, requestedAction = hybridDecision.decision, currentPrice = lastKnownPrice ?: 0.0, trapEvents = trapEvents, newsData = cachedNewsData, openTradesCount = db.masterDao().getUnclosedTrades().size, equity = estimateEquity(), userDirectives = db.masterDao().getActiveDirectives(), currentRegime = hybridDecision.regime.name, currentRsiH1 = h1?.rsi ?: 50.0)
                            if (guardian.isBlocked) { appendLog("GUARDIAN BLOCK: ${guardian.reason}"); withContext(Dispatchers.Main) { panelAdvisory.visibility = View.VISIBLE; tvAdvisoryMsg.text = guardian.reason }; try { NotificationManager.notifyGuardianBlock(this@MainActivity, guardian.reason, guardian.type) } catch (_: Exception) { }; EventBus.markGroqCalled(); continue }
                        } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Guardian: ${e.message}") }
                        lastHybridDecision = hybridDecision
                        val car = GroqAnalysisResult(hybridDecision.decision, hybridDecision.reasoning, !hybridDecision.shouldTrade, activeLotValue, hybridDecision.slPoints, hybridDecision.tpPoints, hybridDecision.modelUsed, hybridDecision.latencyMs, hybridDecision.retried, hybridDecision.circuitBroken, hybridDecision.groqConfidence)
                        lastAnalysisResult = car; quotaSaver?.recordSuccess(withSignal = hybridDecision.shouldTrade)
                        if (hybridDecision.decision != "WAIT" && hybridDecision.slPoints > 0) try { GroqResponseCache.put(GroqResponseCache.buildKey(snapshots, hybridDecision.regime.name, hybridDecision.emotion.name), car) } catch (_: Exception) { }
                        EventBus.markGroqCalled(); appendLog("Hybrid: ${hybridDecision.decision} | ${hybridDecision.regime.name} | ${hybridDecision.emotion.name}")
                        if (hybridDecision.shouldTrade && hybridDecision.slPoints > 0 && hybridDecision.tpPoints >= hybridDecision.slPoints * 2 && (hybridDecision.decision == "BUY" || hybridDecision.decision == "SELL")) {
                            var patternBlocked = false
                            val checkAgg = tempAgg
                            if (checkAgg != null && checkAgg.isValid) for (det in checkAgg.detections) {
                                if (det.confidence < 0.8f) continue
                                if (det.direction != checkAgg.dominantDirection) continue
                                if (AutoDisableManager.isDisabledInContext(this@MainActivity, det.name, det.direction, hybridDecision.regime.name, hybridDecision.emotion.name).shouldDisable) { patternBlocked = true; break }
                            }
                            if (!patternBlocked) {
                                val nowTrap = System.currentTimeMillis()
                                val highTrap = prefs.getBoolean("TRAP_BLOCK_ENABLED", true) && trapEvents.any { (nowTrap - it.timestamp).coerceAtLeast(0L) < 2 * 60_000L && trapIsAgainstDecision(it.type, hybridDecision.decision) && it.priority >= 3 }
                                if (highTrap) { appendLog("HIGH TRAP - blocking ${hybridDecision.decision}"); withContext(Dispatchers.Main) { panelAdvisory.visibility = View.VISIBLE; tvAdvisoryMsg.text = "TRAP detected - Entry blocked" }; EventBus.markGroqCalled(); continue }
                                val entry = lastKnownPrice
                                if (entry != null && entry >= 100) {
                                    val tOff = 20 * 0.01; val target = if (hybridDecision.decision == "BUY") entry - tOff else entry + tOff
                                    synchronized(pendingLock) { pendingExecution = PendingExecution(hybridDecision, snapshots, confluence, entry, target, System.currentTimeMillis(), patternReportStr, checkAgg, ""); wasDeferredByCooldown = false }
                                    precisionEngine?.setTarget(target, if (hybridDecision.decision == "BUY") "up" else "down"); lastAiDecision = hybridDecision.decision
                                    appendLog("${hybridDecision.decision} | SL=${hybridDecision.slPoints} TP=${hybridDecision.tpPoints}"); appendLog("Target $target - armed")
                                }
                            }
                        } else { appendLog("HOLD: ${hybridDecision.reasoning}"); withContext(Dispatchers.Main) { panelAdvisory.visibility = View.VISIBLE; tvAdvisoryMsg.text = "AI: ${hybridDecision.reasoning}" } }
                        try { val n2 = System.currentTimeMillis(); if (lastCachedStats == null || n2 - lastStatsUpdateTime > 3_600_000L) { lastCachedStats = PerformanceAnalyzer.analyze(closedTrades); lastStatsUpdateTime = n2 } } catch (_: Exception) { }
                        updateDashboard()
                    } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("SLOW: ${e.message}"); quotaSaver?.recordError() }
                    finally { isGroqThinking = false; lastAnalysisCompleteTime = System.currentTimeMillis(); fastMonitor?.markAnalysisComplete(lastKnownPrice) }
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("SLOW: ${e.message}") }
        }
    }

    private suspend fun saveTradeWithHybridContext(decision: HybridOrchestrator.FinalDecision, snapshots: Map<String, IndicatorReader.Snapshot>, confluence: String, adjustedLot: String, entryPrice: Double, patternReportStr: String = "", aggregatorReport: PatternAggregator.Report? = null, appliedExampleIds: String = "") {
        if (entryPrice < 100) return
        val isBuy = decision.decision.contains("BUY", true); var finalLot = adjustedLot
        try { if (prefs.getBoolean("DYNAMIC_SIZING_ENABLED", false)) { val wr = if (totalTradesCounter > 0) winsCounter.toDouble() / totalTradesCounter else 0.5; val atr = try { safeCalculateAtr(CandleCache.get(this, activeSymbol, "15min", 20).candles) } catch (_: Exception) { null }; val dd = try { calculateDrawdown() / 100.0 } catch (_: Exception) { 0.0 }; val sz = PositionSizer.calculate(estimateEquity(), wr, decision.groqConfidence, atr, dd, 3, db.masterDao().getUnclosedTrades().size); finalLot = sz.lotSize; appendLog("Dynamic Sizing: $finalLot (${sz.reasoning})") } } catch (_: Exception) { }
        val slPrice = if (isBuy) entryPrice - decision.slPoints * 0.01 else entryPrice + decision.slPoints * 0.01
        val tpPrice = if (isBuy) entryPrice + decision.tpPoints * 0.01 else entryPrice - decision.tpPoints * 0.01
        val m5 = snapshots["M5"]; val m15 = snapshots["M15"]; val h1 = snapshots["H1"]; val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val setupContext = SimilarityEngine.buildContextSnapshot(m5?.rsi, m15?.rsi, h1?.rsi, h1?.adx, m15?.stochD, m5?.stochK, if ((m5?.macdLine ?: 0.0) > (m5?.macdSignal ?: 0.0)) "bullish" else "bearish", confluence, hour)
        val tradeId = db.masterDao().insertTradeMemory(TradeMemory(timestamp = System.currentTimeMillis(), decision = decision.decision, lotSize = finalLot, slPoints = decision.slPoints, tpPoints = decision.tpPoints, entryPrice = entryPrice, slPrice = slPrice, tpPrice = tpPrice, setupContext = setupContext, confluence = confluence, strategyName = decision.winningStrategyName.ifBlank { "HYBRID" }, reasoning = decision.reasoning, regime = decision.regime.name, votingDetail = decision.votingDetail, consensusScore = decision.consensusScore, emotionAtEntry = decision.emotion.name, emotionIntensity = decision.emotionIntensity, emotionMultiplier = decision.emotionMultiplier, appliedExampleIds = appliedExampleIds))
        appendLog("Trade #$tradeId | Lot: $finalLot")
        try { NotificationManager.notifyTradeOpened(this, activeSymbol, decision.decision, finalLot, entryPrice, decision.slPoints, decision.tpPoints) } catch (_: Exception) { }
        try { val sip = PartialScaleEngine.generateScaleInPlan(finalLot.toDoubleOrNull() ?: 0.01, decision.groqConfidence, entryPrice, isBuy, try { safeCalculateAtr(CandleCache.get(this, activeSymbol, "15min", 20).candles) } catch (_: Exception) { null }); val sop = PartialScaleEngine.generateScaleOutPlan(finalLot.toDoubleOrNull() ?: 0.01, decision.slPoints, decision.tpPoints, isBuy); synchronized(scaleStates) { scaleStates[tradeId] = PartialScaleEngine.createInitialState(tradeId, finalLot.toDoubleOrNull() ?: 0.01); scaleInPlans[tradeId] = sip; scaleOutPlans[tradeId] = sop }; appendLog(PartialScaleEngine.formatScaleOutForPrompt(sop)) } catch (e: Exception) { appendLog("Scale plan error: ${e.message}") }
        val saved = db.masterDao().getUnclosedTrades().firstOrNull { it.id == tradeId }
        if (saved != null) { entryQualityTracker?.registerOpenTrade(saved); trailingTracker?.registerTrade(saved) }
        if (aggregatorReport != null && aggregatorReport.isValid) try { PatternMemoryTracker.registerTradeOpen(this, tradeId, aggregatorReport, decision.decision, decision.regime.name, decision.emotion.name) } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Pattern reg: ${e.message}") }
        updateDashboard()
    }

    private suspend fun executeInstitutionalDispatchAndReport(decision: String, targetLot: String, slPoints: Int, tpPoints: Int): Boolean {
        if (isAnyManualActivityCoolingDown()) { appendLog("Dispatch ditunda: sedang ada aktivitas manual"); return false }
        if (dynamicBrokers.isEmpty()) { appendLog("Broker kosong"); return false }
        val snapshot = orderBrokersForDispatch(dynamicBrokers.toList())
        appendLog("Urutan broker (${if (prefs.getBoolean("PRIORITIZE_MASTER_BROKER", true)) "MT5 Utama Dulu" else "Urutan Kustom"}): ${snapshot.joinToString(" -> ") { it.brokerName }}")
        val finalLot = if (targetLot != "MT5" && snapshot.size > 1) { val pb = (targetLot.toDoubleOrNull() ?: 0.01) / snapshot.size; String.format(Locale.US, "%.2f", (Math.round(pb * 100) / 100.0).coerceAtLeast(0.01)) } else targetLot
        appendLog("Eksekusi $decision | ${snapshot.size} broker | Lot: $finalLot")
        var successCount = 0
        val svc = MT5AccessibilityService.instance ?: run { appendLog("Service tidak aktif"); return false }
        var away = false; setBotPerformingAction(true)
        try {
            for (b in snapshot) {
                if (isAnyManualActivityCoolingDown()) { appendLog("Dispatch dihentikan: sentuhan manual"); break }
                try {
                    val isMaster = isMasterBroker(b)
                    if (!isMaster) { if (!openTargetApp(b.packageName)) { appendLog("Gagal membuka ${b.brokerName}"); continue }; away = true; delay(2500L) }
                    val adj = adjustSlTpForBrokerDeviation(decision, slPoints, tpPoints, lastKnownPrice, if (isMaster) lastKnownPrice else null)
                    if (!adj.allowed) { appendLog("Skip ${b.brokerName}: ${adj.reason}"); continue }
                    if (svc.executeInstitutionalOrder(b.packageName, decision, db, finalLot, adj.slPoints, adj.tpPoints)) {
                        successCount++
                        if (decision == "BUY" || decision == "SELL") {
                            try { ManualTradeMonitor.markBotTrade(decision == "BUY") } catch (_: Exception) { }
                            val e = lastKnownPrice ?: 0.0
                            if (e > 0.0) try { BotTradeTracker.recordBotExecution(e, decision == "BUY") } catch (_: Exception) { }
                        }
                    } else appendLog("Eksekusi gagal di ${b.brokerName}")
                } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("${b.brokerName}: ${e.message}") }
            }
            if (away && !isAnyManualActivityCoolingDown()) { delay(600L); openTargetApp(masterPackageName) }
            appendLog("$successCount/${snapshot.size} sukses")
        } finally { delay(400L); setBotPerformingAction(false) }
        return successCount > 0
    }

    private suspend fun executeInstitutionalDispatch(decision: String, targetLot: String, slPoints: Int, tpPoints: Int) { executeInstitutionalDispatchAndReport(decision, targetLot, slPoints, tpPoints) }

    private fun applyEmotionMultiplier(baseLot: String, multiplier: Float): String {
        if (multiplier >= 0.99f) return baseLot; if (baseLot == "MT5") return "MT5"
        val o = baseLot.toDoubleOrNull() ?: return baseLot
        return String.format(Locale.US, "%.2f", Math.floor((o * multiplier).coerceAtLeast(0.01) * 100) / 100)
    }

    private fun applyStrategySelection(strat: StrategyConfig) { activeStrategyPrompt = strat.customPrompt; activeTimeframes = strat.timeframesToAnalyze.split(",").map { it.trim() }.filter { it.isNotEmpty() }; activeStrategyTriggerJson = strat.triggerConditionsJson; fastMonitor?.updateTriggerSet(TriggerConditionEngine.parse(activeStrategyTriggerJson)) }

    private fun setupStrategySpinner() {
        spinnerStrategy.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) { currentStrategies.getOrNull(position)?.let { applyStrategySelection(it) } }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun loadStrategiesFromDB() {
        lifecycleScope.launch {
            try {
                var strats = withContext(Dispatchers.IO) { db.masterDao().getAllStrategies() }
                if (strats.isEmpty()) { withContext(Dispatchers.IO) { db.masterDao().insertStrategy(StrategyConfig(1, "Hedging Utama", "Spesialis XAUUSD.", timeframesToAnalyze = "M5,M15,H1", triggerConditionsJson = """{"triggers":[{"type":"price_move","thresholdPoints":100,"minIntervalSecs":60},{"type":"time_fallback","intervalSecs":60}],"recommendedPollMs":2000}""", baseWeight = 0.33f, currentWeight = 0.33f)); strats = db.masterDao().getAllStrategies() } }
                val ls = strats.toList(); currentStrategies = ls
                val dn = ls.map { "${it.strategyName} ${(it.currentWeight * 100).toInt()}%${if (!it.enabled) " [OFF]" else ""}" }
                spinnerStrategy.adapter = ArrayAdapter(this@MainActivity, R.layout.item_spinner_selected_dark, dn).apply { setDropDownViewResource(R.layout.item_spinner_dropdown_dark) }
                ls.firstOrNull()?.let { applyStrategySelection(it) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Load strategies: ${e.message}") }
        }
    }

    private fun setupLotModeSpinner() {
        val lo = listOf("Tetap (MT5)", "Adaptif (0.02)")
        spinnerLotMode.adapter = ArrayAdapter(this, R.layout.item_spinner_selected_dark, lo).apply { setDropDownViewResource(R.layout.item_spinner_dropdown_dark) }
        spinnerLotMode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) { applyLotModeIndex(position) }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        applyLotModeIndex(0)
    }

    private fun loadBrokersFromDB() { lifecycleScope.launch { try { val f = withContext(Dispatchers.IO) { db.masterDao().getAllBrokers() }; dynamicBrokers.clear(); dynamicBrokers.addAll(f); if (dynamicBrokers.isEmpty()) { withContext(Dispatchers.IO) { db.masterDao().insertBroker(BrokerConfig(brokerName = "MT5 Master", packageName = masterPackageName, role = "MASTER")) }; dynamicBrokers.addAll(db.masterDao().getAllBrokers()) }; MT5AccessibilityService.masterPackageName = masterPackageName } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Load brokers: ${e.message}") } } }
    private fun loadSymbolsFromDB() { lifecycleScope.launch { try { val s = SymbolManager.loadSymbols(this@MainActivity, db); activeSymbol = SymbolManager.getActiveSymbol(); appendLog("Symbols loaded: ${s.size} (active: $activeSymbol)") } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Load symbols: ${e.message}") } } }
    private fun applyLotModeIndex(pos: Int) { if (pos == 0) { activeLotPrompt = "LOT TETAP (MT5)."; activeLotValue = "MT5" } else { activeLotPrompt = "LOT ADAPTIF 0.02."; activeLotValue = "0.02" } }
    private fun estimateEquity(): Double = prefs.getFloat("ACCOUNT_EQUITY", 1000f).toDouble().coerceIn(10.0, 1_000_000.0)
    private fun getEstimatedLotSize(): Double = when (activeLotValue) { "MT5" -> prefs.getFloat("ESTIMATED_LOT", 0.02f).toDouble().coerceIn(0.01, 1.0); else -> activeLotValue.toDoubleOrNull()?.coerceIn(0.01, 1.0) ?: 0.02 }

    private fun showBrokerDashboardDialog() {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 20) }
        layout.addView(TextView(this).apply { text = "DAFTAR BROKER"; textSize = 14f; setTextColor(Color.parseColor("#00E676")) })
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun refresh() {
            listContainer.removeAllViews()
            if (dynamicBrokers.isEmpty()) listContainer.addView(TextView(this).apply { text = "(Kosong)"; textSize = 11f; setTextColor(Color.GRAY) })
            else dynamicBrokers.forEach { b ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(8, 6, 8, 6); setBackgroundColor(Color.parseColor("#2C2C2C")); gravity = Gravity.CENTER_VERTICAL; layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 4 } }
                row.addView(TextView(this).apply { text = "${if (b.role == "MASTER") "[M]" else "[S]"} ${b.brokerName}\n    ${b.packageName}"; textSize = 10f; setTextColor(Color.WHITE); layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) })
                row.addView(Button(this).apply {
                    text = "Hapus"; textSize = 10f; setBackgroundColor(Color.parseColor("#D32F2F")); setTextColor(Color.WHITE)
                    setOnClickListener {
                        AlertDialog.Builder(this@MainActivity).setTitle("Hapus Broker").setMessage("Hapus ${b.brokerName}?")
                            .setPositiveButton("Hapus") { _, _ ->
                                lifecycleScope.launch {
                                    try { withContext(Dispatchers.IO) { db.masterDao().deleteBroker(b) }; loadBrokersFromDB(); delay(400L); withContext(Dispatchers.Main) { refresh() }; appendLog("Broker dihapus: ${b.brokerName}") }
                                    catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Hapus broker: ${e.message}") }
                                }
                            }.setNegativeButton("Batal", null).show()
                    }
                })
                listContainer.addView(row)
            }
        }
        refresh()
        layout.addView(ScrollView(this).apply { addView(listContainer); layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 300) })
        layout.addView(Button(this).apply { text = "Susun Urutan Eksekusi"; textSize = 11f; setBackgroundColor(Color.parseColor("#3F51B5")); setTextColor(Color.WHITE); setOnClickListener { showBrokerOrderEditorDialog(null) } })
        layout.addView(TextView(this).apply { text = "\nTAMBAH BROKER"; textSize = 12f; setTextColor(Color.parseColor("#FFD54F")); setPadding(0, 12, 0, 4) })
        val presets = try { BrokerPresets.getValidPresets(this) } catch (_: Exception) { emptyList() }
        val presetLabels = mutableListOf("Custom (isi manual)")
        presets.forEach { presetLabels.add("${it.displayName} - ${it.packageName}") }
        val spinnerPreset = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, R.layout.item_spinner_selected_dark, presetLabels).apply { setDropDownViewResource(R.layout.item_spinner_dropdown_dark) } }
        layout.addView(spinnerPreset)
        val etName = EditText(this).apply { hint = "Nama Broker"; textSize = 12f; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY) }
        val etPkg = EditText(this).apply { hint = "Package name"; textSize = 11f; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY) }
        val spinnerRole = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, R.layout.item_spinner_selected_dark, listOf("SLAVE", "MASTER")).apply { setDropDownViewResource(R.layout.item_spinner_dropdown_dark) } }
        layout.addView(etName); layout.addView(etPkg); layout.addView(spinnerRole)
        spinnerPreset.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (position == 0) return
                val p = presets.getOrNull(position - 1) ?: return
                etName.setText(p.displayName); etPkg.setText(p.packageName); spinnerRole.setSelection(if (p.recommendedRole == "MASTER") 1 else 0)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        layout.addView(Button(this).apply {
            text = "Tambah Broker"; textSize = 11f; setBackgroundColor(Color.parseColor("#4CAF50")); setTextColor(Color.WHITE)
            setOnClickListener {
                val name = etName.text.toString().trim(); val pkg = etPkg.text.toString().trim()
                val role = if (spinnerRole.selectedItemPosition == 1) "MASTER" else "SLAVE"
                if (name.isEmpty() || pkg.isEmpty()) { Toast.makeText(this@MainActivity, "Isi nama & package", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                if (packageManager.getLaunchIntentForPackage(pkg) == null) { Toast.makeText(this@MainActivity, "Aplikasi tidak terinstal", Toast.LENGTH_LONG).show(); return@setOnClickListener }
                lifecycleScope.launch {
                    try { withContext(Dispatchers.IO) { db.masterDao().insertBroker(BrokerConfig(brokerName = name, packageName = pkg, role = role)) }; loadBrokersFromDB(); etName.text.clear(); etPkg.text.clear(); delay(400L); withContext(Dispatchers.Main) { refresh() }; Toast.makeText(this@MainActivity, "Ditambahkan", Toast.LENGTH_SHORT).show() }
                    catch (e: CancellationException) { throw e } catch (e: Exception) { Toast.makeText(this@MainActivity, "Gagal: ${e.message}", Toast.LENGTH_SHORT).show() }
                }
            }
        })
        AlertDialog.Builder(this).setTitle("Broker Dashboard").setView(ScrollView(this).apply { addView(layout) }).setPositiveButton("Tutup", null).show()
    }

    private fun showSymbolDialog() {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 20) }
        layout.addView(TextView(this).apply { text = "SYMBOL MANAGER"; textSize = 14f; setTextColor(Color.parseColor("#00E676")) })
        val tvActiveSymbol = TextView(this).apply { text = "Aktif: $activeSymbol"; textSize = 11f; setTextColor(Color.parseColor("#FFD54F")); setPadding(0, 4, 0, 8) }
        layout.addView(tvActiveSymbol)
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        layout.addView(ScrollView(this).apply { addView(listContainer); layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 400) })
        val symbolAdapter = SymbolAdapter(this)
        fun refresh() {
            lifecycleScope.launch {
                try {
                    val symbols = withContext(Dispatchers.IO) { db.masterDao().getAllSymbols() }
                    withContext(Dispatchers.Main) {
                        listContainer.removeAllViews(); tvActiveSymbol.text = "Aktif: $activeSymbol"
                        if (symbols.isEmpty()) listContainer.addView(TextView(this@MainActivity).apply { text = "(Kosong)"; textSize = 11f; setTextColor(Color.GRAY) })
                        else symbols.forEach { sym ->
                            listContainer.addView(symbolAdapter.createSymbolRow(sym,
                                onActivate = {
                                    lifecycleScope.launch {
                                        try {
                                            withContext(Dispatchers.IO) { symbols.forEach { db.masterDao().updateSymbolActive(it.symbolName, it.symbolName == sym.symbolName) } }
                                            activeSymbol = sym.symbolName
                                            try { SymbolManager.loadSymbols(this@MainActivity, db) } catch (_: Exception) { }
                                            appendLog("Symbol aktif: ${sym.symbolName}"); refresh()
                                        } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Activate: ${e.message}") }
                                    }
                                },
                                onDelete = {
                                    lifecycleScope.launch {
                                        try { withContext(Dispatchers.IO) { db.masterDao().deleteSymbolByName(sym.symbolName) }; appendLog("Symbol dihapus: ${sym.symbolName}"); refresh() }
                                        catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Delete: ${e.message}") }
                                    }
                                }
                            ))
                        }
                    }
                } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Symbol list: ${e.message}") }
            }
        }
        refresh()
        layout.addView(TextView(this).apply { text = "\nTAMBAH SYMBOL"; textSize = 12f; setTextColor(Color.parseColor("#FFD54F")); setPadding(0, 12, 0, 4) })
        val etSymbolName = EditText(this).apply { hint = "Symbol (XAUUSD, EURUSD, BTCUSD)"; textSize = 12f; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS }
        val etDisplayName = EditText(this).apply { hint = "Display name (opsional)"; textSize = 12f; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY) }
        val pipOptions = listOf("0.0001 (EURUSD, GBPUSD)", "0.01 (XAUUSD, USDJPY)", "1.0 (BTCUSD, US30)")
        val spinnerPip = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, R.layout.item_spinner_selected_dark, pipOptions).apply { setDropDownViewResource(R.layout.item_spinner_dropdown_dark) }; setSelection(1) }
        layout.addView(etSymbolName); layout.addView(etDisplayName)
        layout.addView(TextView(this).apply { text = "Pip Size:"; textSize = 10f; setTextColor(Color.parseColor("#B0BEC5")); setPadding(0, 8, 0, 2) })
        layout.addView(spinnerPip)
        layout.addView(Button(this).apply {
            text = "Tambah Symbol"; textSize = 11f; setBackgroundColor(Color.parseColor("#4CAF50")); setTextColor(Color.WHITE)
            setOnClickListener {
                val symName = etSymbolName.text.toString().trim().uppercase(Locale.ROOT); val dispName = etDisplayName.text.toString().trim()
                if (symName.isEmpty()) { Toast.makeText(this@MainActivity, "Nama symbol wajib", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                val pip = when (spinnerPip.selectedItemPosition) { 0 -> 0.0001; 2 -> 1.0; else -> 0.01 }
                lifecycleScope.launch {
                    try {
                        val existing = withContext(Dispatchers.IO) { db.masterDao().getSymbolByName(symName) }
                        if (existing != null) { Toast.makeText(this@MainActivity, "$symName sudah ada", Toast.LENGTH_SHORT).show(); return@launch }
                        withContext(Dispatchers.IO) { db.masterDao().insertSymbol(SymbolConfig(symbolName = symName, displayName = dispName, pipSize = pip, isActive = false)) }
                        etSymbolName.text.clear(); etDisplayName.text.clear(); appendLog("Symbol ditambahkan: $symName")
                        Toast.makeText(this@MainActivity, "$symName ditambahkan", Toast.LENGTH_SHORT).show(); refresh()
                    } catch (e: CancellationException) { throw e } catch (e: Exception) { Toast.makeText(this@MainActivity, "Gagal: ${e.message}", Toast.LENGTH_SHORT).show() }
                }
            }
        })
        AlertDialog.Builder(this).setTitle("Symbol Manager").setView(ScrollView(this).apply { addView(layout) }).setPositiveButton("Tutup", null).show()
    }

    private fun showTrainingModeDialog() {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 20) }
        layout.addView(TextView(this).apply { text = "CARA 1 - Ajarkan lewat kalimat"; textSize = 12f; setTextColor(Color.parseColor("#00E676")); setTypeface(null, android.graphics.Typeface.BOLD) })
        layout.addView(TextView(this).apply { text = "Contoh:\n- tombol buy namanya BELI SEKARANG\n- ganti label sell jadi JUAL INSTAN\n- tombol close all namanya TUTUP SEMUA"; textSize = 10f; setTextColor(Color.WHITE); setPadding(0, 4, 0, 8) })
        val etInstruction = EditText(this).apply { hint = "tombol buy namanya ..."; textSize = 12f; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE; setLines(2) }
        layout.addView(etInstruction)
        layout.addView(Button(this).apply {
            text = "Simpan Label"; textSize = 11f; setBackgroundColor(Color.parseColor("#4CAF50")); setTextColor(Color.WHITE)
            setOnClickListener {
                val txt = etInstruction.text.toString().trim()
                if (txt.isEmpty()) Toast.makeText(this@MainActivity, "Instruksi kosong", Toast.LENGTH_SHORT).show()
                else if (trySaveButtonLabelFromInstruction(txt)) { Toast.makeText(this@MainActivity, "Label tersimpan", Toast.LENGTH_SHORT).show(); etInstruction.text.clear() }
                else Toast.makeText(this@MainActivity, "Format tidak dikenali", Toast.LENGTH_LONG).show()
            }
        })
        layout.addView(TextView(this).apply { text = "\nCARA 2 - Rekam posisi tombol (sentuh)"; textSize = 12f; setTextColor(Color.parseColor("#FF9800")); setTypeface(null, android.graphics.Typeface.BOLD); setPadding(0, 16, 0, 4) })
        layout.addView(TextView(this).apply { text = "Pilih target, lalu sentuh tombolnya di aplikasi broker."; textSize = 10f; setTextColor(Color.WHITE); setPadding(0, 0, 0, 8) })
        val keys = listOf("TF_M5" to "Timeframe M5", "TF_M15" to "Timeframe M15", "TF_H1" to "Timeframe H1", "TF_H4" to "Timeframe H4", "TIMEFRAME_MENU" to "Pembuka menu TF", "OPEN_ORDER_MENU" to "Menu Order Baru", "ORDER_BUY" to "Tombol BUY", "ORDER_SELL" to "Tombol SELL", "CLOSE_POSITION" to "Tutup Posisi", "CLOSE_ALL" to "Tutup Semua", "MODIFY_SL" to "Ubah SL")
        val trained = try { MT5AccessibilityService.instance?.getTrainedElements(masterPackageName) ?: emptyMap() } catch (_: Exception) { emptyMap() }
        keys.forEach { (key, label) ->
            val ok = trained.containsKey(key)
            layout.addView(Button(this).apply {
                text = "${if (ok) "OK  " else "--  "}$label"; textSize = 11f; setTextColor(Color.WHITE)
                setBackgroundColor(if (ok) Color.parseColor("#2E7D32") else Color.parseColor("#424242"))
                setOnClickListener {
                    val svc = MT5AccessibilityService.instance
                    if (svc == null) { Toast.makeText(this@MainActivity, "Aktifkan Aksesibilitas dulu", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                    svc.startTrainingMode(masterPackageName, key) { success -> runOnUiThread { Toast.makeText(this@MainActivity, if (success) "Terlatih: $label" else "Timeout: $label", Toast.LENGTH_SHORT).show() } }
                    appendLog("Training dimulai: $label"); openTargetApp(masterPackageName)
                }
            })
        }
        AlertDialog.Builder(this).setTitle("Training Peta Eksekusi").setView(ScrollView(this).apply { addView(layout) }).setPositiveButton("Tutup", null).show()
    }

    private fun showBrokerOrderEditorDialog(switchMasterFirst: Switch? = null) {
        val il = orderBrokersForDispatch(dynamicBrokers.toList()).toMutableList()
        if (il.isEmpty()) { Toast.makeText(this, "Daftar broker kosong", Toast.LENGTH_SHORT).show(); return }
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 20, 32, 20) }
        val sv = ScrollView(this).apply { addView(container) }
        fun refresh() { container.removeAllViews(); il.forEachIndexed { idx, b ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 8, 0, 8); gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(this).apply { text = "#${idx + 1} ${b.brokerName}\n${b.packageName}"; setTextColor(Color.WHITE); textSize = 11f; layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) })
            row.addView(Button(this).apply { text = "\u25B2"; textSize = 11f; isEnabled = idx > 0; setOnClickListener { if (idx > 0) { Collections.swap(il, idx, idx - 1); refresh() } } })
            row.addView(Button(this).apply { text = "\u25BC"; textSize = 11f; isEnabled = idx < il.lastIndex; setOnClickListener { if (idx < il.lastIndex) { Collections.swap(il, idx, idx + 1); refresh() } } })
            row.addView(Button(this).apply { text = "#1"; textSize = 10f; isEnabled = idx > 0; setOnClickListener { if (idx > 0) { val it = il.removeAt(idx); il.add(0, it); refresh() } } })
            container.addView(row) } }
        refresh()
        AlertDialog.Builder(this).setTitle("Susun Urutan Eksekusi Broker").setView(sv)
            .setPositiveButton("Simpan Urutan") { _, _ -> saveCustomBrokerOrder(il.map { it.packageName }); prefs.edit().putBoolean("PRIORITIZE_MASTER_BROKER", false).apply(); switchMasterFirst?.isChecked = false; appendLog("Urutan kustom disimpan"); Toast.makeText(this, "Urutan broker disimpan", Toast.LENGTH_SHORT).show() }
            .setNeutralButton("Reset Bawaan") { _, _ -> prefs.edit().remove("CUSTOM_BROKER_ORDER_JSON").putBoolean("PRIORITIZE_MASTER_BROKER", true).apply(); switchMasterFirst?.isChecked = true; appendLog("Urutan direset (MT5 Utama Dulu)"); Toast.makeText(this, "Urutan direset", Toast.LENGTH_SHORT).show() }
            .setNegativeButton("Batal", null).show()
    }

    private fun showSettingsDialog() {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 20) }
        fun si(et: EditText) { et.setTextColor(Color.WHITE); et.setHintTextColor(Color.parseColor("#808080")) }
        layout.addView(TextView(this).apply { text = "Groq API Key:"; setTextColor(Color.WHITE); textSize = 11f })
        val etApiKey = EditText(this).apply { hint = "gsk_..."; setText(SecurePrefs.getDecrypted(this@MainActivity, "GROQ_API_KEY_SECURE", prefs.getString("GROQ_API_KEY", "") ?: "")); textSize = 12f }; si(etApiKey); layout.addView(etApiKey)
        layout.addView(TextView(this).apply { text = "\nTwelve Data API Key:"; setTextColor(Color.WHITE); textSize = 11f; setPadding(0, 10, 0, 0) })
        val etTwelveData = EditText(this).apply { hint = "twelvedata.com/register"; setText(SecurePrefs.getDecrypted(this@MainActivity, "TWELVE_DATA_KEY_SECURE", prefs.getString("TWELVE_DATA_KEY", "") ?: "")); textSize = 12f }; si(etTwelveData); layout.addView(etTwelveData)
        layout.addView(TextView(this).apply { text = "\nAccount Equity (USD):"; setTextColor(Color.WHITE); textSize = 11f; setPadding(0, 10, 0, 0) })
        val etEquity = EditText(this).apply { setText(prefs.getFloat("ACCOUNT_EQUITY", 1000f).toString()); textSize = 12f; inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }; si(etEquity); layout.addView(etEquity)
        layout.addView(TextView(this).apply { text = "\nAvg Lot Size:"; setTextColor(Color.WHITE); textSize = 11f; setPadding(0, 10, 0, 0) })
        val etLot = EditText(this).apply { setText(prefs.getFloat("ESTIMATED_LOT", 0.02f).toString()); textSize = 12f; inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }; si(etLot); layout.addView(etLot)
        val switchTrap = Switch(this).apply { text = "Block entry jika trap"; textSize = 10f; setTextColor(Color.WHITE); isChecked = prefs.getBoolean("TRAP_BLOCK_ENABLED", true); setPadding(0, 12, 0, 6) }; layout.addView(switchTrap)
        val switchSleep = Switch(this).apply { text = "Auto-sleep market tutup"; textSize = 10f; setTextColor(Color.WHITE); isChecked = prefs.getBoolean("MARKET_SLEEP_ENABLED", false); setPadding(0, 6, 0, 6) }; layout.addView(switchSleep)
        val switchDynamic = Switch(this).apply { text = "Auto-size lot"; textSize = 10f; setTextColor(Color.WHITE); isChecked = prefs.getBoolean("DYNAMIC_SIZING_ENABLED", false); setPadding(0, 6, 0, 6) }; layout.addView(switchDynamic)
        val switchMasterFirst = Switch(this).apply { text = "Prioritaskan MT5 / Broker Utama"; textSize = 10f; setTextColor(Color.WHITE); isChecked = prefs.getBoolean("PRIORITIZE_MASTER_BROKER", true); setPadding(0, 6, 0, 10) }; layout.addView(switchMasterFirst)
        layout.addView(Button(this).apply { text = "Susun Urutan Broker"; textSize = 11f; setBackgroundColor(Color.parseColor("#3F51B5")); setTextColor(Color.WHITE); setPadding(0, 10, 0, 10); setOnClickListener { showBrokerOrderEditorDialog(switchMasterFirst) } })
        layout.addView(Button(this).apply { text = "Export Data ke CSV"; textSize = 11f; setBackgroundColor(Color.parseColor("#00BCD4")); setTextColor(Color.WHITE); setPadding(0, 10, 0, 10); setOnClickListener { exportDataToCsv() } })
        val scroll = ScrollView(this).apply { addView(layout) }
        AlertDialog.Builder(this).setTitle("Konfigurasi V12.0").setView(scroll).setPositiveButton("Simpan") { d, _ ->
            try { SecurePrefs.saveEncrypted(this@MainActivity, "GROQ_API_KEY_SECURE", etApiKey.text.toString().trim()); SecurePrefs.saveEncrypted(this@MainActivity, "TWELVE_DATA_KEY_SECURE", etTwelveData.text.toString().trim()) } catch (_: Exception) { prefs.edit().putString("GROQ_API_KEY", etApiKey.text.toString().trim()).putString("TWELVE_DATA_KEY", etTwelveData.text.toString().trim()).apply() }
            prefs.edit().putFloat("ACCOUNT_EQUITY", etEquity.text.toString().toFloatOrNull()?.coerceIn(10f, 1_000_000f) ?: 1000f).putFloat("ESTIMATED_LOT", etLot.text.toString().toFloatOrNull()?.coerceIn(0.01f, 1f) ?: 0.02f).putBoolean("TRAP_BLOCK_ENABLED", switchTrap.isChecked).putBoolean("MARKET_SLEEP_ENABLED", switchSleep.isChecked).putBoolean("DYNAMIC_SIZING_ENABLED", switchDynamic.isChecked).putBoolean("PRIORITIZE_MASTER_BROKER", switchMasterFirst.isChecked).apply()
            lastMarketState = "IDLE"; try { PreCloseManager.resetState() } catch (_: Exception) { }; updateMarketSleepButton(); updateDashboard()
            try { HistoricalDataLoader.clearCache(); CandleCache.invalidate(); EconomicNewsFetcher.clearCache() } catch (_: Exception) { }
            Toast.makeText(this, "Tersimpan", Toast.LENGTH_SHORT).show(); d.dismiss()
        }.show()
    }

    private fun exportDataToCsv() {
        AlertDialog.Builder(this).setTitle("Export Data").setMessage("Pilih data:")
            .setItems(arrayOf("Trades (Closed)", "Manual Observations", "Pattern Stats", "Learning Rules")) { _, which ->
                lifecycleScope.launch { try { appendLog("Exporting..."); val file = withContext(Dispatchers.IO) { when (which) { 0 -> ReportExporter.exportTradesToCsv(this@MainActivity, db); 1 -> ReportExporter.exportObservationsToCsv(this@MainActivity, db); 2 -> ReportExporter.exportPatternStatsToCsv(this@MainActivity); 3 -> ReportExporter.exportRulesToCsv(this@MainActivity, db); else -> null } }; withContext(Dispatchers.Main) { if (file != null) { appendLog("Export: ${file.name}"); Toast.makeText(this@MainActivity, file.name, Toast.LENGTH_SHORT).show(); ReportExporter.shareFile(this@MainActivity, file, "Sentinel X Export") } else { appendLog("Tidak ada data"); Toast.makeText(this@MainActivity, "Tidak ada data", Toast.LENGTH_SHORT).show() } } } catch (e: Exception) { withContext(Dispatchers.Main) { appendLog("Export: ${e.message}") } } }
            }.setNegativeButton("Batal", null).show()
    }

    private fun initVoiceCommand() {
        voiceListener = VoiceCommandListener(this)
        lifecycleScope.launch { try { voiceListener?.onCommand?.collect { c -> if (c != null) { handleVoiceCommand(c); voiceListener?.clearCommand() } } } catch (e: CancellationException) { throw e } }
        lifecycleScope.launch { try { voiceListener?.recognizedText?.collect { t -> if (t.isNotEmpty() && !isFinishing) appendLog("Voice: \"$t\"") } } catch (e: CancellationException) { throw e } }
    }

    private fun initVoiceTraining() { try { voiceTrainingRecorder = VoiceTrainingRecorder(this); voiceTrainingRecorder?.initialize(); lifecycleScope.launch { try { voiceTrainingRecorder?.onResult?.collect { r -> if (r != null) { appendLog("Voice: ${r.text.take(80)}..."); trySaveButtonLabelFromInstruction(r.text); voiceTrainingRecorder?.saveToDatabase(r, db) { m -> appendLog(m) } } } } catch (e: CancellationException) { throw e } }; appendLog("Voice Training initialized") } catch (_: Exception) { } }

    private fun handleVoiceCommand(cmd: VoiceCommandListener.VoiceCommand) {
        when (cmd) {
            is VoiceCommandListener.VoiceCommand.EmergencyClose -> { stopServiceState(stopForegroundService = true); lifecycleScope.launch(Dispatchers.IO) { try { executeInstitutionalDispatch("CLOSE_ALL", "MT5", 0, 0) } catch (e: CancellationException) { throw e } catch (_: Exception) { } } }
            is VoiceCommandListener.VoiceCommand.PauseExecution -> { isPaused = true; updateDashboard(); speakOut("Ditahan") }
            is VoiceCommandListener.VoiceCommand.ResumeExecution -> { isPaused = false; updateDashboard(); speakOut("Dilanjutkan") }
            is VoiceCommandListener.VoiceCommand.ForceDecision -> { isPaused = false; val lot = cmd.lot ?: activeLotValue; val sl = cmd.sl ?: 0; val tp = cmd.tp ?: 0; appendLog("[Voice Force] ${cmd.side} | Lot: $lot | SL: $sl | TP: $tp"); speakOut("Eksekusi ${cmd.side} lot $lot"); lifecycleScope.launch(Dispatchers.IO) { try { executeInstitutionalDispatch(cmd.side, lot, sl, tp) } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Voice Force error: ${e.message}") } } }
            is VoiceCommandListener.VoiceCommand.AnalyzeNow -> { forceAnalysisNow = true; processNaturalLanguageCommand("Analisis pasar sekarang") }
            is VoiceCommandListener.VoiceCommand.ChangeStrategy -> processNaturalLanguageCommand("Ganti strategi ke ${cmd.name}")
            is VoiceCommandListener.VoiceCommand.AskAI -> { if (trySaveButtonLabelFromInstruction(cmd.question)) speakOut("Label tombol disimpan ke peta") else processNaturalLanguageCommand(cmd.question) }
            is VoiceCommandListener.VoiceCommand.ComplexCommand -> { appendLog("[Complex] ${cmd.rawText}"); if (trySaveButtonLabelFromInstruction(cmd.rawText)) speakOut("Label tombol disimpan ke peta") else processNaturalLanguageCommand(cmd.rawText) }
            is VoiceCommandListener.VoiceCommand.ComplexExplanation -> { appendLog("[Explanation] ${cmd.explanation}"); val s = trySaveButtonLabelFromInstruction(cmd.explanation); speakOut(if (s) "Label tombol disimpan ke peta" else "Baik, saya catat"); lifecycleScope.launch { try { val obs = db.masterDao().getOpenManualObservations().lastOrNull(); if (obs != null) SymbioticFeedbackEngine.recordUserOverride(this@MainActivity, db, obs.id, obs.decision, obs.regime, obs.rsiH1, cmd.explanation) { m -> appendLog(m) } else db.masterDao().insertTrainingExample(TrainingExample(title = "Penjelasan ${System.currentTimeMillis()}", description = cmd.explanation, exampleType = "TEXT", isActive = true)); appendLog("Penjelasan disimpan") } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Explanation error: ${e.message}") } } }
            is VoiceCommandListener.VoiceCommand.MultiCommand -> { appendLog("[Multi] ${cmd.commands.size} perintah"); lifecycleScope.launch { for (sc in cmd.commands) { try { delay(300L); handleVoiceCommand(sc) } catch (e: CancellationException) { throw e } catch (_: Exception) { } } } }
            is VoiceCommandListener.VoiceCommand.ToggleSetting -> { appendLog("[Toggle] ${cmd.setting} -> ${if (cmd.enabled) "ON" else "OFF"}"); when (cmd.setting) { "TRAP_BLOCK" -> { prefs.edit().putBoolean("TRAP_BLOCK_ENABLED", cmd.enabled).apply(); speakOut("Trap ${if (cmd.enabled) "diaktifkan" else "dimatikan"}") }; "MARKET_SLEEP" -> { prefs.edit().putBoolean("MARKET_SLEEP_ENABLED", cmd.enabled).apply(); lastMarketState = "IDLE"; try { PreCloseManager.resetState() } catch (_: Exception) { }; updateMarketSleepButton(); speakOut("Auto-sleep ${if (cmd.enabled) "diaktifkan" else "dimatikan"}") }; "VOICE_CONFIRM" -> { isVoiceEnabled = cmd.enabled; prefs.edit().putBoolean("VOICE_CONFIRM_ENABLED", cmd.enabled).apply() }; "AUTONOMOUS" -> { if (cmd.enabled && !isServiceActive) btnToggleService.performClick() else if (!cmd.enabled && isServiceActive) stopServiceState(stopForegroundService = true) } }; updateDashboard() }
            is VoiceCommandListener.VoiceCommand.QueryStatus -> { appendLog("[Query] ${cmd.query}"); processNaturalLanguageCommand(cmd.query) }
        }
    }

    private fun setupCommandInput() {
        val send = { val t = etCommandInput.text?.toString()?.trim().orEmpty(); if (t.isNotEmpty() || attachedImageBase64 != null) { etCommandInput.text?.clear(); processNaturalLanguageCommand(t) } }
        btnSendCommand.setOnClickListener { send() }
        etCommandInput.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_SEND) { send(); true } else false }
    }

    private fun processNaturalLanguageCommand(userInput: String) {
        if (trySaveButtonLabelFromInstruction(userInput)) { speakOut("Label tombol diperbarui di peta eksekusi"); return }
        val rm = Regex("""(?:alasan|karena|sebab)[\s:]+(.+)""", RegexOption.IGNORE_CASE).find(userInput)
        if (rm != null) { val ur = rm.groupValues[1].trim(); if (ur.isNotEmpty()) { appendLog("[Override] $ur"); lifecycleScope.launch { try { val obs = db.masterDao().getOpenManualObservations().lastOrNull(); if (obs != null) { SymbioticFeedbackEngine.recordUserOverride(this@MainActivity, db, obs.id, obs.decision, obs.regime, obs.rsiH1, ur) { m -> appendLog(m) }; speakOut("Baik Owner, alasan dicatat") } } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("Override error: ${e.message}") } }; return } }
        val lp = if (attachedImageBase64 != null) "$userInput [Lampiran]" else userInput
        appendLog("[User]: $lp"); conversationHistory.add(GroqCommandParser.ChatMessage("user", lp))
        lifecycleScope.launch {
            try {
                val strategies = withContext(Dispatchers.IO) { db.masterDao().getAllStrategies().map { it.strategyName } }
                val state = GroqCommandParser.SystemState(isServiceActive, isPaused, activeStrategyPrompt.take(50), activeLotPrompt.take(30), lastAiDecision, lastAnalysisResult?.reasoning ?: "Belum ada", totalTradesCounter, if (totalTradesCounter > 0) winsCounter * 100.0 / totalTradesCounter else 0.0, strategies, "Tersedia")
                val parsed = GroqCommandParser.parseUserCommand(this@MainActivity, userInput, state, conversationHistory.toList(), attachedImageBase64)
                attachedImageBase64 = null; findViewById<ImageView>(R.id.ivAttachedPreview)?.apply { setImageDrawable(null); visibility = View.GONE }
                if (parsed == null) { appendLog("Gagal proses perintah"); return@launch }
                conversationHistory.add(GroqCommandParser.ChatMessage("assistant", parsed.systemResponse)); while (conversationHistory.size > 10) conversationHistory.removeAt(0)
                appendLog("[Sentinel]: ${parsed.systemResponse}"); speakOut(parsed.systemResponse)
                if (parsed.requiresConfirmation) showConfirmationDialog(parsed, userInput) else executeCommandAction(parsed)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("[NLP] ${e.message}") }
        }
    }

    private fun showConfirmationDialog(cmd: GroqCommandParser.ParsedCommand, originalInput: String) {
        AlertDialog.Builder(this).setTitle("Konfirmasi").setMessage("Perintah: $originalInput\n${cmd.systemResponse}\nLanjutkan?")
            .setPositiveButton("Ya") { _, _ -> executeCommandAction(cmd) }.setNegativeButton("Batal", null).show()
    }

    private fun executeCommandAction(cmd: GroqCommandParser.ParsedCommand) {
        when (cmd.action) {
            "PAUSE_EXECUTION" -> { isPaused = true; updateDashboard(); appendLog("Ditahan") }
            "RESUME_EXECUTION" -> { isPaused = false; updateDashboard(); appendLog("Dilanjutkan") }
            "EMERGENCY_CLOSE" -> { stopServiceState(stopForegroundService = true); lifecycleScope.launch(Dispatchers.IO) { try { executeInstitutionalDispatch("CLOSE_ALL", "MT5", 0, 0) } catch (e: CancellationException) { throw e } catch (_: Exception) { } } }
            "FORCE_BUY" -> { val lot = cmd.parameters["lot"] ?: "MT5"; lifecycleScope.launch(Dispatchers.IO) { try { isPaused = false; executeInstitutionalDispatch("BUY", lot, 0, 0) } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("FORCE_BUY error: ${e.message}") } } }
            "FORCE_SELL" -> { val lot = cmd.parameters["lot"] ?: "MT5"; lifecycleScope.launch(Dispatchers.IO) { try { isPaused = false; executeInstitutionalDispatch("SELL", lot, 0, 0) } catch (e: CancellationException) { throw e } catch (e: Exception) { appendLog("FORCE_SELL error: ${e.message}") } } }
            "CHANGE_STRATEGY" -> { val name = cmd.parameters["strategyName"] ?: return; lifecycleScope.launch { try { val s = withContext(Dispatchers.IO) { db.masterDao().getAllStrategies() }; val idx = s.indexOfFirst { it.strategyName.contains(name, true) }; if (idx >= 0) { spinnerStrategy.setSelection(idx); applyStrategySelection(s[idx]); appendLog("Strategi aktif: ${s[idx].strategyName}") } } catch (e: CancellationException) { throw e } catch (_: Exception) { } } }
            "GET_STATUS" -> { appendLog("Aktif=$isServiceActive, Brokers=${dynamicBrokers.size}"); try { appendLog("Groq: ${GroqEngine.getCircuitStatus()}") } catch (_: Exception) { } }
            "GET_PERFORMANCE" -> { val wr = if (totalTradesCounter > 0) winsCounter * 100.0 / totalTradesCounter else 0.0; appendLog("Trade: $totalTradesCounter, WR: ${String.format(Locale.US, "%.1f", wr)}%") }
            "EXPLAIN_LAST_DECISION" -> appendLog(lastAnalysisResult?.reasoning ?: "Belum ada")
            "START_SERVICE" -> if (!isServiceActive) btnToggleService.performClick()
            "STOP_SERVICE" -> if (isServiceActive) stopServiceState(stopForegroundService = true)
            "ANALYZE_NOW" -> { forceAnalysisNow = true; appendLog("Memicu analisis pasar sekarang...") }
            "CHAT" -> {}
        }
    }

    private fun speakOut(txt: String) { if (isVoiceEnabled && isTtsReady) try { tts?.speak(txt, TextToSpeech.QUEUE_FLUSH, null, "") } catch (_: Exception) { } }
    override fun onInit(status: Int) { if (status == TextToSpeech.SUCCESS) { try { tts?.language = Locale("id", "ID") } catch (_: Exception) { try { tts?.language = Locale.US } catch (_: Exception) { } }; isTtsReady = true } }

    private fun appendLog(msg: String) {
        runOnUiThread {
            if (isFinishing || isDestroyed || !::tvLiveLog.isInitialized) return@runOnUiThread
            logHistory.add(msg); while (logHistory.size > 200) { if (logHistory.isNotEmpty()) logHistory.removeAt(0) else break }
            tvLiveLog.text = logHistory.joinToString("\n")
            findViewById<ScrollView>(R.id.scrollLog)?.post { findViewById<ScrollView>(R.id.scrollLog)?.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun openTargetApp(pkg: String): Boolean {
        return try { val i = packageManager.getLaunchIntentForPackage(pkg) ?: return false; i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i); true } catch (_: Exception) { false }
    }
}
