package com.example.mt5aiagent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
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
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var tvLogConsole: TextView
    private lateinit var btnStartAutonomous: Button
    private lateinit var btnEmergencyClose: Button
    private lateinit var autoCompleteStrategy: AutoCompleteTextView
    private lateinit var autoCompleteMode: AutoCompleteTextView
    private lateinit var tvWR: TextView
    private lateinit var tvTrades: TextView
    private lateinit var tvDD: TextView
    private lateinit var tvPF: TextView
    private lateinit var tvRegime: TextView
    private lateinit var tvEmotion: TextView
    private lateinit var tvConsensus: TextView
    private lateinit var tvActive: TextView
    private lateinit var etCommandNLP: EditText
    private lateinit var btnSendCommand: Button

    @Volatile private var isServiceActive = false
    @Volatile private var isPaused = false
    @Volatile private var lastAiDecision = "BUY"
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
        val timestamp: Long,
        val patternReportStr: String = "",
        val aggregatorReport: PatternAggregator.Report? = null,
        val appliedExampleIds: String = ""
    )

    private val pendingLock = Any()
    @Volatile private var pendingExecution: PendingExecution? = null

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

    private val strategyImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                StrategyEditorState.activeEditor?.handlePickedImage(uri)
            } catch (_: Exception) {
            }
        }
    }

    private val trainingDataImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                TrainingDataDialog.handlePickedImage(this, uri)
            } catch (_: Exception) {
            }
        }
    }

    private val commandImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            var originalBitmap: Bitmap? = null
            var previewBitmap: Bitmap? = null
            try {
                contentResolver.openInputStream(uri)?.use { inputStream ->
                    originalBitmap = BitmapFactory.decodeStream(inputStream)
                }
                val bmp = originalBitmap
                if (bmp != null) {
                    attachedImageBase64 = GroqEngine.bitmapToBase64Optimized(bmp)
                    previewBitmap = Bitmap.createScaledBitmap(bmp, 200, 200, true)
                    withContext(Dispatchers.Main) {
                        findViewById<ImageView>(R.id.ivAttachedPreview)?.apply {
                            setImageBitmap(previewBitmap)
                            visibility = View.VISIBLE
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                try {
                    originalBitmap?.recycle()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun safeCalculateAtr(candles: List<*>?): Double? {
        return try {
            if (candles == null || candles.isEmpty()) return null
            val cls = Class.forName("com.example.mt5aiagent.PartialScaleEngineAtHelper")
            val method = cls.methods.firstOrNull { it.name == "calculateAtr" } ?: return null
            method.invoke(null, candles) as? Double
        } catch (_: Exception) {
            null
        }
    }

    override fun onResume() {
        super.onResume()
        try {
            MT5AccessibilityService.instance?.setLogCallback { msg -> appendLog(msg) }
        } catch (_: Exception) {
        }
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
        masterPackageName = prefs.getString("MASTER_PACKAGE_NAME", "net.metaquotes.metatrader5")
            ?: "net.metaquotes.metatrader5"
        MT5AccessibilityService.masterPackageName = masterPackageName

        tvLogConsole = findViewById(R.id.tvLogConsole)
        btnStartAutonomous = findViewById(R.id.btnStartAutonomous)
        btnEmergencyClose = findViewById(R.id.btnEmergencyClose)
        autoCompleteStrategy = findViewById(R.id.autoCompleteStrategy)
        autoCompleteMode = findViewById(R.id.autoCompleteMode)
        tvWR = findViewById(R.id.tvWR)
        tvTrades = findViewById(R.id.tvTrades)
        tvDD = findViewById(R.id.tvDD)
        tvPF = findViewById(R.id.tvPF)
        tvRegime = findViewById(R.id.tvRegime)
        tvEmotion = findViewById(R.id.tvEmotion)
        tvConsensus = findViewById(R.id.tvConsensus)
        tvActive = findViewById(R.id.tvActive)
        etCommandNLP = findViewById(R.id.etCommandNLP)
        btnSendCommand = findViewById(R.id.btnSendCommand)

        findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)?.setOnClickListener {
            showSettingsDialog()
        }

        val initialLog = tvLogConsole.text?.toString()?.trim().orEmpty()
        if (initialLog.isNotEmpty()) {
            initialLog.lines().forEach { line ->
                if (line.isNotBlank()) logHistory.add(line)
            }
        }

        if (KillSwitchManager.isActive()) {
            appendLog("KILL SWITCH ACTIVE dari sesi sebelumnya")
        }

        try {
            RlPolicyReader.loadPolicy(this@MainActivity)
            appendLog("RL Policy loaded")
        } catch (_: Exception) {
        }

        loadBrokersFromDB()
        loadStrategiesFromDB()
        loadSymbolsFromDB()
        lifecycleScope.launch {
            try {
                DataCleanupManager.startAutoCleanup(this@MainActivity, db) { msg -> appendLog(msg) }
            } catch (_: Exception) {
            }
        }
        setupModeSelector()
        initVoiceCommand()
        initVoiceTraining()
        setupCommandInput()
        requestAllPermissions()
        updateDashboard()

        isVoiceEnabled = prefs.getBoolean("VOICE_CONFIRM_ENABLED", true)

        findViewById<Button>(R.id.btnBalance)?.setOnClickListener {
            processNaturalLanguageCommand("Cek saldo dan status akun.")
        }
        findViewById<Button>(R.id.btnPositions)?.setOnClickListener {
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val openCount = db.masterDao().getUnclosedTrades().size
                    appendLog("Posisi terbuka saat ini: $openCount")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    appendLog("Posisi error: ${e.message}")
                }
            }
        }
        findViewById<Button>(R.id.btnProfit)?.setOnClickListener {
            processNaturalLanguageCommand("Bagaimana performa dan profit saat ini?")
        }
        findViewById<Button>(R.id.btnStats)?.setOnClickListener {
            try {
                AnalyticsDashboardDialog.show(this, db)
            } catch (_: Exception) {
                processNaturalLanguageCommand("Bagaimana status sistem?")
            }
        }

        btnStartAutonomous.setOnClickListener {
            if (KillSwitchManager.isActive()) {
                AlertDialog.Builder(this)
                    .setTitle("KILL SWITCH ACTIVE")
                    .setMessage("Reset Kill Switch?")
                    .setPositiveButton("RESET") { _, _ ->
                        KillSwitchManager.deactivate(this)
                        btnStartAutonomous.isEnabled = true
                        btnStartAutonomous.text = "MULAI OTONOM 24/7 (V12.0)"
                        btnStartAutonomous.backgroundTintList =
                            ContextCompat.getColorStateList(this, android.R.color.holo_green_dark)
                        appendLog("Kill Switch reset")
                    }
                    .setNegativeButton("Batal", null)
                    .show()
                return@setOnClickListener
            }

            if (!isServiceActive) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    Toast.makeText(this, "Butuh Android 11+", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                if (MT5AccessibilityService.instance == null) {
                    Toast.makeText(this, "Aktifkan Aksesibilitas dulu!", Toast.LENGTH_LONG).show()
                    appendLog("Aksesibilitas belum aktif")
                    return@setOnClickListener
                }
                val sIntent = Intent(this, TradingAgentService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(sIntent)
                } else {
                    startService(sIntent)
                }
                isServiceActive = true
                isPaused = false
                btnStartAutonomous.text = "MATIKAN LAYANAN"
                btnStartAutonomous.backgroundTintList =
                    ContextCompat.getColorStateList(this, android.R.color.holo_red_dark)
                startAiAutonomousLoop()
                appendLog("Sentinel X V12.0 Aktif")
                speakOut("Sistem V12.0 aktif")
            } else {
                stopServiceState(stopForegroundService = true)
            }
        }

        btnEmergencyClose.setOnClickListener { showEmergencyConfirmation() }

        try {
            MT5AccessibilityService.instance?.setLogCallback { msg -> appendLog(msg) }
        } catch (_: Exception) {
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                MlPatternDetector.initialize(this@MainActivity)
                appendLog("ML Pattern: ${MlPatternDetector.getStatus()}")
                appendLog("GPU Info: ${MlPatternDetector.getGpuInfo()}")
                val tc = try {
                    db.masterDao().getActiveTrainingCount()
                } catch (_: Exception) {
                    0
                }
                if (tc > 0) appendLog("Training: $tc active")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appendLog("ML init: ${e.message}")
            }
        }

        try {
            OcrHealthMonitor.registerFailingCallback { key ->
                appendLog("OCR FAILING: $key")
                try {
                    speakOut("O-C-R gagal")
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun requestAllPermissions() {
        val perms = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            perms.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (perms.isNotEmpty()) requestPermissions(perms.toTypedArray(), REQ_AUDIO)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_AUDIO || requestCode == REQ_AUDIO_ONLY) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (!granted) appendLog("Izin mikrofon ditolak")
        }
    }

    override fun onDestroy() {
        try {
            PatternStatsDialog.dismissAll()
        } catch (_: Exception) {
        }
        try {
            TrainingDataDialog.dismissAll()
        } catch (_: Exception) {
        }
        try {
            ManualTradeDashboardDialog.dismissAll()
        } catch (_: Exception) {
        }
        stopServiceState(stopForegroundService = false)
        try {
            voiceListener?.destroy()
        } catch (_: Exception) {
        }
        try {
            voiceTrainingRecorder?.destroy()
        } catch (_: Exception) {
        }
        try {
            MlPatternDetector.release()
        } catch (_: Exception) {
        }
        try {
            tts?.stop()
        } catch (_: Exception) {
        }
        try {
            tts?.shutdown()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    private fun updateDashboard() {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            val stats = lastCachedStats
            tvWR.text = if (stats != null) String.format(Locale.US, "%.0f%%", stats.winRate) else "--"
            tvTrades.text = if (stats != null) stats.totalTrades.toString() else "--"
            tvPF.text = if (stats != null) String.format(Locale.US, "%.2f", stats.profitFactor) else "--"
            val dec = lastHybridDecision
            tvRegime.text = if (dec != null) "Regime: ${dec.regime.name}" else "Regime: --"
            tvEmotion.text = if (dec != null) {
                "Emotion: ${dec.emotion.name} (${(dec.emotionIntensity * 100).toInt()}%)"
            } else {
                "Emotion: --"
            }
            tvConsensus.text = if (dec != null) {
                "Consensus: ${(dec.consensusScore * 100).toInt()}% -> ${dec.decision}"
            } else {
                "Consensus: --"
            }
            tvActive.text = if (isServiceActive) {
                if (isPaused) "Active: PAUSED" else "Active: ON"
            } else {
                "Active: OFF"
            }
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val dd = calculateDrawdown()
                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed) {
                        tvDD.text = if (dd > 0) String.format(Locale.US, "-%.1f%%", dd) else "0%"
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            try {
                val allClosed = db.masterDao().getClosedTrades(500)
                totalTradesCounter = allClosed.size
                winsCounter = allClosed.count { it.outcome == "WIN" }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun calculateDrawdown(): Double = withContext(Dispatchers.IO) {
        try {
            val trades = db.masterDao().getClosedTrades(500).sortedBy { it.timestamp }
            if (trades.isEmpty()) return@withContext 0.0
            var equity = 0.0
            var peak = 0.0
            var maxDD = 0.0
            for (trade in trades) {
                equity += (trade.pnlPoints ?: 0).toDouble()
                if (equity > peak) peak = equity
                val dd = peak - equity
                if (dd > maxDD) maxDD = dd
            }
            if (peak > 0) (maxDD / peak) * 100.0 else 0.0
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            0.0
        }
    }

    private fun stopServiceState(stopForegroundService: Boolean = true) {
        synchronized(pendingLock) { pendingExecution = null }
        fastEyeJob?.cancel()
        fastEyeJob = null
        slowGroqJob?.cancel()
        slowGroqJob = null
        dashboardRefreshJob?.cancel()
        dashboardRefreshJob = null
        adaptationJob?.cancel()
        adaptationJob = null
        marketWatchJob?.cancel()
        marketWatchJob = null
        hedgeGridJob?.cancel()
        hedgeGridJob = null
        manualTradeMonitor?.stop()
        manualTradeMonitor = null
        coPilotAdvisor?.stop()
        coPilotAdvisor = null
        try {
            BotTradeTracker.reset()
        } catch (_: Exception) {
        }
        try {
            GroqResponseCache.clear()
        } catch (_: Exception) {
        }
        lastMarketState = "IDLE"
        try {
            PreCloseManager.resetState()
        } catch (_: Exception) {
        }
        try {
            AutoHedgeEngine.reset()
        } catch (_: Exception) {
        }
        try {
            AutoHedgeGridEngine.reset()
        } catch (_: Exception) {
        }
        try {
            SymbioticFeedbackEngine.reset()
        } catch (_: Exception) {
        }
        try {
            HedgeRecoveryEngine.clearAll()
        } catch (_: Exception) {
        }
        synchronized(scaleStates) { scaleStates.clear() }
        synchronized(scaleInPlans) { scaleInPlans.clear() }
        synchronized(scaleOutPlans) { scaleOutPlans.clear() }
        precisionEngine?.stop()
        precisionEngine = null
        trailingTracker = null
        hybridOrchestrator = null
        entryQualityTracker?.shutdown()
        entryQualityTracker = null
        outcomeTracker?.stop()
        outcomeTracker = null
        fastMonitor?.stop()
        fastMonitor = null
        quotaSaver = null
        newsPauseManager = null
        forceAnalysisNow = false
        lastKnownPrice = null
        lastAnalysisCompleteTime = 0L
        isServiceActive = false
        isPaused = false
        try {
            RealTimeEyeTracker.resetState()
        } catch (_: Exception) {
        }
        try {
            EventTrigger.reset()
        } catch (_: Exception) {
        }
        try {
            EventBus.clearAll()
        } catch (_: Exception) {
        }
        isGroqThinking = false
        try {
            OcrHealthMonitor.reset()
        } catch (_: Exception) {
        }
        try {
            IndicatorCalibrator.cancelWizard()
        } catch (_: Exception) {
        }
        try {
            WickAnalyzer.invalidateCache()
        } catch (_: Exception) {
        }
        if (stopForegroundService) {
            try {
                stopService(Intent(this, TradingAgentService::class.java))
            } catch (_: Exception) {
            }
        }
        if (::btnStartAutonomous.isInitialized) {
            btnStartAutonomous.text = "MULAI OTONOM 24/7 (V12.0)"
            btnStartAutonomous.backgroundTintList =
                ContextCompat.getColorStateList(this, android.R.color.holo_green_dark)
        }
        updateDashboard()
        appendLog("Layanan dihentikan")
    }

    private fun trapIsAgainstDecision(trapType: String, decision: String): Boolean {
        val bearishTrap = trapType.contains("BULL_TRAP") || trapType.contains("FAKE_BREAKOUT_UP") ||
            trapType.contains("STOP_HUNT_UP") || trapType.contains("LIQUIDITY_SWEEP_UP")
        val bullishTrap = trapType.contains("BEAR_TRAP") || trapType.contains("FAKE_BREAKOUT_DOWN") ||
            trapType.contains("STOP_HUNT_DOWN") || trapType.contains("LIQUIDITY_SWEEP_DOWN")
        return (bearishTrap && decision == "BUY") || (bullishTrap && decision == "SELL")
    }

    private fun showEmergencyConfirmation() {
        AlertDialog.Builder(this)
            .setTitle("EMERGENCY")
            .setMessage("Pilih tindakan:\n\n- CLOSE ALL: Tutup semua posisi\n- KILL SWITCH: Stop SEMUA activity\n- Batal")
            .setPositiveButton("CLOSE ALL") { _, _ -> executeEmergencyClose() }
            .setNeutralButton("KILL SWITCH") { _, _ -> executeKillSwitch() }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun executeEmergencyClose() {
        appendLog("EMERGENCY CLOSE initiated")
        speakOut("Menutup paksa seluruh posisi")
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val svc = MT5AccessibilityService.instance
                if (svc == null) {
                    appendLog("Aksesibilitas tidak aktif")
                    return@launch
                }
                val brokers = db.masterDao().getAllBrokers()
                var totalClosed = 0
                for (broker in brokers) {
                    try {
                        openTargetApp(broker.packageName)
                        delay(1500L)
                        val success = svc.executeInstitutionalOrder(broker.packageName, "CLOSE_ALL", db, "MT5", 0, 0)
                        if (success) totalClosed++
                    } catch (_: Exception) {
                    }
                }
                withContext(Dispatchers.Main) {
                    appendLog("${totalClosed}/${brokers.size} broker ditutup")
                    Toast.makeText(this@MainActivity, "Emergency close selesai", Toast.LENGTH_LONG).show()
                    try {
                        NotificationManager.notifyEmergencyClose(this@MainActivity, totalClosed, brokers.size)
                    } catch (_: Exception) {
                    }
                }
                stopServiceState(stopForegroundService = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appendLog("Emergency: ${e.message}")
            }
        }
    }

    private fun executeKillSwitch() {
        AlertDialog.Builder(this)
            .setTitle("KILL SWITCH")
            .setMessage("Bot akan berhenti TOTAL sampai reset. Lanjutkan?")
            .setPositiveButton("AKTIFKAN") { _, _ ->
                KillSwitchManager.activate(this)
                stopServiceState(stopForegroundService = true)
                appendLog("KILL SWITCH ACTIVATED")
                speakOut("Kill switch aktif. Bot berhenti total.")
                btnStartAutonomous.isEnabled = false
                btnStartAutonomous.text = "KILL SWITCH ACTIVE"
                btnStartAutonomous.backgroundTintList =
                    ContextCompat.getColorStateList(this, android.R.color.holo_red_dark)
                Toast.makeText(this, "Kill Switch aktif", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun checkScaleOutAndHedge(currentPrice: Double, serviceInstance: MT5AccessibilityService) {
        if (isScaleHedgeRunning) return
        isScaleHedgeRunning = true
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val openTrades = db.masterDao().getUnclosedTrades()

                for (trade in openTrades) {
                    try {
                        val plan = synchronized(scaleOutPlans) { scaleOutPlans[trade.id] } ?: continue
                        val state = synchronized(scaleStates) { scaleStates[trade.id] } ?: continue
                        if (state.isFullyClosed) continue
                        val isBuy = trade.decision.contains("BUY", true)
                        val nextExit = PartialScaleEngine.checkNextExit(plan, state, currentPrice, trade.entryPrice, isBuy)
                            ?: continue
                        val closePercent = nextExit.lotPercent.toInt()
                        val vol = trade.lotSize.toDoubleOrNull() ?: 0.02
                        appendLog("Scale-OUT: ${closePercent}% @ ${nextExit.profitTargetPoints}pts")
                        val success = serviceInstance.closePartialPosition(
                            masterPackageName,
                            trade.entryPrice,
                            closePercent,
                            vol,
                            isBuy
                        )
                        if (success) {
                            synchronized(scaleStates) {
                                scaleStates[trade.id] = PartialScaleEngine.updateStateAfterExit(state, nextExit, vol)
                            }
                            appendLog("Partial closed ${closePercent}% (${nextExit.triggerCondition})")
                            val updatedState = synchronized(scaleStates) { scaleStates[trade.id] }
                            if (updatedState?.isFullyClosed == true) {
                                synchronized(scaleOutPlans) { scaleOutPlans.remove(trade.id) }
                                synchronized(scaleStates) { scaleStates.remove(trade.id) }
                                finalizeClosedTrade(trade, currentPrice, "SCALE_OUT_FULL")
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        appendLog("Scale-out #${trade.id}: ${e.message}")
                    }
                }

                for (trade in openTrades) {
                    try {
                        val plan = HedgeRecoveryEngine.analyzeForHedge(trade, currentPrice)
                        if (plan != null && plan.shouldHedge) {
                            appendLog(HedgeRecoveryEngine.formatPlanForPrompt(plan))
                            HedgeRecoveryEngine.activateRecovery(plan, trade, currentPrice)
                            val success = executeInstitutionalDispatchAndReport(
                                plan.hedgeDecision,
                                plan.hedgeLot,
                                plan.hedgeSLPoints,
                                plan.hedgeTPPoints
                            )
                            if (success) {
                                appendLog("Hedge opened: ${plan.hedgeDecision} ${plan.hedgeLot}")
                                NotificationManager.notifyTradeOpened(
                                    this@MainActivity,
                                    activeSymbol,
                                    plan.hedgeDecision,
                                    plan.hedgeLot,
                                    currentPrice,
                                    plan.hedgeSLPoints,
                                    plan.hedgeTPPoints
                                )
                            } else {
                                HedgeRecoveryEngine.deactivateRecovery(trade.id)
                                appendLog("Hedge execution failed")
                            }
                        }
                        val activeState = HedgeRecoveryEngine.getActiveRecovery(trade.id)
                        if (activeState != null) {
                            val closeSignal = HedgeRecoveryEngine.checkRecoveryClose(activeState, currentPrice)
                            if (closeSignal != null && closeSignal.shouldClose) {
                                appendLog("RECOVERY CLOSE: ${closeSignal.reason}")
                                val hedgeIsBuy = activeState.hedgeDecision == "BUY"
                                val closed = serviceInstance.closePositionAt(
                                    masterPackageName,
                                    activeState.hedgeEntryPrice,
                                    hedgeIsBuy
                                )
                                if (closed) {
                                    val originalIsBuy = trade.decision.contains("BUY", true)
                                    serviceInstance.closePositionAt(masterPackageName, trade.entryPrice, originalIsBuy)
                                    HedgeRecoveryEngine.deactivateRecovery(trade.id)
                                    finalizeClosedTrade(trade, currentPrice, "RECOVERY_CLOSE")
                                    appendLog("Recovery complete (${closeSignal.urgency})")
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        appendLog("Hedge #${trade.id}: ${e.message}")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appendLog("Scale/Hedge: ${e.message}")
            } finally {
                isScaleHedgeRunning = false
            }
        }
    }

    private suspend fun finalizeClosedTrade(trade: TradeMemory, exitPrice: Double, reason: String) {
        try {
            val isBuy = trade.decision.contains("BUY", true)
            val raw = (exitPrice - trade.entryPrice) / 0.01
            val pnl = (if (isBuy) raw else -raw).toInt()
            val outcome = when {
                pnl > 0 -> "WIN"
                pnl < 0 -> "LOSS"
                else -> "BE"
            }
            db.masterDao().updateTradeOutcome(trade.id, outcome, pnl, System.currentTimeMillis())
            trailingTracker?.unregister(trade.id)
            appendLog("CLOSED: $outcome #${trade.id} ($pnl pts) [$reason]")
            try {
                NotificationManager.notifyTradeClosed(this@MainActivity, activeSymbol, outcome, pnl)
            } catch (_: Exception) {
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            appendLog("Finalize #${trade.id}: ${e.message}")
        }
    }

    private fun startAiAutonomousLoop() {
        val serviceInstance = MT5AccessibilityService.instance
        if (serviceInstance == null) {
            appendLog("Accessibility Service tidak aktif")
            Toast.makeText(this@MainActivity, "Aktifkan Aksesibilitas dulu!", Toast.LENGTH_LONG).show()
            isServiceActive = false
            btnStartAutonomous.text = "MULAI OTONOM 24/7 (V12.0)"
            btnStartAutonomous.backgroundTintList =
                ContextCompat.getColorStateList(this@MainActivity, android.R.color.holo_green_dark)
            updateDashboard()
            return
        }

        updateDashboard()
        quotaSaver = QuotaSaver(this)
        appendLog("QuotaSaver aktif - ${quotaSaver?.getRemainingToday()} kuota tersisa")

        newsPauseManager = NewsPauseManager(this)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                newsPauseManager?.refreshIfNeeded(force = true)
                appendLog("News: ${newsPauseManager?.getEventCount() ?: 0} events")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }

        trailingTracker = TrailingStopTracker(this, db) { msg -> appendLog(msg) }
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                trailingTracker?.registerFromDb()
                appendLog("Trailing: ${trailingTracker?.getActiveCount() ?: 0} aktif")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }

        fastMonitor = FastPriceMonitor(serviceInstance, { bid, ask ->
            val price = ask ?: bid
            if (price != null) {
                lastKnownPrice = price
                synchronized(localPriceBuffer) {
                    localPriceBuffer.addLast(price)
                    while (localPriceBuffer.size > 20) localPriceBuffer.removeFirst()
                }
                entryQualityTracker?.onPriceUpdate(price)
                hybridOrchestrator?.onPriceUpdate(price)
                val nowScaleMs = System.currentTimeMillis()
                if (nowScaleMs - lastScaleCheckMs >= 5_000L) {
                    lastScaleCheckMs = nowScaleMs
                    checkScaleOutAndHedge(price, serviceInstance)
                }
                val actions = trailingTracker?.onPriceUpdate(price) ?: emptyList()
                if (actions.isNotEmpty()) {
                    lifecycleScope.launch(Dispatchers.IO) {
                        try {
                            for (action in actions) {
                                if (action is TrailingStopTracker.Action.MoveSL) {
                                    appendLog(action.reason)
                                    val ok = serviceInstance.modifyPositionSL(
                                        masterPackageName,
                                        action.entryPrice,
                                        action.newSL,
                                        action.isBuy
                                    )
                                    if (ok) {
                                        appendLog("SL updated")
                                        trailingTracker?.persistState(action.tradeId)
                                    } else {
                                        appendLog("SL update gagal")
                                    }
                                } else if (action is TrailingStopTracker.Action.PartialClose) {
                                    appendLog(action.reason)
                                    val trade = db.masterDao().getUnclosedTrades().firstOrNull { it.id == action.tradeId }
                                    val vol = trade?.lotSize?.toDoubleOrNull() ?: 0.02
                                    val ok = serviceInstance.closePartialPosition(
                                        masterPackageName,
                                        action.entryPrice,
                                        action.closePercent,
                                        vol,
                                        action.isBuy
                                    )
                                    if (ok) trailingTracker?.persistState(action.tradeId)
                                    else appendLog("Partial close gagal")
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            appendLog("Trailing: ${e.message}")
                        }
                    }
                }
            }
        }, { reason, type ->
            appendLog("TRIGGER [$type]: $reason")
            forceAnalysisNow = true
        })

        fastMonitor?.updateTriggerSet(TriggerConditionEngine.parse(activeStrategyTriggerJson))
        fastMonitor?.start(lifecycleScope)

        entryQualityTracker = EntryQualityTracker(db) { msg -> appendLog(msg) }
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                db.masterDao().getUnclosedTrades().forEach { entryQualityTracker?.registerOpenTrade(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }

        outcomeTracker = TradeOutcomeTracker(serviceInstance, db, masterPackageName) { msg ->
            appendLog(msg)
            try {
                if (msg.contains("CLOSED:", true)) {
                    val outcome = when {
                        msg.contains("WIN", true) -> "WIN"
                        msg.contains("LOSS", true) -> "LOSS"
                        else -> "BE"
                    }
                    NotificationManager.notifyTradeClosed(this@MainActivity, activeSymbol, outcome, 0)
                }
            } catch (_: Exception) {
            }
        }
        outcomeTracker?.start(lifecycleScope)

        hybridOrchestrator = HybridOrchestrator(this, db) { msg -> appendLog(msg) }
        appendLog("Hybrid Orchestrator aktif")

        precisionEngine = PrecisionEntryEngine(serviceInstance, { msg -> appendLog(msg) }, {
            val pending = synchronized(pendingLock) {
                val p = pendingExecution
                pendingExecution = null
                p
            }
            if (pending != null && isServiceActive) {
                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        if (prefs.getBoolean("MARKET_SLEEP_ENABLED", false)) {
                            val msPrec = MarketScheduleManager.getState(MarketScheduleManager.Config(enabled = true))
                            if (msPrec != MarketScheduleManager.State.OPEN) {
                                appendLog("Precision dibatalkan: market ${msPrec.name}")
                                return@launch
                            }
                        }
                        val entry = lastKnownPrice ?: pending.targetEntryPrice
                        if (entry >= 100) {
                            appendLog("Precision FIRE @ $entry")
                            val adjustedLot = applyEmotionMultiplier(activeLotValue, pending.decision.emotionMultiplier)
                            val ok = executeInstitutionalDispatchAndReport(
                                pending.decision.decision,
                                adjustedLot,
                                pending.decision.slPoints,
                                pending.decision.tpPoints
                            )
                            if (ok) {
                                saveTradeWithHybridContext(
                                    pending.decision,
                                    pending.snapshots,
                                    pending.confluence,
                                    adjustedLot,
                                    entry,
                                    pending.patternReportStr,
                                    pending.aggregatorReport,
                                    pending.appliedExampleIds
                                )
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        appendLog("Precision: ${e.message}")
                    }
                }
            }
        })
        precisionEngine?.configureStatePolling(10_000L, 3_000L, 500L)
        precisionEngine?.start(lifecycleScope)
        appendLog("Precision Engine aktif")

        manualTradeMonitor = ManualTradeMonitor(this@MainActivity, db, masterPackageName) { msg -> appendLog(msg) }
        manualTradeMonitor?.start(lifecycleScope)
        appendLog("Manual Trade Learning active")

        coPilotAdvisor = CoPilotAdvisor(this@MainActivity, { msg -> appendLog(msg) }, { voice -> speakOut(voice) }, { true })
        coPilotAdvisor?.start(lifecycleScope)

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                while (isServiceActive && isActive) {
                    delay(15 * 60_000L)
                    if (isServiceActive && isActive) {
                        BehavioralPatternDeriver.deriveRules(this@MainActivity, db) { msg -> appendLog(msg) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }

        dashboardRefreshJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                updateDashboard()
                while (isServiceActive && isActive) {
                    delay(30_000L)
                    updateDashboard()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appendLog("Dashboard: ${e.message}")
            }
        }

        adaptationJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                delay(15 * 60 * 1000L)
                while (isServiceActive && isActive) {
                    try {
                        val strategies = db.masterDao().getAllStrategies()
                        val trades = db.masterDao().getClosedTrades(500)
                        hybridOrchestrator?.runAdaptation(strategies, trades)
                        withContext(Dispatchers.Main) { loadStrategiesFromDB() }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        appendLog("Adaptation: ${e.message}")
                    }
                    delay(30 * 60 * 1000L)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appendLog("Adaptation: ${e.message}")
            }
        }

        marketWatchJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                appendLog("Market Watch started")
                delay(5_000L)
                while (isServiceActive && isActive) {
                    try {
                        PreCloseManager.checkAndAct(
                            this@MainActivity,
                            db,
                            lastKnownPrice,
                            { msg -> appendLog(msg) },
                            { reason ->
                                appendLog("CLOSE ALL: $reason")
                                executeInstitutionalDispatchAndReport("CLOSE_ALL", "MT5", 0, 0)
                            }
                        )
                        updateDashboard()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        appendLog("Market watch: ${e.message}")
                    }
                    delay(30_000L)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appendLog("Market watch: ${e.message}")
            }
        }

        hedgeGridJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                appendLog("Hedge Grid started")
                delay(15_000L)
                while (isServiceActive && isActive) {
                    try {
                        val cp = lastKnownPrice
                        if (cp != null && cp > 100) {
                            try {
                                AutoHedgeGridEngine.checkAndRun(
                                    this@MainActivity,
                                    db,
                                    cp,
                                    { msg -> appendLog(msg) },
                                    { decision, lot, sl, tp ->
                                        executeInstitutionalDispatchAndReport(decision, lot, sl, tp)
                                    },
                                    { executeInstitutionalDispatchAndReport("CLOSE_ALL", "MT5", 0, 0) }
                                )
                            } catch (_: Exception) {
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        appendLog("Hedge Grid: ${e.message}")
                    }
                    delay(30_000L)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appendLog("Hedge Grid: ${e.message}")
            }
        }

        fastEyeJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                RealTimeEyeTracker.resetState()
                EventTrigger.reset()
                EventBus.clearAll()
                appendLog("FAST LOOP started")
                var cycleCount = 0
                while (isServiceActive && isActive) {
                    val cycleStart = System.currentTimeMillis()
                    if (isPaused) {
                        delay(500)
                        continue
                    }
                    if (prefs.getBoolean("MARKET_SLEEP_ENABLED", false)) {
                        val ms = MarketScheduleManager.getState(MarketScheduleManager.Config(enabled = true))
                        if (ms == MarketScheduleManager.State.SLEEPING || ms == MarketScheduleManager.State.HARD_CLOSE) {
                            delay(60_000L)
                            continue
                        }
                        val sr = try {
                            PreCloseManager.getSleepReason()
                        } catch (_: Exception) {
                            "NONE"
                        }
                        if (ms == MarketScheduleManager.State.PRE_CLOSE && (sr == "ALL_PROFIT_CLOSED" || sr == "HARD_CLOSED")) {
                            delay(60_000L)
                            continue
                        }
                    }
                    val bmp = try {
                        serviceInstance.captureScreenshotSilent()
                    } catch (_: Exception) {
                        null
                    }
                    if (bmp == null) {
                        delay(2000)
                        continue
                    }
                    try {
                        val visualReport = RealTimeEyeTracker.scan(this@MainActivity, bmp)
                        val localVision = LocalVisionEngine.analyzeChart(this@MainActivity, bmp)
                        try {
                            val chartIndicators = ChartOcrEngine.scanChartEnhanced(this@MainActivity, bmp)
                            if (chartIndicators.hasAnyValue() && ChartOcrEngine.isReliable(chartIndicators)) {
                                if (cycleCount % 10 == 0) appendLog(chartIndicators.formatForPrompt())
                            }
                        } catch (_: Exception) {
                        }

                        var tempAggregatorReport: PatternAggregator.Report? = null
                        if (cycleCount % 3 == 0) {
                            try {
                                val cr = CandleCache.get(this@MainActivity, activeSymbol, "15min", 20)
                                if (cr.candles.size >= 5) {
                                    tempAggregatorReport = PatternAggregator.aggregate(this@MainActivity, cr.candles, bmp)
                                    try {
                                        val traps = TrapDetector.detect(cr.candles)
                                        if (traps.isNotEmpty()) {
                                            traps.forEach { t ->
                                                EventBus.push(
                                                    EventBus.TradingEvent(
                                                        "TRAP_${t.trapType}",
                                                        System.currentTimeMillis(),
                                                        if (t.severity >= 2) 3 else 2,
                                                        t.detail,
                                                        "age=${t.candleAge}"
                                                    )
                                                )
                                            }
                                            appendLog("${traps.size} trap(s): ${traps.joinToString(", ") { it.trapType }}")
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        if (cycleCount % 30 == 0) appendLog("Trap: ${e.message}")
                                    }
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                            }
                        }
                        val pushed = EventTrigger.analyzeAndPush(visualReport, tempAggregatorReport, localVision, lastKnownPrice)
                        if (pushed > 0) {
                            val stats = EventBus.getStats()
                            appendLog("$pushed event(s) | buffer: ${stats.totalEvents} (H=${stats.highPriority})")
                        }
                        cycleCount++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (cycleCount % 30 == 0) appendLog("FAST: ${e.message}")
                    } finally {
                        try {
                            bmp.recycle()
                        } catch (_: Exception) {
                        }
                    }
                    val elapsed = System.currentTimeMillis() - cycleStart
                    delay((2000L - elapsed).coerceAtLeast(500L))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appendLog("FAST: ${e.message}")
            }
        }

        slowGroqJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                appendLog("SLOW LOOP started")
                delay(10_000L)
                while (isServiceActive && isActive) {
                    delay(5000L)
                    if (isPaused) {
                        if (forceAnalysisNow) {
                            forceAnalysisNow = false
                            appendLog("Analisis tertahan karena eksekusi sedang PAUSED")
                        }
                        continue
                    }
                    if (isGroqThinking) continue
                    if (prefs.getBoolean("MARKET_SLEEP_ENABLED", false)) {
                        val ms = MarketScheduleManager.getState(MarketScheduleManager.Config(enabled = true))
                        if (ms == MarketScheduleManager.State.SLEEPING) {
                            if (lastMarketState != "SLEEPING_LOGGED") {
                                appendLog("SLEEPING")
                                lastMarketState = "SLEEPING_LOGGED"
                            }
                            EventBus.markGroqCalled()
                            delay(60_000L)
                            continue
                        }
                        if (ms == MarketScheduleManager.State.PRE_CLOSE || ms == MarketScheduleManager.State.HARD_CLOSE) {
                            appendLog("${ms.name} - no new entry")
                            EventBus.markGroqCalled()
                            delay(30_000L)
                            continue
                        }
                        if (lastMarketState == "SLEEPING_LOGGED") lastMarketState = "IDLE"
                    }
                    val decision = EventBus.shouldCallGroq()
                    if (!decision.shouldCall && !forceAnalysisNow) continue
                    forceAnalysisNow = false
                    isGroqThinking = true
                    try {
                        appendLog("GROQ TRIGGER: ${decision.reason.ifBlank { "Manual/Forced analysis" }}")
                        val analyzer = MultiTimeframeAnalyzer(serviceInstance)
                        val snapshots = analyzer.analyze(activeTimeframes) { msg -> appendLog(msg) }
                        if (snapshots.isEmpty()) {
                            appendLog("No snapshots")
                            continue
                        }

                        var confluenceResult: MultiTfConfluence.ConfluenceResult? = null
                        try {
                            confluenceResult = MultiTfConfluence.analyze(snapshots)
                            if (confluenceResult.confidence >= 0.6f) {
                                appendLog(confluenceResult.formatForPrompt())
                            }
                        } catch (_: Exception) {
                        }

                        val indicatorData = analyzer.formatForPrompt(snapshots)
                        val confluence = analyzer.detectConfluence(snapshots)
                        val h1 = snapshots["H1"]
                        val m5 = snapshots["M5"]
                        val m15 = snapshots["M15"]
                        val bmp = try {
                            serviceInstance.captureScreenshotSilent()
                        } catch (_: Exception) {
                            null
                        }
                        if (bmp == null) {
                            appendLog("Groq screenshot gagal")
                            continue
                        }

                        var tempAggregatorReport: PatternAggregator.Report? = null
                        var patternReportStr = ""
                        try {
                            val cr = CandleCache.get(this@MainActivity, activeSymbol, "15min", 20)
                            if (cr.candles.size >= 5) {
                                val agg = PatternAggregator.aggregate(this@MainActivity, cr.candles, bmp)
                                tempAggregatorReport = agg
                                if (agg != null && agg.isValid) {
                                    patternReportStr = PatternAggregator.formatForPrompt(agg)
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                        }

                        val visualReport = RealTimeEyeTracker.scan(this@MainActivity, bmp)
                        val visualReportStr = RealTimeEyeTracker.formatForPrompt(visualReport)
                        try {
                            bmp.recycle()
                        } catch (_: Exception) {
                        }

                        val recentEvents = EventBus.getRecentEvents(3 * 60_000L)
                        val eventsStr = if (recentEvents.isEmpty()) {
                            "(no events)"
                        } else {
                            recentEvents.filter { !it.type.startsWith("TRAP_") }
                                .joinToString("\n") { "  [${it.type}] ${it.details}" }
                                .ifBlank { "(only trap)" }
                        }
                        val trapEvents = recentEvents.filter { it.type.startsWith("TRAP_") }
                        val trapWarning = if (trapEvents.isNotEmpty()) {
                            trapEvents.take(5)
                                .joinToString("\n") { "  ${it.type.removePrefix("TRAP_")}: ${it.details.take(100)}" }
                        } else {
                            ""
                        }
                        val closedTrades = db.masterDao().getClosedTrades(500)
                        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                        val setupContext = SimilarityEngine.buildContextSnapshot(
                            m5?.rsi,
                            m15?.rsi,
                            h1?.rsi,
                            h1?.adx,
                            m15?.stochD,
                            m5?.stochK,
                            if ((m5?.macdLine ?: 0.0) > (m5?.macdSignal ?: 0.0)) "bullish" else "bearish",
                            confluence,
                            hour
                        )
                        val similarSetups = SimilarityEngine.findSimilar(closedTrades, setupContext, confluence, 5)
                        val ragContext = SimilarityEngine.formatForPrompt(similarSetups)
                        val activeDirectives = try {
                            TrainingDataManager.loadActiveDirectives(db)
                        } catch (_: Exception) {
                            emptyList()
                        }
                        val directivesStr = if (activeDirectives.isNotEmpty()) {
                            TrainingDataManager.formatDirectivesForPrompt(activeDirectives)
                        } else {
                            ""
                        }
                        val rules = try {
                            db.masterDao().getActiveBehavioralRules()
                        } catch (_: Exception) {
                            emptyList()
                        }
                        val behaviorStr = if (rules.isNotEmpty()) {
                            val sb = StringBuilder("OWNER PATTERNS:\n")
                            rules.take(3).forEach { r ->
                                if (r.winRate > 0.45f) {
                                    sb.appendLine("- ${r.description} (WR ${(r.winRate * 100).toInt()}%)")
                                }
                            }
                            sb.toString()
                        } else {
                            ""
                        }
                        val macdHist = (m15?.macdLine ?: 0.0) - (m15?.macdSignal ?: 0.0)
                        val mlPrediction = MlDecisionEngine.predict(
                            h1?.rsi ?: 50.0,
                            m5?.stochK ?: 50.0,
                            h1?.adx ?: 20.0,
                            macdHist
                        )
                        val rlPrediction = RlPolicyReader.getAction(
                            lastHybridDecision?.regime?.name ?: "UNKNOWN",
                            h1?.rsi ?: 50.0
                        )
                        val expertContext = "ML: $mlPrediction | RL: $rlPrediction"
                        val mtfContext = confluenceResult?.formatForPrompt() ?: ""

                        try {
                            val retrainStatus = ModelRetrainTrigger.checkRetrainStatus(this@MainActivity, db)
                            if (retrainStatus.shouldRetrain && retrainStatus.priority in listOf("HIGH", "CRITICAL")) {
                                appendLog("Model retrain recommended (${retrainStatus.priority})")
                            }
                        } catch (_: Exception) {
                        }

                        val richMarketContext = buildString {
                            appendLine("INDICATORS:")
                            appendLine(indicatorData)
                            appendLine("\nCONFLUENCE: $confluence")
                            appendLine("\nPATTERNS:")
                            appendLine(patternReportStr)
                            appendLine("\nEVENTS:")
                            appendLine(eventsStr)
                            if (trapWarning.isNotBlank()) {
                                appendLine("\nTRAP WARNING:")
                                appendLine(trapWarning)
                            }
                            appendLine("\nOCR:")
                            appendLine(visualReportStr)
                            if (mtfContext.isNotBlank()) {
                                appendLine("\n$mtfContext")
                            }
                            appendLine("\nNEWS: $cachedNewsData")
                            appendLine("\nPRICE: ${lastKnownPrice ?: "N/A"}")
                            appendLine("\nRAG:")
                            appendLine(ragContext)
                            if (directivesStr.isNotBlank()) {
                                appendLine()
                                appendLine(directivesStr)
                            }
                            if (behaviorStr.isNotBlank()) {
                                appendLine()
                                appendLine(behaviorStr)
                            }
                            appendLine()
                            appendLine("EXPERT: $expertContext")
                        }
                        val hybridDecision = hybridOrchestrator?.decide(
                            db.masterDao().getAllStrategies(),
                            richMarketContext,
                            h1?.adx,
                            estimateEquity(),
                            db.masterDao().getUnclosedTrades().size,
                            getEstimatedLotSize(),
                            snapshots
                        )
                        if (hybridDecision == null) {
                            appendLog("Hybrid null")
                            quotaSaver?.recordError()
                            continue
                        }

                        try {
                            val strategies = db.masterDao().getAllStrategies().filter { it.enabled }
                            if (strategies.size > 1) {
                                val marketBias = when {
                                    hybridDecision.decision == "BUY" -> "BULLISH"
                                    hybridDecision.decision == "SELL" -> "BEARISH"
                                    else -> "NEUTRAL"
                                }
                                val votes = strategies.map { strat ->
                                    MultiStrategyManager.evaluateStrategy(strat, marketBias, hybridDecision.regime.name)
                                }
                                val aggregated = MultiStrategyManager.aggregateVotes(votes)
                                if (aggregated.conflictDetected) {
                                    appendLog("Strategy conflict - resolving...")
                                    val resolved = MultiStrategyManager.resolveConflict(aggregated)
                                    appendLog("Resolved: $resolved (winner: ${aggregated.winningStrategy})")
                                }
                            }
                        } catch (_: Exception) {
                        }

                        try {
                            val userDirectives = db.masterDao().getAllTrainingExamples().filter { it.isActive }
                            val guardian = GuardianSafetyEngine.validateAction(
                                context = this@MainActivity,
                                requestedAction = hybridDecision.decision,
                                currentPrice = lastKnownPrice ?: 0.0,
                                trapEvents = trapEvents,
                                newsData = cachedNewsData,
                                openTradesCount = db.masterDao().getUnclosedTrades().size,
                                equity = estimateEquity(),
                                userDirectives = userDirectives,
                                currentRegime = hybridDecision.regime.name,
                                currentRsiH1 = h1?.rsi ?: 50.0
                            )
                            if (guardian.isBlocked) {
                                appendLog("GUARDIAN BLOCK: ${guardian.reason}")
                                try {
                                    NotificationManager.notifyGuardianBlock(this@MainActivity, guardian.reason, guardian.type)
                                } catch (_: Exception) {
                                }
                                EventBus.markGroqCalled()
                                continue
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            appendLog("Guardian: ${e.message}")
                        }

                        lastHybridDecision = hybridDecision

                        val currentAnalysisResult = GroqAnalysisResult(
                            hybridDecision.decision,
                            hybridDecision.reasoning,
                            !hybridDecision.shouldTrade,
                            activeLotValue,
                            hybridDecision.slPoints,
                            hybridDecision.tpPoints,
                            hybridDecision.modelUsed,
                            hybridDecision.latencyMs,
                            hybridDecision.retried,
                            hybridDecision.circuitBroken,
                            hybridDecision.groqConfidence
                        )
                        lastAnalysisResult = currentAnalysisResult

                        quotaSaver?.recordSuccess(withSignal = hybridDecision.shouldTrade)

                        if (hybridDecision.decision != "WAIT" && hybridDecision.slPoints > 0) {
                            try {
                                val rKey = GroqResponseCache.buildKey(
                                    snapshots,
                                    hybridDecision.regime.name,
                                    hybridDecision.emotion.name
                                )
                                GroqResponseCache.put(rKey, currentAnalysisResult)
                            } catch (_: Exception) {
                            }
                        }
                        EventBus.markGroqCalled()
                        appendLog("Hybrid: ${hybridDecision.decision} | ${hybridDecision.regime.name} | ${hybridDecision.emotion.name}")

                        if (
                            hybridDecision.shouldTrade &&
                            hybridDecision.slPoints > 0 &&
                            hybridDecision.tpPoints >= hybridDecision.slPoints * 2 &&
                            (hybridDecision.decision == "BUY" || hybridDecision.decision == "SELL")
                        ) {
                            var patternBlocked = false
                            val checkAggregatorReport = tempAggregatorReport
                            if (checkAggregatorReport != null && checkAggregatorReport.isValid) {
                                for (det in checkAggregatorReport.detections) {
                                    if (det.confidence < 0.8f) continue
                                    if (det.direction != checkAggregatorReport.dominantDirection) continue
                                    if (
                                        AutoDisableManager.isDisabledInContext(
                                            this@MainActivity,
                                            det.name,
                                            det.direction,
                                            hybridDecision.regime.name,
                                            hybridDecision.emotion.name
                                        ).shouldDisable
                                    ) {
                                        patternBlocked = true
                                        break
                                    }
                                }
                            }

                            if (!patternBlocked) {
                                val highTrap = prefs.getBoolean("TRAP_BLOCK_ENABLED", true) &&
                                    trapEvents.any {
                                        it.ageMs < 2 * 60_000L &&
                                            trapIsAgainstDecision(it.type, hybridDecision.decision) &&
                                            it.priority >= 3
                                    }
                                if (highTrap) {
                                    appendLog("HIGH TRAP - blocking ${hybridDecision.decision}")
                                    EventBus.markGroqCalled()
                                    continue
                                }
                                val entry = lastKnownPrice
                                if (entry != null && entry >= 100) {
                                    val tOff = 20 * 0.01
                                    val target = if (hybridDecision.decision == "BUY") entry - tOff else entry + tOff
                                    synchronized(pendingLock) {
                                        pendingExecution = PendingExecution(
                                            hybridDecision,
                                            snapshots,
                                            confluence,
                                            entry,
                                            System.currentTimeMillis(),
                                            patternReportStr,
                                            checkAggregatorReport,
                                            ""
                                        )
                                    }
                                    precisionEngine?.setTarget(target, if (hybridDecision.decision == "BUY") "up" else "down")
                                    lastAiDecision = hybridDecision.decision
                                    appendLog("${hybridDecision.decision} | SL=${hybridDecision.slPoints} TP=${hybridDecision.tpPoints}")
                                    appendLog("Target $target - armed")
                                }
                            }
                        } else {
                            appendLog("HOLD: ${hybridDecision.reasoning}")
                        }
                        try {
                            val now2 = System.currentTimeMillis()
                            if (lastCachedStats == null || (now2 - lastStatsUpdateTime) > 3_600_000L) {
                                lastCachedStats = PerformanceAnalyzer.analyze(closedTrades)
                                lastStatsUpdateTime = now2
                            }
                        } catch (_: Exception) {
                        }
                        updateDashboard()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        appendLog("SLOW: ${e.message}")
                        quotaSaver?.recordError()
                    } finally {
                        isGroqThinking = false
                        lastAnalysisCompleteTime = System.currentTimeMillis()
                        fastMonitor?.markAnalysisComplete(lastKnownPrice)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appendLog("SLOW: ${e.message}")
            }
        }
    }

    private suspend fun saveTradeWithHybridContext(
        decision: HybridOrchestrator.FinalDecision,
        snapshots: Map<String, IndicatorReader.Snapshot>,
        confluence: String,
        adjustedLot: String,
        entryPrice: Double,
        patternReportStr: String = "",
        aggregatorReport: PatternAggregator.Report? = null,
        appliedExampleIds: String = ""
    ) {
        if (entryPrice < 100) return
        val isBuy = decision.decision.contains("BUY", true)

        var finalLot = adjustedLot
        try {
            if (prefs.getBoolean("DYNAMIC_SIZING_ENABLED", false)) {
                val winRate = if (totalTradesCounter > 0) winsCounter.toDouble() / totalTradesCounter else 0.5
                val atr = try {
                    val cr = CandleCache.get(this, activeSymbol, "15min", 20)
                    safeCalculateAtr(cr.candles)
                } catch (_: Exception) {
                    null
                }
                val dd = try {
                    calculateDrawdown() / 100.0
                } catch (_: Exception) {
                    0.0
                }

                val sizing = PositionSizer.calculate(
                    equity = estimateEquity(),
                    winRate = winRate,
                    confidence = decision.groqConfidence,
                    atr = atr,
                    currentDrawdown = dd,
                    maxConcurrentTrades = 3,
                    openTrades = db.masterDao().getUnclosedTrades().size
                )
                finalLot = sizing.lotSize
                appendLog("Dynamic Sizing: $finalLot (${sizing.reasoning})")
            }
        } catch (_: Exception) {
        }

        val slPrice = if (isBuy) entryPrice - decision.slPoints * 0.01 else entryPrice + decision.slPoints * 0.01
        val tpPrice = if (isBuy) entryPrice + decision.tpPoints * 0.01 else entryPrice - decision.tpPoints * 0.01
        val m5 = snapshots["M5"]
        val m15 = snapshots["M15"]
        val h1 = snapshots["H1"]
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val setupContext = SimilarityEngine.buildContextSnapshot(
            m5?.rsi,
            m15?.rsi,
            h1?.rsi,
            h1?.adx,
            m15?.stochD,
            m5?.stochK,
            if ((m5?.macdLine ?: 0.0) > (m5?.macdSignal ?: 0.0)) "bullish" else "bearish",
            confluence,
            hour
        )
        val tradeId = db.masterDao().insertTradeMemory(
            TradeMemory(
                timestamp = System.currentTimeMillis(),
                decision = decision.decision,
                lotSize = finalLot,
                slPoints = decision.slPoints,
                tpPoints = decision.tpPoints,
                entryPrice = entryPrice,
                slPrice = slPrice,
                tpPrice = tpPrice,
                setupContext = setupContext,
                confluence = confluence,
                strategyName = decision.winningStrategyName.ifBlank { "HYBRID" },
                reasoning = decision.reasoning,
                regime = decision.regime.name,
                votingDetail = decision.votingDetail,
                consensusScore = decision.consensusScore,
                emotionAtEntry = decision.emotion.name,
                emotionIntensity = decision.emotionIntensity,
                emotionMultiplier = decision.emotionMultiplier,
                appliedExampleIds = appliedExampleIds
            )
        )
        appendLog("Trade #$tradeId | Lot: $finalLot")
        try {
            NotificationManager.notifyTradeOpened(
                this,
                activeSymbol,
                decision.decision,
                finalLot,
                entryPrice,
                decision.slPoints,
                decision.tpPoints
            )
        } catch (_: Exception) {
        }

        try {
            val scaleInPlan = PartialScaleEngine.generateScaleInPlan(
                totalLot = finalLot.toDoubleOrNull() ?: 0.01,
                confidence = decision.groqConfidence,
                entryPrice = entryPrice,
                isBuy = isBuy,
                atr = try {
                    val cr = CandleCache.get(this, activeSymbol, "15min", 20)
                    safeCalculateAtr(cr.candles)
                } catch (_: Exception) {
                    null
                }
            )
            val scaleOutPlan = PartialScaleEngine.generateScaleOutPlan(
                totalLot = finalLot.toDoubleOrNull() ?: 0.01,
                slPoints = decision.slPoints,
                tpPoints = decision.tpPoints,
                isBuy = isBuy
            )
            synchronized(scaleStates) {
                scaleStates[tradeId] = PartialScaleEngine.createInitialState(tradeId, finalLot.toDoubleOrNull() ?: 0.01)
                scaleInPlans[tradeId] = scaleInPlan
                scaleOutPlans[tradeId] = scaleOutPlan
            }
            appendLog(PartialScaleEngine.formatScaleOutForPrompt(scaleOutPlan))
        } catch (e: Exception) {
            appendLog("Scale plan error: ${e.message}")
        }

        val saved = db.masterDao().getUnclosedTrades().firstOrNull { it.id == tradeId }
        if (saved != null) {
            entryQualityTracker?.registerOpenTrade(saved)
            trailingTracker?.registerTrade(saved)
        }
        if (aggregatorReport != null && aggregatorReport.isValid) {
            try {
                PatternMemoryTracker.registerTradeOpen(
                    this,
                    tradeId,
                    aggregatorReport,
                    decision.decision,
                    decision.regime.name,
                    decision.emotion.name
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appendLog("Pattern reg: ${e.message}")
            }
        }
        updateDashboard()
    }

    private suspend fun executeInstitutionalDispatchAndReport(
        decision: String,
        targetLot: String,
        slPoints: Int,
        tpPoints: Int
    ): Boolean {
        if (dynamicBrokers.isEmpty()) {
            appendLog("Broker kosong")
            return false
        }
        val snapshot = dynamicBrokers.toList()
        val finalLot = if (targetLot != "MT5" && snapshot.size > 1) {
            val totalLot = targetLot.toDoubleOrNull() ?: 0.01
            val perBroker = totalLot / snapshot.size
            val rounded = Math.round(perBroker * 100) / 100.0
            String.format(Locale.US, "%.2f", rounded.coerceAtLeast(0.01))
        } else {
            targetLot
        }
        appendLog("Eksekusi $decision | ${snapshot.size} broker | Lot: $finalLot")
        var successCount = 0
        val svc = MT5AccessibilityService.instance
        if (svc == null) {
            appendLog("Service tidak aktif")
            return false
        }
        for (broker in snapshot) {
            try {
                if (!openTargetApp(broker.packageName)) continue
                delay(2500L)
                val result = svc.executeInstitutionalOrder(broker.packageName, decision, db, finalLot, slPoints, tpPoints)
                if (result) {
                    successCount++
                    if (decision == "BUY" || decision == "SELL") {
                        val entryApprox = lastKnownPrice ?: 0.0
                        if (entryApprox > 0.0) BotTradeTracker.recordBotExecution(entryApprox, decision == "BUY")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appendLog("${broker.brokerName}: ${e.message}")
            }
        }
        delay(800L)
        openTargetApp(masterPackageName)
        appendLog("${successCount}/${snapshot.size} sukses")
        return successCount > 0
    }

    private suspend fun executeInstitutionalDispatch(
        decision: String,
        targetLot: String,
        slPoints: Int,
        tpPoints: Int
    ) {
        executeInstitutionalDispatchAndReport(decision, targetLot, slPoints, tpPoints)
    }

    private fun applyEmotionMultiplier(baseLot: String, multiplier: Float): String {
        if (multiplier >= 0.99f) return baseLot
        if (baseLot == "MT5") return "MT5"
        val original = baseLot.toDoubleOrNull() ?: return baseLot
        val adjusted = (original * multiplier).coerceAtLeast(0.01)
        return String.format(Locale.US, "%.2f", Math.floor(adjusted * 100) / 100)
    }

    private fun applyStrategySelection(strat: StrategyConfig) {
        activeStrategyPrompt = strat.customPrompt
        activeTimeframes = strat.timeframesToAnalyze.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        activeStrategyTriggerJson = strat.triggerConditionsJson
        fastMonitor?.updateTriggerSet(TriggerConditionEngine.parse(activeStrategyTriggerJson))
    }

    private fun loadStrategiesFromDB() {
        lifecycleScope.launch {
            try {
                var strats = withContext(Dispatchers.IO) { db.masterDao().getAllStrategies() }
                if (strats.isEmpty()) {
                    withContext(Dispatchers.IO) {
                        db.masterDao().insertStrategy(
                            StrategyConfig(
                                1,
                                "Hedging Utama",
                                "Spesialis XAUUSD.",
                                timeframesToAnalyze = "M5,M15,H1",
                                triggerConditionsJson = """{"triggers":[{"type":"price_move","thresholdPoints":100,"minIntervalSecs":60},{"type":"time_fallback","intervalSecs":60}],"recommendedPollMs":2000}""",
                                baseWeight = 0.33f,
                                currentWeight = 0.33f
                            )
                        )
                        strats = db.masterDao().getAllStrategies()
                    }
                }
                val localStrats = strats.toList()
                val displayNames = localStrats.map {
                    "${it.strategyName} ${(it.currentWeight * 100).toInt()}%${if (!it.enabled) " [OFF]" else ""}"
                }
                autoCompleteStrategy.apply {
                    if (displayNames.isNotEmpty()) {
                        setAdapter(ArrayAdapter(this@MainActivity, android.R.layout.simple_list_item_1, displayNames))
                        if (text.isNullOrBlank()) setText(displayNames.first(), false)
                        setOnClickListener { showDropDown() }
                        setOnFocusChangeListener { _, hasFocus -> if (hasFocus) showDropDown() }
                        setOnItemClickListener { _, _, pos, _ ->
                            localStrats.getOrNull(pos)?.let { applyStrategySelection(it) }
                        }
                    }
                }
                localStrats.firstOrNull()?.let { applyStrategySelection(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appendLog("Load strategies: ${e.message}")
            }
        }
    }

    private fun loadBrokersFromDB() {
        lifecycleScope.launch {
            try {
                val fresh = withContext(Dispatchers.IO) { db.masterDao().getAllBrokers() }
                dynamicBrokers.clear()
                dynamicBrokers.addAll(fresh)
                if (dynamicBrokers.isEmpty()) {
                    withContext(Dispatchers.IO) {
                        db.masterDao().insertBroker(
                            BrokerConfig(brokerName = "MT5 Master", packageName = masterPackageName, role = "MASTER")
                        )
                    }
                    dynamicBrokers.addAll(db.masterDao().getAllBrokers())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appendLog("Load brokers: ${e.message}")
            }
        }
    }

    private fun loadSymbolsFromDB() {
        lifecycleScope.launch {
            try {
                val symbols = SymbolManager.loadSymbols(this@MainActivity, db)
                activeSymbol = SymbolManager.getActiveSymbol()
                appendLog("Symbols loaded: ${symbols.size} (active: $activeSymbol)")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appendLog("Load symbols: ${e.message}")
            }
        }
    }

    private fun applyLotModeIndex(pos: Int) {
        if (pos == 0) {
            activeLotPrompt = "LOT TETAP (MT5)."
            activeLotValue = "MT5"
        } else {
            activeLotPrompt = "LOT ADAPTIF 0.02."
            activeLotValue = "0.02"
        }
    }

    private fun setupModeSelector() {
        val lotOptions = listOf("Tetap (MT5)", "Adaptif (0.02)")
        autoCompleteMode.apply {
            setAdapter(ArrayAdapter(this@MainActivity, android.R.layout.simple_list_item_1, lotOptions))
            if (text.isNullOrBlank()) setText(lotOptions.first(), false)
            setOnClickListener { showDropDown() }
            setOnFocusChangeListener { _, hasFocus -> if (hasFocus) showDropDown() }
            setOnItemClickListener { _, _, pos, _ -> applyLotModeIndex(pos) }
        }
        applyLotModeIndex(0)
    }

    private fun estimateEquity(): Double = prefs.getFloat("ACCOUNT_EQUITY", 1000f).toDouble().coerceIn(10.0, 1_000_000.0)

    private fun getEstimatedLotSize(): Double = when (activeLotValue) {
        "MT5" -> prefs.getFloat("ESTIMATED_LOT", 0.02f).toDouble().coerceIn(0.01, 1.0)
        else -> activeLotValue.toDoubleOrNull()?.coerceIn(0.01, 1.0) ?: 0.02
    }

    private fun showSettingsDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 20, 40, 20)
        }
        layout.addView(TextView(this).apply {
            text = "Groq API Key:"
            setTextColor(android.graphics.Color.WHITE)
            textSize = 11f
        })
        val etApiKey = EditText(this).apply {
            hint = "gsk_..."
            setText(
                SecurePrefs.getDecrypted(
                    this@MainActivity,
                    "GROQ_API_KEY_SECURE",
                    prefs.getString("GROQ_API_KEY", "") ?: ""
                )
            )
            textSize = 12f
        }
        layout.addView(etApiKey)
        layout.addView(TextView(this).apply {
            text = "\nTwelve Data API Key:"
            setTextColor(android.graphics.Color.WHITE)
            textSize = 11f
            setPadding(0, 10, 0, 0)
        })
        val etTwelveData = EditText(this).apply {
            hint = "twelvedata.com/register"
            setText(
                SecurePrefs.getDecrypted(
                    this@MainActivity,
                    "TWELVE_DATA_KEY_SECURE",
                    prefs.getString("TWELVE_DATA_KEY", "") ?: ""
                )
            )
            textSize = 12f
        }
        layout.addView(etTwelveData)
        layout.addView(TextView(this).apply {
            text = "\nAccount Equity (USD):"
            setTextColor(android.graphics.Color.WHITE)
            textSize = 11f
            setPadding(0, 10, 0, 0)
        })
        val etEquity = EditText(this).apply {
            setText(prefs.getFloat("ACCOUNT_EQUITY", 1000f).toString())
            textSize = 12f
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        layout.addView(etEquity)
        layout.addView(TextView(this).apply {
            text = "\nAvg Lot Size:"
            setTextColor(android.graphics.Color.WHITE)
            textSize = 11f
            setPadding(0, 10, 0, 0)
        })
        val etLot = EditText(this).apply {
            setText(prefs.getFloat("ESTIMATED_LOT", 0.02f).toString())
            textSize = 12f
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        layout.addView(etLot)
        val switchTrap = Switch(this).apply {
            text = "Block entry jika trap"
            textSize = 10f
            setTextColor(android.graphics.Color.WHITE)
            isChecked = prefs.getBoolean("TRAP_BLOCK_ENABLED", true)
            setPadding(0, 12, 0, 6)
        }
        layout.addView(switchTrap)
        val switchSleep = Switch(this).apply {
            text = "Auto-sleep market tutup"
            textSize = 10f
            setTextColor(android.graphics.Color.WHITE)
            isChecked = prefs.getBoolean("MARKET_SLEEP_ENABLED", false)
            setPadding(0, 6, 0, 6)
        }
        layout.addView(switchSleep)
        val switchDynamic = Switch(this).apply {
            text = "Auto-size lot berdasarkan win rate & volatility"
            textSize = 10f
            setTextColor(android.graphics.Color.WHITE)
            isChecked = prefs.getBoolean("DYNAMIC_SIZING_ENABLED", false)
            setPadding(0, 6, 0, 12)
        }
        layout.addView(switchDynamic)
        layout.addView(Button(this).apply {
            text = "Export Data ke CSV"
            textSize = 11f
            setBackgroundColor(android.graphics.Color.parseColor("#00BCD4"))
            setTextColor(android.graphics.Color.WHITE)
            setPadding(0, 10, 0, 10)
            setOnClickListener { exportDataToCsv() }
        })

        val scroll = ScrollView(this).apply { addView(layout) }
        AlertDialog.Builder(this).setTitle("Konfigurasi V12.0").setView(scroll)
            .setPositiveButton("Simpan") { d, _ ->
                try {
                    SecurePrefs.saveEncrypted(this@MainActivity, "GROQ_API_KEY_SECURE", etApiKey.text.toString().trim())
                    SecurePrefs.saveEncrypted(
                        this@MainActivity,
                        "TWELVE_DATA_KEY_SECURE",
                        etTwelveData.text.toString().trim()
                    )
                } catch (_: Exception) {
                    prefs.edit()
                        .putString("GROQ_API_KEY", etApiKey.text.toString().trim())
                        .putString("TWELVE_DATA_KEY", etTwelveData.text.toString().trim())
                        .apply()
                }
                prefs.edit()
                    .putFloat("ACCOUNT_EQUITY", etEquity.text.toString().toFloatOrNull()?.coerceIn(10f, 1_000_000f) ?: 1000f)
                    .putFloat("ESTIMATED_LOT", etLot.text.toString().toFloatOrNull()?.coerceIn(0.01f, 1f) ?: 0.02f)
                    .putBoolean("TRAP_BLOCK_ENABLED", switchTrap.isChecked)
                    .putBoolean("MARKET_SLEEP_ENABLED", switchSleep.isChecked)
                    .putBoolean("DYNAMIC_SIZING_ENABLED", switchDynamic.isChecked)
                    .apply()
                lastMarketState = "IDLE"
                try {
                    PreCloseManager.resetState()
                } catch (_: Exception) {
                }
                updateDashboard()
                try {
                    HistoricalDataLoader.clearCache()
                    CandleCache.invalidate()
                    EconomicNewsFetcher.clearCache()
                } catch (_: Exception) {
                }
                Toast.makeText(this, "Tersimpan", Toast.LENGTH_SHORT).show()
                d.dismiss()
            }.show()
    }

    private fun exportDataToCsv() {
        AlertDialog.Builder(this)
            .setTitle("Export Data")
            .setMessage("Pilih data:")
            .setItems(arrayOf("Trades (Closed)", "Manual Observations", "Pattern Stats", "Learning Rules")) { _, which ->
                lifecycleScope.launch {
                    try {
                        appendLog("Exporting...")
                        val file = withContext(Dispatchers.IO) {
                            when (which) {
                                0 -> ReportExporter.exportTradesToCsv(this@MainActivity, db)
                                1 -> ReportExporter.exportObservationsToCsv(this@MainActivity, db)
                                2 -> ReportExporter.exportPatternStatsToCsv(this@MainActivity)
                                3 -> ReportExporter.exportRulesToCsv(this@MainActivity, db)
                                else -> null
                            }
                        }
                        withContext(Dispatchers.Main) {
                            if (file != null) {
                                appendLog("Export: ${file.name}")
                                Toast.makeText(this@MainActivity, file.name, Toast.LENGTH_SHORT).show()
                                ReportExporter.shareFile(this@MainActivity, file, "Sentinel X Export")
                            } else {
                                appendLog("Tidak ada data")
                                Toast.makeText(this@MainActivity, "Tidak ada data", Toast.LENGTH_SHORT).show()
                            }
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) { appendLog("Export: ${e.message}") }
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun initVoiceCommand() {
        voiceListener = VoiceCommandListener(this)
        lifecycleScope.launch {
            try {
                voiceListener?.onCommand?.collect { cmd ->
                    if (cmd != null) {
                        handleVoiceCommand(cmd)
                        voiceListener?.clearCommand()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            }
        }
        lifecycleScope.launch {
            try {
                voiceListener?.recognizedText?.collect { text ->
                    if (text.isNotEmpty() && !isFinishing) {
                        appendLog("Voice: \"$text\"")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    private fun initVoiceTraining() {
        try {
            voiceTrainingRecorder = VoiceTrainingRecorder(this)
            voiceTrainingRecorder?.initialize()
            lifecycleScope.launch {
                try {
                    voiceTrainingRecorder?.onResult?.collect { record ->
                        if (record != null) {
                            appendLog("Voice: ${record.text.take(80)}...")
                            voiceTrainingRecorder?.saveToDatabase(record, db) { msg -> appendLog(msg) }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                }
            }
            appendLog("Voice Training initialized")
        } catch (_: Exception) {
        }
    }

    private fun handleVoiceCommand(cmd: VoiceCommandListener.VoiceCommand) {
        when (cmd) {
            is VoiceCommandListener.VoiceCommand.EmergencyClose -> {
                stopServiceState(stopForegroundService = true)
                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        executeInstitutionalDispatch("CLOSE_ALL", "MT5", 0, 0)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
            }

            is VoiceCommandListener.VoiceCommand.PauseExecution -> {
                isPaused = true
                updateDashboard()
                speakOut("Ditahan")
            }

            is VoiceCommandListener.VoiceCommand.ResumeExecution -> {
                isPaused = false
                updateDashboard()
                speakOut("Dilanjutkan")
            }

            is VoiceCommandListener.VoiceCommand.ForceDecision -> {
                isPaused = false
                val lot = cmd.lot ?: activeLotValue
                val sl = cmd.sl ?: 0
                val tp = cmd.tp ?: 0
                appendLog("[Voice Force] ${cmd.side} | Lot: $lot | SL: $sl | TP: $tp")
                speakOut("Eksekusi ${cmd.side} lot $lot")
                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        executeInstitutionalDispatch(cmd.side, lot, sl, tp)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        appendLog("Voice Force error: ${e.message}")
                    }
                }
            }

            is VoiceCommandListener.VoiceCommand.AnalyzeNow -> {
                forceAnalysisNow = true
                processNaturalLanguageCommand("Analisis pasar sekarang")
            }

            is VoiceCommandListener.VoiceCommand.ChangeStrategy -> processNaturalLanguageCommand("Ganti strategi ke ${cmd.name}")
            is VoiceCommandListener.VoiceCommand.AskAI -> processNaturalLanguageCommand(cmd.question)
            is VoiceCommandListener.VoiceCommand.ComplexCommand -> {
                appendLog("[Complex] ${cmd.rawText}")
                processNaturalLanguageCommand(cmd.rawText)
            }

            is VoiceCommandListener.VoiceCommand.ComplexExplanation -> {
                appendLog("[Explanation] ${cmd.explanation}")
                speakOut("Baik, saya catat")
                lifecycleScope.launch {
                    try {
                        val openObs = db.masterDao().getOpenManualObservations()
                        val obs = openObs.lastOrNull()
                        if (obs != null) {
                            SymbioticFeedbackEngine.recordUserOverride(
                                context = this@MainActivity,
                                db = db,
                                observationId = obs.id,
                                action = obs.decision,
                                regime = obs.regime ?: "UNKNOWN",
                                rsi = obs.rsiH1 ?: 50.0,
                                userReason = cmd.explanation,
                                onLog = { msg -> appendLog(msg) }
                            )
                        } else {
                            db.masterDao().insertTrainingExample(
                                TrainingExample(
                                    title = "Penjelasan ${System.currentTimeMillis()}",
                                    description = cmd.explanation,
                                    exampleType = "TEXT",
                                    isActive = true
                                )
                            )
                        }
                        appendLog("Penjelasan disimpan")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        appendLog("Explanation error: ${e.message}")
                    }
                }
            }

            is VoiceCommandListener.VoiceCommand.MultiCommand -> {
                appendLog("[Multi] ${cmd.commands.size} perintah")
                lifecycleScope.launch {
                    for (subCmd in cmd.commands) {
                        try {
                            delay(300L)
                            handleVoiceCommand(subCmd)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                        }
                    }
                }
            }

            is VoiceCommandListener.VoiceCommand.ToggleSetting -> {
                appendLog("[Toggle] ${cmd.setting} -> ${if (cmd.enabled) "ON" else "OFF"}")
                when (cmd.setting) {
                    "TRAP_BLOCK" -> {
                        prefs.edit().putBoolean("TRAP_BLOCK_ENABLED", cmd.enabled).apply()
                        speakOut("Trap ${if (cmd.enabled) "diaktifkan" else "dimatikan"}")
                    }

                    "MARKET_SLEEP" -> {
                        prefs.edit().putBoolean("MARKET_SLEEP_ENABLED", cmd.enabled).apply()
                        lastMarketState = "IDLE"
                        try {
                            PreCloseManager.resetState()
                        } catch (_: Exception) {
                        }
                        speakOut("Auto-sleep ${if (cmd.enabled) "diaktifkan" else "dimatikan"}")
                    }

                    "VOICE_CONFIRM" -> {
                        isVoiceEnabled = cmd.enabled
                        prefs.edit().putBoolean("VOICE_CONFIRM_ENABLED", cmd.enabled).apply()
                    }

                    "AUTONOMOUS" -> {
                        if (cmd.enabled && !isServiceActive) btnStartAutonomous.performClick()
                        else if (!cmd.enabled && isServiceActive) stopServiceState(stopForegroundService = true)
                    }
                }
                updateDashboard()
            }

            is VoiceCommandListener.VoiceCommand.QueryStatus -> {
                appendLog("[Query] ${cmd.query}")
                processNaturalLanguageCommand(cmd.query)
            }
        }
    }

    private fun setupCommandInput() {
        val sendAction = {
            val text = etCommandNLP.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty() || attachedImageBase64 != null) {
                etCommandNLP.text?.clear()
                processNaturalLanguageCommand(text)
            }
        }
        btnSendCommand.setOnClickListener { sendAction() }
        etCommandNLP.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEND) {
                sendAction()
                true
            } else {
                false
            }
        }
    }

    private fun processNaturalLanguageCommand(userInput: String) {
        val reasonRegex = Regex("""(?:alasan|karena|sebab)[\s:]+(.+)""", RegexOption.IGNORE_CASE)
        val reasonMatch = reasonRegex.find(userInput)
        if (reasonMatch != null) {
            val userReason = reasonMatch.groupValues[1].trim()
            if (userReason.isNotEmpty()) {
                appendLog("[Override] $userReason")
                lifecycleScope.launch {
                    try {
                        val openObs = db.masterDao().getOpenManualObservations()
                        val obs = openObs.lastOrNull()
                        if (obs != null) {
                            SymbioticFeedbackEngine.recordUserOverride(
                                context = this@MainActivity,
                                db = db,
                                observationId = obs.id,
                                action = obs.decision,
                                regime = obs.regime ?: "UNKNOWN",
                                rsi = obs.rsiH1 ?: 50.0,
                                userReason = userReason,
                                onLog = { msg -> appendLog(msg) }
                            )
                            speakOut("Baik Owner, alasan dicatat")
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        appendLog("Override error: ${e.message}")
                    }
                }
                return
            }
        }
        val hasImage = attachedImageBase64 != null
        val logPreview = if (hasImage) "$userInput [Lampiran]" else userInput
        appendLog("[User]: $logPreview")
        conversationHistory.add(GroqCommandParser.ChatMessage("user", logPreview))
        lifecycleScope.launch {
            try {
                val strategies = withContext(Dispatchers.IO) { db.masterDao().getAllStrategies().map { it.strategyName } }
                val state = GroqCommandParser.SystemState(
                    isServiceActive,
                    isPaused,
                    activeStrategyPrompt.take(50),
                    activeLotPrompt.take(30),
                    lastAiDecision,
                    lastAnalysisResult?.reasoning ?: "Belum ada",
                    totalTradesCounter,
                    if (totalTradesCounter > 0) winsCounter * 100.0 / totalTradesCounter else 0.0,
                    strategies,
                    "Tersedia"
                )
                val parsed = GroqCommandParser.parseUserCommand(
                    this@MainActivity,
                    userInput,
                    state,
                    conversationHistory.toList(),
                    attachedImageBase64
                )
                attachedImageBase64 = null
                findViewById<ImageView>(R.id.ivAttachedPreview)?.apply {
                    setImageDrawable(null)
                    visibility = View.GONE
                }
                if (parsed == null) {
                    appendLog("Gagal proses perintah")
                    return@launch
                }
                conversationHistory.add(GroqCommandParser.ChatMessage("assistant", parsed.systemResponse))
                while (conversationHistory.size > 10) conversationHistory.removeAt(0)
                appendLog("[Sentinel]: ${parsed.systemResponse}")
                speakOut(parsed.systemResponse)
                if (parsed.requiresConfirmation) showConfirmationDialog(parsed, userInput) else executeCommandAction(parsed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appendLog("[NLP] ${e.message}")
            }
        }
    }

    private fun showConfirmationDialog(cmd: GroqCommandParser.ParsedCommand, originalInput: String) {
        AlertDialog.Builder(this)
            .setTitle("Konfirmasi")
            .setMessage("Perintah: $originalInput\n\n${cmd.systemResponse}\n\nLanjutkan?")
            .setPositiveButton("Ya") { _, _ -> executeCommandAction(cmd) }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun executeCommandAction(cmd: GroqCommandParser.ParsedCommand) {
        when (cmd.action) {
            "PAUSE_EXECUTION" -> {
                isPaused = true
                updateDashboard()
                appendLog("Ditahan")
            }

            "RESUME_EXECUTION" -> {
                isPaused = false
                updateDashboard()
                appendLog("Dilanjutkan")
            }

            "EMERGENCY_CLOSE" -> {
                stopServiceState(stopForegroundService = true)
                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        executeInstitutionalDispatch("CLOSE_ALL", "MT5", 0, 0)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
            }

            "FORCE_BUY" -> {
                val lot = cmd.parameters["lot"] ?: "MT5"
                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        isPaused = false
                        executeInstitutionalDispatch("BUY", lot, 0, 0)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        appendLog("FORCE_BUY error: ${e.message}")
                    }
                }
            }

            "FORCE_SELL" -> {
                val lot = cmd.parameters["lot"] ?: "MT5"
                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        isPaused = false
                        executeInstitutionalDispatch("SELL", lot, 0, 0)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        appendLog("FORCE_SELL error: ${e.message}")
                    }
                }
            }

            "CHANGE_STRATEGY" -> {
                val name = cmd.parameters["strategyName"] ?: return
                lifecycleScope.launch {
                    try {
                        val strats = withContext(Dispatchers.IO) { db.masterDao().getAllStrategies() }
                        val idx = strats.indexOfFirst { it.strategyName.contains(name, true) }
                        if (idx >= 0) {
                            autoCompleteStrategy.setText(strats[idx].strategyName, false)
                            applyStrategySelection(strats[idx])
                            appendLog("Strategi aktif: ${strats[idx].strategyName}")
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
            }

            "GET_STATUS" -> {
                appendLog("Aktif=$isServiceActive, Brokers=${dynamicBrokers.size}")
                try {
                    appendLog("Groq: ${GroqEngine.getCircuitStatus()}")
                } catch (_: Exception) {
                }
            }

            "GET_PERFORMANCE" -> {
                val wr = if (totalTradesCounter > 0) winsCounter * 100.0 / totalTradesCounter else 0.0
                appendLog("Trade: $totalTradesCounter, WR: ${String.format(Locale.US, "%.1f", wr)}%")
            }

            "EXPLAIN_LAST_DECISION" -> appendLog(lastAnalysisResult?.reasoning ?: "Belum ada")
            "START_SERVICE" -> if (!isServiceActive) btnStartAutonomous.performClick()
            "STOP_SERVICE" -> if (isServiceActive) stopServiceState(stopForegroundService = true)
            "ANALYZE_NOW" -> {
                forceAnalysisNow = true
                appendLog("Memicu analisis pasar sekarang...")
            }

            "CHAT" -> {}
        }
    }

    private fun speakOut(txt: String) {
        if (isVoiceEnabled && isTtsReady) {
            try {
                tts?.speak(txt, TextToSpeech.QUEUE_FLUSH, null, "")
            } catch (_: Exception) {
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            try {
                tts?.language = Locale("id", "ID")
            } catch (_: Exception) {
                try {
                    tts?.language = Locale.US
                } catch (_: Exception) {
                }
            }
            isTtsReady = true
        }
    }

    private fun appendLog(msg: String) {
        runOnUiThread {
            if (isFinishing || isDestroyed || !::tvLogConsole.isInitialized) return@runOnUiThread
            logHistory.add(msg)
            while (logHistory.size > 200) {
                if (logHistory.isNotEmpty()) logHistory.removeAt(0) else break
            }
            tvLogConsole.text = logHistory.joinToString("\n")
            (tvLogConsole.parent as? ScrollView)?.post {
                (tvLogConsole.parent as? ScrollView)?.fullScroll(View.FOCUS_DOWN)
            }
        }
    }

    private fun openTargetApp(pkg: String): Boolean {
        return try {
            val intent = packageManager.getLaunchIntentForPackage(pkg) ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
