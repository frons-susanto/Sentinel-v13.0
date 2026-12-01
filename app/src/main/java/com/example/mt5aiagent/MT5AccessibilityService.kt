package com.example.mt5aiagent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MT5AccessibilityService : AccessibilityService() {

    data class OpenPosition(
        val price: Double,
        val isBuy: Boolean,
        val lotSize: String,
        val symbol: String,
        val ticket: String = "",
        val slPrice: Double = 0.0,
        val tpPrice: Double = 0.0,
        val pnl: Double = 0.0
    )

    data class UiElement(
        val key: String,
        val x: Int,
        val y: Int,
        val label: String,
        val packageName: String
    )

    companion object {
        @Volatile var instance: MT5AccessibilityService? = null
            private set
        @Volatile var masterPackageName: String = "net.metaquotes.metatrader5"
        private const val MAX_POSITIONS = 50
        private const val TRAINING_TIMEOUT_MS = 60_000L
    }

    private var logCallback: ((String) -> Unit)? = null
    @Volatile private var trainingModeActive = false
    @Volatile private var trainingPackage: String = ""
    @Volatile private var trainingKey: String = ""
    @Volatile private var trainingCallback: ((Boolean) -> Unit)? = null
    private var trainingTimeoutJob: Job? = null
    private val uiCoordinates = ConcurrentHashMap<String, UiElement>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        val info = AccessibilityServiceInfo().apply {
            eventTypes = AccessibilityEvent.TYPES_ALL_MASK
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
                    AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            notificationTimeout = 100
        }
        serviceInfo = info
        log("♿ MT5 Accessibility Connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString() ?: return
        if (trainingModeActive && pkg == trainingPackage) {
            handleTrainingEvent(event)
        }
    }

    override fun onInterrupt() { log("♿ Interrupted") }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
        trainingTimeoutJob?.cancel()
        instance = null
        log("♿ Destroyed")
    }

    fun setLogCallback(callback: (String) -> Unit) { logCallback = callback }
    private fun log(msg: String) { logCallback?.invoke(msg) }

    // ═══ TRAINING MODE ═══
    fun startTrainingMode(pkg: String, key: String, callback: (Boolean) -> Unit) {
        trainingModeActive = true
        trainingPackage = pkg
        trainingKey = key
        trainingCallback = callback
        log("🎯 Training: $key on $pkg")
        trainingTimeoutJob?.cancel()
        trainingTimeoutJob = serviceScope.launch {
            delay(TRAINING_TIMEOUT_MS)
            if (trainingModeActive) {
                trainingModeActive = false
                withContext(Dispatchers.Main) { trainingCallback?.invoke(false) }
            }
        }
    }

    private fun handleTrainingEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED) return
        val source = event.source ?: return
        val bounds = Rect()
        source.getBoundsInScreen(bounds)
        if (bounds.width() <= 0 || bounds.height() <= 0) return
        val cx = bounds.centerX()
        val cy = bounds.centerY()
        val element = UiElement(trainingKey, cx, cy,
            source.text?.toString() ?: source.contentDescription?.toString() ?: "", trainingPackage)
        uiCoordinates["${trainingPackage}_${trainingKey}"] = element
        saveCoordinatesToPrefs(trainingPackage, trainingKey, cx, cy)
        log("✅ Trained [$trainingKey] @ ($cx, $cy)")
        trainingModeActive = false
        trainingTimeoutJob?.cancel()
        val cb = trainingCallback
        trainingCallback = null
        mainHandler.post { cb?.invoke(true) }
    }

    private fun saveCoordinatesToPrefs(pkg: String, key: String, x: Int, y: Int) {
        try {
            val prefs = getSharedPreferences("MT5Coordinates", Context.MODE_PRIVATE)
            val json = JSONObject().apply {
                put("x", x); put("y", y); put("timestamp", System.currentTimeMillis())
            }
            prefs.edit().putString("${pkg}_${key}", json.toString()).apply()
        } catch (_: Exception) { }
    }

    private fun loadCoordinatesFromPrefs(pkg: String, key: String): Pair<Int, Int>? {
        return try {
            val prefs = getSharedPreferences("MT5Coordinates", Context.MODE_PRIVATE)
            val jsonStr = prefs.getString("${pkg}_${key}", null) ?: return null
            val json = JSONObject(jsonStr)
            Pair(json.getInt("x"), json.getInt("y"))
        } catch (_: Exception) { null }
    }

    private fun tapAt(x: Int, y: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        return try {
            val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 100)).build()
            var success = false
            val latch = CountDownLatch(1)
            dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    success = true; latch.countDown()
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    success = false; latch.countDown()
                }
            }, null)
            latch.await(2, TimeUnit.SECONDS)
            success
        } catch (_: Exception) { false }
    }

    private fun inputTextViaClipboard(text: String): Boolean {
        return try {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("sentinel_input", text)
            clipboard.setPrimaryClip(clip)

            val root = rootInActiveWindow
            val focused = findFocusedEditable(root)
            if (focused != null) {
                val bundle = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                }
                val success = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle)
                if (success) { log("✅ Text input: $text"); return true }
            }

            val focused2 = findFocusedEditable(rootInActiveWindow)
            if (focused2 != null) {
                val pasted = focused2.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                if (pasted) { log("✅ Paste: $text"); return true }
            }
            log("⚠️ Input failed: $text")
            false
        } catch (e: Exception) {
            log("⚠️ Input error: ${e.message}")
            false
        }
    }

    private fun findFocusedEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        try {
            if (node.isFocused && (node.isEditable || node.className?.contains("EditText") == true)) {
                return node
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                val found = findFocusedEditable(child)
                if (found != null) return found
            }
        } catch (_: Exception) { }
        return null
    }

    private fun clearFocusedField(): Boolean {
        return try {
            val focused = findFocusedEditable(rootInActiveWindow) ?: return false
            val bundle = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
            }
            focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle)
        } catch (_: Exception) { false }
    }

    fun captureScreenshotSilent(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return try {
            var bitmap: Bitmap? = null
            val latch = CountDownLatch(1)
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    try {
                        val hb = screenshot.hardwareBuffer
                        bitmap = Bitmap.wrapHardwareBuffer(hb, screenshot.colorSpace)
                        hb.close()
                    } catch (_: Exception) { }
                    latch.countDown()
                }
                override fun onFailure(errorCode: Int) { latch.countDown() }
            })
            latch.await(3, TimeUnit.SECONDS)
            bitmap
        } catch (_: Exception) { null }
    }

    fun getQuickPrice(): Pair<Double?, Double?>? {
        return try {
            val root = rootInActiveWindow ?: return null
            val bid = findPriceByTag(root, "bid", "sell")
            val ask = findPriceByTag(root, "ask", "buy")
            when {
                bid != null && ask != null -> Pair(bid, ask)
                bid != null -> Pair(bid, bid + 0.5)
                ask != null -> Pair(ask - 0.5, ask)
                else -> null
            }
        } catch (_: Exception) { null }
    }

    private fun findPriceByTag(node: AccessibilityNodeInfo, vararg tags: String): Double? {
        try {
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                val text = child.text?.toString() ?: child.contentDescription?.toString() ?: ""
                if (tags.any { text.contains(it, ignoreCase = true) }) {
                    val match = Regex("""\d{1,5}\.\d{1,3}""").find(text)
                    if (match != null) return match.value.toDoubleOrNull()
                }
                val nested = findPriceByTag(child, *tags)
                if (nested != null) return nested
            }
        } catch (_: Exception) { }
        return null
    }

    fun readOpenPositions(packageName: String): List<OpenPosition>? {
        return try {
            val root = rootInActiveWindow ?: return null
            val positions = mutableListOf<OpenPosition>()
            scanPositions(root, positions)
            positions.take(MAX_POSITIONS)
        } catch (_: Exception) { null }
    }

    private fun scanPositions(node: AccessibilityNodeInfo, positions: MutableList<OpenPosition>) {
        try {
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                val text = child.text?.toString() ?: ""
                parsePositionFromText(text)?.let { positions.add(it) }
                scanPositions(child, positions)
            }
        } catch (_: Exception) { }
    }

    private fun parsePositionFromText(text: String): OpenPosition? {
        return try {
            if (text.isBlank()) return null
            val isBuy = text.contains("buy", true) || text.contains("beli", true)
            val isSell = text.contains("sell", true) || text.contains("jual", true)
            if (!isBuy && !isSell) return null
            val price = Regex("""\d{1,5}\.\d{2,3}""").find(text)?.value?.toDoubleOrNull() ?: return null
            val lot = Regex("""0\.\d{1,2}""").find(text)?.value ?: "0.01"
            val symbol = Regex("""XAU[A-Z]*|EUR[A-Z]*|GBP[A-Z]*|USD[A-Z]*|BTC[A-Z]*|ETH[A-Z]*""").find(text)?.value ?: "XAUUSD"
            val ticket = Regex("""#?\d{6,10}""").find(text)?.value ?: ""
            OpenPosition(price, isBuy, lot, symbol, ticket)
        } catch (_: Exception) { null }
    }

    fun readCurrentScreenText(): String {
        return try {
            val root = rootInActiveWindow ?: return ""
            extractText(root)
        } catch (_: Exception) { "" }
    }

    private fun extractText(node: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        try {
            val text = node.text?.toString() ?: node.contentDescription?.toString()
            if (!text.isNullOrBlank()) sb.append(text).append(" ")
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                sb.append(extractText(child))
            }
        } catch (_: Exception) { }
        return sb.toString()
    }

    fun switchTimeframe(tf: String): Boolean {
        log("⏱️ Switch TF: $tf")
        return try {
            val coords = loadCoordinatesFromPrefs(masterPackageName, "TIMEFRAME_$tf")
                ?: loadCoordinatesFromPrefs(masterPackageName, "TIMEFRAME") ?: return false
            tapAt(coords.first, coords.second)
        } catch (_: Exception) { false }
    }

    fun executeInstitutionalOrder(
        pkg: String, decision: String, db: AppDatabase,
        lot: String, slPoints: Int, tpPoints: Int
    ): Boolean {
        return try {
            when (decision) {
                "CLOSE_ALL" -> executeCloseAll(pkg)
                "BUY", "SELL" -> executeOpenOrder(pkg, decision, lot, slPoints, tpPoints)
                else -> { log("⚠️ Unknown decision: $decision"); false }
            }
        } catch (e: Exception) {
            log("❌ Execute error: ${e.message}")
            false
        }
    }

    private fun executeOpenOrder(pkg: String, decision: String, lot: String, slPoints: Int, tpPoints: Int): Boolean {
        val buttonKey = if (decision == "BUY") "BUY_BUTTON" else "SELL_BUTTON"
        val buttonCoords = loadCoordinatesFromPrefs(pkg, buttonKey)
        if (buttonCoords == null) { log("⚠️ $buttonKey not trained"); return false }

        if (!tapAt(buttonCoords.first, buttonCoords.second)) {
            log("⚠️ Tap $buttonKey failed")
            return false
        }
        Thread.sleep(1000L)

        if (lot != "MT5") {
            val lotCoords = loadCoordinatesFromPrefs(pkg, "LOT_FIELD")
            if (lotCoords != null) {
                tapAt(lotCoords.first, lotCoords.second)
                Thread.sleep(400L)
                clearFocusedField()
                Thread.sleep(200L)
                inputTextViaClipboard(lot)
                Thread.sleep(300L)
                log("📝 LOT: $lot")
            }
        }

        if (slPoints > 0) {
            val slCoords = loadCoordinatesFromPrefs(pkg, "SL_FIELD")
            if (slCoords != null) {
                tapAt(slCoords.first, slCoords.second)
                Thread.sleep(400L)
                clearFocusedField()
                Thread.sleep(200L)
                inputTextViaClipboard(slPoints.toString())
                Thread.sleep(300L)
                log("📝 SL: $slPoints")
            }
        }

        if (tpPoints > 0) {
            val tpCoords = loadCoordinatesFromPrefs(pkg, "TP_FIELD")
            if (tpCoords != null) {
                tapAt(tpCoords.first, tpCoords.second)
                Thread.sleep(400L)
                clearFocusedField()
                Thread.sleep(200L)
                inputTextViaClipboard(tpPoints.toString())
                Thread.sleep(300L)
                log("📝 TP: $tpPoints")
            }
        }

        Thread.sleep(500L)
        val confirmKey = if (decision == "BUY") "CONFIRM_BUY" else "CONFIRM_SELL"
        val confirmCoords = loadCoordinatesFromPrefs(pkg, confirmKey)
            ?: loadCoordinatesFromPrefs(pkg, buttonKey)
        if (confirmCoords != null) {
            tapAt(confirmCoords.first, confirmCoords.second)
        }

        log("✅ Order $decision executed")
        return true
    }

    private fun executeCloseAll(pkg: String): Boolean {
        log("🛑 CLOSE ALL initiated")
        return try {
            val positions = readOpenPositions(pkg)
            if (positions.isNullOrEmpty()) { log("✅ No open positions"); return true }
            log("🔄 Closing ${positions.size} positions...")
            var closed = 0
            for (pos in positions) {
                try {
                    val rowCoords = findPositionRow(pos.price)
                    if (rowCoords == null) { log("⚠️ Position @ ${pos.price} not found"); continue }

                    tapAt(rowCoords.first, rowCoords.second)
                    Thread.sleep(500L)

                    val closeCoords = loadCoordinatesFromPrefs(pkg, "CLOSE_MENU")
                    if (closeCoords != null) {
                        tapAt(closeCoords.first, closeCoords.second)
                        Thread.sleep(500L)
                    }

                    val confirmCoords = loadCoordinatesFromPrefs(pkg, "CLOSE_CONFIRM")
                    if (confirmCoords != null) {
                        tapAt(confirmCoords.first, confirmCoords.second)
                        Thread.sleep(500L)
                        closed++
                        log("✅ Closed @ ${pos.price}")
                    }
                } catch (e: Exception) {
                    log("❌ Failed ${pos.price}: ${e.message}")
                }
            }
            log("🏁 Closed $closed/${positions.size}")
            closed > 0
        } catch (e: Exception) {
            log("❌ Close all error: ${e.message}")
            false
        }
    }

    private fun findPositionRow(entryPrice: Double): Pair<Int, Int>? {
        return try {
            val root = rootInActiveWindow ?: return null
            val priceStr = String.format(Locale.US, "%.2f", entryPrice)
            val row = searchNodeByText(root, priceStr) ?: return null
            val bounds = Rect()
            row.getBoundsInScreen(bounds)
            if (bounds.width() > 0 && bounds.height() > 0) Pair(bounds.centerX(), bounds.centerY())
            else null
        } catch (_: Exception) { null }
    }

    private fun searchNodeByText(node: AccessibilityNodeInfo, searchText: String): AccessibilityNodeInfo? {
        try {
            val text = node.text?.toString() ?: ""
            if (text.contains(searchText, ignoreCase = true)) return node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                val found = searchNodeByText(child, searchText)
                if (found != null) return found
            }
        } catch (_: Exception) { }
        return null
    }

    fun modifyPositionSL(pkg: String, entryPrice: Double, newSL: Double, isBuy: Boolean): Boolean {
        return try {
            log("📈 Modify SL: $entryPrice → $newSL")
            val rowCoords = findPositionRow(entryPrice) ?: return false
            tapAt(rowCoords.first, rowCoords.second)
            Thread.sleep(500L)

            val modifyCoords = loadCoordinatesFromPrefs(pkg, "MODIFY_MENU") ?: return false
            tapAt(modifyCoords.first, modifyCoords.second)
            Thread.sleep(500L)

            val slCoords = loadCoordinatesFromPrefs(pkg, "SL_FIELD")
            if (slCoords != null) {
                tapAt(slCoords.first, slCoords.second)
                Thread.sleep(400L)
                clearFocusedField()
                inputTextViaClipboard(String.format(Locale.US, "%.2f", newSL))
                Thread.sleep(300L)
            }

            val confirmCoords = loadCoordinatesFromPrefs(pkg, "CONFIRM_MODIFY")
            if (confirmCoords != null) tapAt(confirmCoords.first, confirmCoords.second)
            log("✅ SL modified to $newSL")
            true
        } catch (e: Exception) {
            log("❌ Modify SL error: ${e.message}")
            false
        }
    }

    fun closePartialPosition(pkg: String, entryPrice: Double, closePercent: Int, lotSize: Double, isBuy: Boolean): Boolean {
        return try {
            val safePercent = closePercent.coerceIn(1, 100)
            log("💰 Partial close: $safePercent% @ $entryPrice")
            val rowCoords = findPositionRow(entryPrice) ?: return false
            tapAt(rowCoords.first, rowCoords.second)
            Thread.sleep(500L)

            val closeCoords = loadCoordinatesFromPrefs(pkg, "CLOSE_MENU") ?: return false
            tapAt(closeCoords.first, closeCoords.second)
            Thread.sleep(500L)

            val partialCoords = loadCoordinatesFromPrefs(pkg, "PARTIAL_VOLUME_FIELD")
            if (partialCoords != null) {
                val partialLot = (lotSize * safePercent / 100.0).coerceAtLeast(0.01)
                tapAt(partialCoords.first, partialCoords.second)
                Thread.sleep(400L)
                clearFocusedField()
                inputTextViaClipboard(String.format(Locale.US, "%.2f", partialLot))
                Thread.sleep(300L)
            }

            val confirmCoords = loadCoordinatesFromPrefs(pkg, "PARTIAL_CONFIRM")
            if (confirmCoords != null) tapAt(confirmCoords.first, confirmCoords.second)
            log("✅ Partial close $safePercent%")
            true
        } catch (e: Exception) {
            log("❌ Partial close error: ${e.message}")
            false
        }
    }

    fun closePositionAt(pkg: String, entryPrice: Double, isBuy: Boolean): Boolean {
        return try {
            val rowCoords = findPositionRow(entryPrice) ?: return false
            tapAt(rowCoords.first, rowCoords.second)
            Thread.sleep(500L)
            val closeCoords = loadCoordinatesFromPrefs(pkg, "CLOSE_MENU")
            if (closeCoords != null) tapAt(closeCoords.first, closeCoords.second)
            log("✅ Position closed @ $entryPrice")
            true
        } catch (e: Exception) { false }
    }

    fun getTrainedElements(pkg: String): Map<String, Pair<Int, Int>> {
        val elements = mutableMapOf<String, Pair<Int, Int>>()
        val keys = listOf("BUY_BUTTON", "SELL_BUTTON", "LOT_FIELD", "SL_FIELD", "TP_FIELD",
            "MODIFY_MENU", "CLOSE_MENU", "PARTIAL_VOLUME_FIELD", "PARTIAL_CONFIRM",
            "CONFIRM_BUY", "CONFIRM_SELL", "CONFIRM_MODIFY", "CLOSE_CONFIRM")
        keys.forEach { key -> loadCoordinatesFromPrefs(pkg, key)?.let { elements[key] = it } }
        return elements
    }

    fun isFullyTrained(pkg: String): Boolean {
        val trained = getTrainedElements(pkg)
        return trained.containsKey("BUY_BUTTON") && trained.containsKey("SELL_BUTTON")
    }
}
