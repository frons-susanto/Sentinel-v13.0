package com.example.mt5aiagent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.hardware.HardwareBuffer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.RequiresApi
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Alias top-level: `OpenPosition` DAN `MT5AccessibilityService.OpenPosition` keduanya valid. */
typealias OpenPosition = MT5AccessibilityService.OpenPosition

object ExternalActivityTracker {
    @Volatile var lastExternalActivityMs: Long = 0L
    @Volatile var isBotPerformingAction: Boolean = false
    fun recordUserActivityIfNotBot(eventType: Int) {
        if (isBotPerformingAction) return
        when (eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> lastExternalActivityMs = System.currentTimeMillis()
        }
    }
}

object NodeTextMatcher {
    enum class MatchMode { EXACT, CONTAINS }
    data class MatchResult(val clickableNode: AccessibilityNodeInfo?, val boundsInScreen: Rect, val matchedText: String, val viewId: String)

    fun normalize(input: CharSequence?): String {
        if (input == null) return ""
        return input.toString().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
    }

    fun matchesAny(candidateLabel: String, targets: List<String>, mode: MatchMode = MatchMode.EXACT): Boolean {
        if (candidateLabel.isEmpty()) return false
        return targets.any { raw ->
            val t = normalize(raw); if (t.isEmpty()) return@any false
            when (mode) { MatchMode.EXACT -> candidateLabel == t; MatchMode.CONTAINS -> candidateLabel.contains(t) }
        }
    }

    fun findClickableTarget(root: AccessibilityNodeInfo?, labels: List<String>, mode: MatchMode = MatchMode.EXACT, maxNodes: Int = 400): MatchResult? {
        if (root == null || labels.isEmpty()) return null
        val queue = ArrayDeque<AccessibilityNodeInfo>(); queue.add(root); var visited = 0
        while (queue.isNotEmpty() && visited < maxNodes) {
            val node = queue.removeFirst(); visited++
            if (!node.isVisibleToUser) continue
            val rawText = node.text?.toString().orEmpty(); val rawDesc = node.contentDescription?.toString().orEmpty()
            val hit = when {
                matchesAny(normalize(rawText), labels, mode) -> rawText.trim()
                matchesAny(normalize(rawDesc), labels, mode) -> rawDesc.trim()
                else -> null
            }
            if (hit != null) {
                val clickable = findClickableAncestorOrSelf(node, 4); val target = clickable ?: node
                val rect = Rect(); target.getBoundsInScreen(rect)
                if (!rect.isEmpty) {
                    val vid = target.viewIdResourceName?.takeIf { it.isNotBlank() } ?: node.viewIdResourceName.orEmpty()
                    return MatchResult(clickable, rect, hit, vid)
                }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.addLast(it) }
        }
        return null
    }

    fun findClickableAncestorOrSelf(start: AccessibilityNodeInfo, maxDepth: Int): AccessibilityNodeInfo? {
        if (start.isClickable) return start
        var current = start.parent; var depth = 0
        while (current != null && depth < maxDepth) {
            if (current.isVisibleToUser && current.isClickable) return current
            current = current.parent; depth++
        }
        return null
    }
}

data class ExecutionStepTarget(
    val actionKey: String, val preferredText: String = "", val preferredViewId: String = "",
    val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0,
    val hitCount: Int = 0, val failCount: Int = 0, val updatedAt: Long = 0L, val learnedLabels: List<String> = emptyList()
) {
    fun toBoundsRect(): Rect? { if (right <= left || bottom <= top) return null; return Rect(left, top, right, bottom) }
}

object ExecutionMapStore {
    private const val PREFS_NAME = "SentinelXExecutionMap"
    private const val KEY_MAP_JSON = "execution_targets_json"
    private val cache = mutableMapOf<String, ExecutionStepTarget>()
    @Volatile private var loaded = false
    private fun keyOf(p: String, a: String) = "$p::$a"

    @Synchronized fun snapshotAll(): Map<String, ExecutionStepTarget> = cache.toMap()

    @Synchronized fun loadIfNeeded(context: Context) {
        if (loaded) return
        val raw = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_MAP_JSON, null)
        if (!raw.isNullOrBlank()) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val pkg = o.optString("pkg", ""); val act = o.optString("act", "")
                    if (pkg.isBlank() || act.isBlank()) continue
                    val learned = mutableListOf<String>(); val la = o.optJSONArray("learned")
                    if (la != null) for (j in 0 until la.length()) { val t = la.optString(j, "").trim(); if (t.isNotEmpty() && learned.none { it.equals(t, true) }) learned.add(t) }
                    cache[keyOf(pkg, act)] = ExecutionStepTarget(act, o.optString("text", ""), o.optString("vid", ""),
                        o.optInt("l", 0), o.optInt("t", 0), o.optInt("r", 0), o.optInt("b", 0),
                        o.optInt("hits", 0), o.optInt("fails", 0), o.optLong("ts", 0L), learned)
                }
            } catch (_: Exception) { }
        }
        loaded = true
    }

    @Synchronized fun getTarget(context: Context, packageName: String, actionKey: String): ExecutionStepTarget? {
        loadIfNeeded(context); return cache[keyOf(packageName, actionKey)]
    }

    @Synchronized fun learnLabel(context: Context, packageName: String, actionKey: String, customLabel: String, makePreferred: Boolean = true) {
        val cleaned = customLabel.trim(); if (cleaned.isEmpty()) return
        loadIfNeeded(context); val k = keyOf(packageName, actionKey); val prev = cache[k]
        val merged = buildList { add(cleaned); prev?.learnedLabels?.forEach { if (!it.equals(cleaned, true)) add(it) } }.take(12)
        cache[k] = ExecutionStepTarget(actionKey, if (makePreferred) cleaned else (prev?.preferredText ?: cleaned),
            prev?.preferredViewId.orEmpty(), prev?.left ?: 0, prev?.top ?: 0, prev?.right ?: 0, prev?.bottom ?: 0,
            (prev?.hitCount ?: 0) + 1, 0, System.currentTimeMillis(), merged)
        persistCache(context)
    }

    @Synchronized fun recordMatchAndPersist(context: Context, packageName: String, actionKey: String, matchedText: String, viewId: String, bounds: Rect) {
        loadIfNeeded(context); val k = keyOf(packageName, actionKey); val prev = cache[k]; val cm = matchedText.trim()
        val merged = buildList { if (cm.isNotEmpty()) add(cm); prev?.learnedLabels?.forEach { if (!it.equals(cm, true)) add(it) } }.take(12)
        cache[k] = ExecutionStepTarget(actionKey, cm.ifBlank { prev?.preferredText.orEmpty() }, viewId.ifBlank { prev?.preferredViewId.orEmpty() },
            bounds.left, bounds.top, bounds.right, bounds.bottom, (prev?.hitCount ?: 0) + 1, 0, System.currentTimeMillis(), merged)
        persistCache(context)
    }

    @Synchronized fun recordFailure(context: Context, packageName: String, actionKey: String) {
        loadIfNeeded(context); val prev = cache[keyOf(packageName, actionKey)] ?: return
        val nf = prev.failCount + 1; val clear = nf >= 3
        cache[keyOf(packageName, actionKey)] = prev.copy(
            left = if (clear) 0 else prev.left, top = if (clear) 0 else prev.top,
            right = if (clear) 0 else prev.right, bottom = if (clear) 0 else prev.bottom,
            failCount = nf, updatedAt = System.currentTimeMillis())
        persistCache(context)
    }

    @Synchronized fun snapshotForPackage(context: Context, packageName: String): Map<String, ExecutionStepTarget> {
        loadIfNeeded(context); val prefix = "$packageName::"; val out = LinkedHashMap<String, ExecutionStepTarget>()
        cache.forEach { (k, v) -> if (k.startsWith(prefix)) out[k.removePrefix(prefix)] = v }; return out
    }

    @Synchronized fun forgetTarget(context: Context, packageName: String, actionKey: String): Boolean {
        loadIfNeeded(context); val removed = cache.remove(keyOf(packageName, actionKey)) != null
        if (removed) persistCache(context); return removed
    }

    private fun persistCache(context: Context) {
        val arr = JSONArray()
        cache.entries.sortedByDescending { it.value.hitCount }.forEach { (mapKey, item) ->
            val parts = mapKey.split("::", limit = 2)
            if (parts.size == 2) arr.put(JSONObject().apply {
                put("pkg", parts[0]); put("act", parts[1]); put("text", item.preferredText); put("vid", item.preferredViewId)
                put("l", item.left); put("t", item.top); put("r", item.right); put("b", item.bottom)
                put("hits", item.hitCount); put("fails", item.failCount); put("ts", item.updatedAt); put("learned", JSONArray(item.learnedLabels))
            })
        }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_MAP_JSON, arr.toString()).apply()
    }
}

object PopupInterceptor {
    private val abortKeywords = listOf("insufficient funds", "not enough money", "margin", "invalid stops", "market is closed", "disconnected", "error", "gagal", "saldo tidak cukup")
    private val dismissLabels = listOf("later", "nanti", "dismiss", "close", "tutup", "skip", "lewati", "not now")
    enum class Result { NO_POPUP, DISMISSED, ABORT_DUE_TO_ERROR }

    fun handleIfPresent(root: AccessibilityNodeInfo?): Result {
        if (root == null) return Result.NO_POPUP
        val all = collectVisibleTexts(root).joinToString(" ").lowercase(Locale.ROOT)
        if (abortKeywords.any { all.contains(it) }) return Result.ABORT_DUE_TO_ERROR
        val m = NodeTextMatcher.findClickableTarget(root, dismissLabels, NodeTextMatcher.MatchMode.CONTAINS)
        if (m != null && m.clickableNode?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) { SystemClock.sleep(250L); return Result.DISMISSED }
        return Result.NO_POPUP
    }

    private fun collectVisibleTexts(root: AccessibilityNodeInfo, maxNodes: Int = 350): List<String> {
        val result = mutableListOf<String>(); val queue = ArrayDeque<AccessibilityNodeInfo>(); queue.add(root); var visited = 0
        while (queue.isNotEmpty() && visited < maxNodes) {
            val node = queue.removeFirst(); visited++
            if (!node.isVisibleToUser) continue
            node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { result.add(it) }
            node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { result.add(it) }
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.addLast(it) }
        }
        return result
    }
}

object AdaptiveLabelResolver {
    private val mt5DefaultLabels: Map<String, List<String>> = mapOf(
        "OPEN_ORDER_MENU" to listOf("New order", "Order baru", "Trade", "Buka order", "+"),
        "ORDER_BUY" to listOf("Buy by Market", "BUY", "Buy", "Beli", "Beli sekarang"),
        "ORDER_SELL" to listOf("Sell by Market", "SELL", "Sell", "Jual", "Jual sekarang"),
        "CLOSE_POSITION" to listOf("Close position", "Close", "Close with profit", "Close with loss", "Tutup posisi", "Tutup"),
        "CLOSE_ALL" to listOf("Close all", "Close all positions", "Tutup semua", "Tutup semua posisi"),
        "MODIFY_SL" to listOf("Modify position", "Modify", "Ubah posisi", "Ubah", "Save", "Simpan"),
        "TIMEFRAME_MENU" to listOf("Timeframe", "Timeframes", "Period", "Periode", "Interval", "M1", "M5", "M15", "M30", "H1", "H4", "D1", "W1", "MN"),
        "TF_M1" to listOf("M1", "1M", "1 minute", "1 min", "1 menit"),
        "TF_M5" to listOf("M5", "5M", "5 minutes", "5 min", "5 menit"),
        "TF_M15" to listOf("M15", "15M", "15 minutes", "15 min", "15 menit"),
        "TF_M30" to listOf("M30", "30M", "30 minutes", "30 min", "30 menit"),
        "TF_H1" to listOf("H1", "1H", "1 hour", "60 minutes", "1 jam"),
        "TF_H4" to listOf("H4", "4H", "4 hours", "4 jam"),
        "TF_D1" to listOf("D1", "1D", "Daily", "1 day", "Harian"),
        "TF_W1" to listOf("W1", "1W", "Weekly", "Mingguan"),
        "TF_MN" to listOf("MN", "MN1", "1MN", "Monthly", "Bulanan")
    )
    private val genericBrokerExtraLabels: Map<String, List<String>> = mapOf(
        "ORDER_BUY" to listOf("Long", "Go Long", "Beli Instan"),
        "ORDER_SELL" to listOf("Short", "Go Short", "Jual Instan"),
        "CLOSE_POSITION" to listOf("Exit", "Square off", "Selesai"),
        "CLOSE_ALL" to listOf("Exit all", "Close everything", "Tutup semua order")
    )

    fun resolveLabels(context: Context, packageName: String, actionKey: String, trainedLabels: List<String> = emptyList(), customOverrideLabels: List<String> = emptyList()): List<String> {
        val saved = ExecutionMapStore.getTarget(context, packageName, actionKey)
        val isMt5 = packageName.contains("metatrader", true) || packageName.contains("metaquotes", true)
        val base = mt5DefaultLabels[actionKey].orEmpty()
        val extra = if (!isMt5) genericBrokerExtraLabels[actionKey].orEmpty() else emptyList()
        val raw = buildList {
            addAll(customOverrideLabels)
            if (!saved?.preferredText.isNullOrBlank()) add(saved!!.preferredText)
            saved?.learnedLabels?.let { addAll(it) }
            addAll(trainedLabels); addAll(base); addAll(extra)
        }
        val seen = LinkedHashSet<String>(); val result = mutableListOf<String>()
        for (l in raw) { val c = l.trim(); if (c.isEmpty()) continue; if (seen.add(NodeTextMatcher.normalize(c))) result.add(c) }
        return result
    }
}

class MT5AccessibilityService : AccessibilityService() {

    /** Nested — agar `MT5AccessibilityService.OpenPosition` valid. */
    data class OpenPosition(
        val ticketOrId: String = "",
        val symbol: String = "XAUUSD",
        val side: String = "",
        val volume: Double = 0.0,
        val entryPrice: Double = 0.0,
        val currentPrice: Double = 0.0,
        val profit: Double = 0.0,
        val rawText: String = ""
    ) {
        val isBuy: Boolean get() = side.equals("BUY", ignoreCase = true)
        val isSell: Boolean get() = side.equals("SELL", ignoreCase = true)
        val price: Double get() = entryPrice
        val lotSize: Double get() = volume
    }

    private var logCallback: ((String) -> Unit)? = null
    private val gestureExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    val hitMap: MutableMap<String, ExecutionStepTarget> = ConcurrentHashMap()

    @Volatile private var lastScreenshotMs: Long = 0L
    @Volatile private var lastScreenshotErrorCode: Int = 0
    private val screenshotMinIntervalMs = 500L

    @Volatile private var trainingActive = false
    @Volatile private var trainingPackage = ""
    @Volatile private var trainingActionKey = ""
    @Volatile private var trainingCallback: ((Boolean) -> Unit)? = null
    private var trainingTimeoutRunnable: Runnable? = null

    companion object {
        @Volatile var instance: MT5AccessibilityService? = null
        @Volatile var masterPackageName: String = "net.metaquotes.metatrader5"
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        ExecutionMapStore.loadIfNeeded(this)
        hitMap.clear(); hitMap.putAll(ExecutionMapStore.snapshotAll())
        try {
            val info = serviceInfo ?: AccessibilityServiceInfo()
            info.eventTypes = AccessibilityEvent.TYPES_ALL_MASK
            info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            info.flags = info.flags or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            info.notificationTimeout = 100
            serviceInfo = info
        } catch (_: Exception) { }
        logCallback?.invoke("MT5AccessibilityService terhubung (Adaptive Map aktif)")
    }

    override fun onUnbind(intent: Intent?): Boolean { finishTraining(false); if (instance === this) instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { finishTraining(false); if (instance === this) instance = null; try { gestureExecutor.shutdownNow() } catch (_: Exception) { }; super.onDestroy() }
    fun setLogCallback(callback: ((String) -> Unit)?) { logCallback = callback }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        ExternalActivityTracker.recordUserActivityIfNotBot(event.eventType)
        if (trainingActive) { try { handleTrainingEvent(event) } catch (_: Exception) { } }
    }

    override fun onInterrupt() { logCallback?.invoke("AccessibilityService terinterupsi") }

    fun getForegroundPackage(): String? = try { rootInActiveWindow?.packageName?.toString() } catch (_: Exception) { null }

    fun readCurrentScreenText(): String {
        val root = rootInActiveWindow ?: return ""
        val lines = mutableListOf<String>(); val queue = ArrayDeque<AccessibilityNodeInfo>(); queue.add(root); var visited = 0
        while (queue.isNotEmpty() && visited < 600) {
            val node = queue.removeFirst(); visited++
            if (!node.isVisibleToUser) continue
            val txt = node.text?.toString()?.trim().orEmpty(); val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val combined = if (txt.isNotEmpty()) txt else desc; if (combined.isNotEmpty()) lines.add(combined)
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.addLast(it) }
        }
        return lines.joinToString("\n")
    }

    fun getQuickPrice(): Pair<Double?, Double?> {
        val screenText = readCurrentScreenText()
        if (screenText.isBlank()) return Pair(null, null)
        val candidates = Regex("""\b(\d{3,5}(?:\.\d{1,3})?)\b""").findAll(screenText)
            .mapNotNull { it.groupValues.getOrNull(1)?.toDoubleOrNull() }.filter { it in 100.0..50000.0 }.toList()
        if (candidates.isEmpty()) return Pair(null, null)
        val first = candidates.first(); val second = candidates.getOrNull(1) ?: first
        return Pair(first, second)
    }

    fun switchTimeframe(timeframe: String): Boolean {
        val tf = timeframe.trim().uppercase(Locale.ROOT); if (tf.isEmpty()) return false
        val actionKey = "TF_$tf"
        val labels = AdaptiveLabelResolver.resolveLabels(this, masterPackageName, actionKey).ifEmpty { listOf(tf) }
        ExternalActivityTracker.isBotPerformingAction = true
        try {
            if (executeAdaptiveStepWithRetry(masterPackageName, actionKey, labels, 1200L, 300L, 1, 2, false, false)) return true
            val menuOpened = executeAdaptiveStepWithRetry(masterPackageName, "TIMEFRAME_MENU",
                AdaptiveLabelResolver.resolveLabels(this, masterPackageName, "TIMEFRAME_MENU"), 1500L, 300L, 1, 2, false, false)
            if (menuOpened) {
                SystemClock.sleep(400L)
                if (executeAdaptiveStepWithRetry(masterPackageName, actionKey, labels, 1800L, 300L, 2, 2, false, false)) return true
            }
            logCallback?.invoke("Gagal switch ke $tf - latih bounds lewat Training Mode")
            return false
        } finally { SystemClock.sleep(150L); ExternalActivityTracker.isBotPerformingAction = false }
    }

    /** Overload untuk pemanggil yang menyertakan packageName. */
    fun readOpenPositions(packageName: String): List<OpenPosition> = readOpenPositions()

    fun readOpenPositions(): List<OpenPosition> {
        val screenText = readCurrentScreenText(); if (screenText.isBlank()) return emptyList()
        val lines = screenText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return lines.filter { line ->
            val lower = line.lowercase(Locale.ROOT)
            (lower.contains("buy") || lower.contains("sell")) && Regex("""\d+\.\d+""").containsMatchIn(lower)
        }.mapIndexed { idx, line ->
            val side = if (line.contains("sell", true)) "SELL" else "BUY"
            val nums = Regex("""\d+(?:\.\d+)?""").findAll(line).mapNotNull { it.value.toDoubleOrNull() }.toList()
            val sym = Regex("""\b[A-Z]{6}\b""").find(line.uppercase(Locale.ROOT))?.value ?: "XAUUSD"
            OpenPosition("POS_${idx + 1}", sym, side, nums.firstOrNull() ?: 0.01,
                nums.getOrNull(1) ?: 0.0, nums.getOrNull(2) ?: 0.0, nums.lastOrNull() ?: 0.0, line)
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun screenshotToSoftwareBitmap(screenshot: ScreenshotResult): Bitmap? {
        var hardware: HardwareBuffer? = null; var wrapped: Bitmap? = null
        return try {
            hardware = screenshot.hardwareBuffer; val cs = screenshot.colorSpace
            if (hardware == null || cs == null) return null
            wrapped = Bitmap.wrapHardwareBuffer(hardware, cs) ?: return null
            wrapped.copy(Bitmap.Config.ARGB_8888, false)
        } catch (_: Exception) { null } finally {
            try { wrapped?.recycle() } catch (_: Exception) { }
            try { hardware?.close() } catch (_: Exception) { }
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun describeScreenshotError(code: Int): String = when (code) {
        ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> "interval terlalu pendek"
        ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY -> "display tidak valid"
        ERROR_TAKE_SCREENSHOT_INVALID_WINDOW -> "window tidak valid"
        ERROR_TAKE_SCREENSHOT_SECURE_WINDOW -> "window FLAG_SECURE"
        ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> "izin ditolak - canTakeScreenshot belum aktif / toggle ulang layanan"
        ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR -> "kesalahan internal"
        else -> "kode $code"
    }

    fun getLastScreenshotErrorCode(): Int = lastScreenshotErrorCode

    fun captureScreenshotSilent(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        if (gestureExecutor.isShutdown) return null
        return try {
            val elapsed = SystemClock.uptimeMillis() - lastScreenshotMs
            if (lastScreenshotMs > 0L && elapsed < screenshotMinIntervalMs) SystemClock.sleep(screenshotMinIntervalMs - elapsed)
            lastScreenshotMs = SystemClock.uptimeMillis()
            var captured: Bitmap? = null; val latch = CountDownLatch(1)
            takeScreenshot(Display.DEFAULT_DISPLAY, gestureExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    try { captured = screenshotToSoftwareBitmap(screenshot) } catch (_: Exception) { } finally { latch.countDown() }
                }
                override fun onFailure(errorCode: Int) {
                    lastScreenshotErrorCode = errorCode
                    logCallback?.invoke("Screenshot gagal: ${describeScreenshotError(errorCode)}"); latch.countDown()
                }
            })
            if (!latch.await(4, TimeUnit.SECONDS)) logCallback?.invoke("Screenshot timeout (>4s)")
            captured
        } catch (_: Exception) { null }
    }

    fun clickAtRect(rect: Rect): Boolean {
        if (rect.isEmpty) return false
        val path = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 60L)).build()
        val latch = CountDownLatch(1); var success = false
        return try {
            dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { success = true; latch.countDown() }
                override fun onCancelled(gestureDescription: GestureDescription?) { success = false; latch.countDown() }
            }, null)
            latch.await(1, TimeUnit.SECONDS); success
        } catch (_: Exception) { false }
    }

    fun tapAt(x: Int, y: Int): Boolean = clickAtRect(Rect(x - 1, y - 1, x + 1, y + 1))

    fun executeAdaptiveStepWithRetry(
        packageName: String, actionKey: String, fallbackLabels: List<String>,
        timeoutMs: Long = 3500L, pollIntervalMs: Long = 300L, maxClickAttempts: Int = 3,
        maxDismissAttempts: Int = 2, manageBotFlag: Boolean = true, allowContainsMatch: Boolean = true
    ): Boolean {
        val deadlineMs = SystemClock.uptimeMillis() + timeoutMs; var clickAttempts = 0; var dismissAttempts = 0
        if (manageBotFlag) ExternalActivityTracker.isBotPerformingAction = true
        try {
            while (SystemClock.uptimeMillis() < deadlineMs) {
                val root = rootInActiveWindow
                if (root != null) {
                    when (PopupInterceptor.handleIfPresent(root)) {
                        PopupInterceptor.Result.ABORT_DUE_TO_ERROR -> { logCallback?.invoke("Abort [$actionKey]: pesan error di layar"); return false }
                        PopupInterceptor.Result.DISMISSED -> {
                            dismissAttempts++
                            if (dismissAttempts > maxDismissAttempts) { logCallback?.invoke("Abort [$actionKey]: batas pop-up"); return false }
                            SystemClock.sleep(300L); continue
                        }
                        PopupInterceptor.Result.NO_POPUP -> Unit
                    }
                    if (clickAttempts >= maxClickAttempts) break
                    val match = NodeTextMatcher.findClickableTarget(root, fallbackLabels, NodeTextMatcher.MatchMode.EXACT)
                        ?: if (allowContainsMatch) NodeTextMatcher.findClickableTarget(root, fallbackLabels, NodeTextMatcher.MatchMode.CONTAINS) else null
                    if (match != null) {
                        clickAttempts++
                        val clicked = if (match.clickableNode != null) match.clickableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK) else clickAtRect(match.boundsInScreen)
                        if (clicked) {
                            ExecutionMapStore.recordMatchAndPersist(this, packageName, actionKey, match.matchedText, match.viewId, match.boundsInScreen)
                            ExecutionMapStore.getTarget(this, packageName, actionKey)?.let { hitMap["$packageName::$actionKey"] = it }
                            logCallback?.invoke("Map hit [$actionKey]: \"${match.matchedText}\""); return true
                        }
                    }
                }
                val remaining = deadlineMs - SystemClock.uptimeMillis(); if (remaining <= 0L) break
                SystemClock.sleep(minOf(pollIntervalMs, remaining))
            }
            val saved = ExecutionMapStore.getTarget(this, packageName, actionKey)
            val savedRect = if (saved != null && saved.failCount < 3) saved.toBoundsRect() else null
            if (savedRect != null && clickAtRect(savedRect)) { logCallback?.invoke("Map fallback bounds [$actionKey] dieksekusi"); return true }
            ExecutionMapStore.recordFailure(this, packageName, actionKey); return false
        } finally { if (manageBotFlag) { SystemClock.sleep(250L); ExternalActivityTracker.isBotPerformingAction = false } }
    }

    fun startTrainingMode(packageName: String, actionKey: String, timeoutMs: Long = 60_000L, callback: (Boolean) -> Unit) {
        finishTraining(false)
        trainingPackage = packageName; trainingActionKey = actionKey; trainingCallback = callback; trainingActive = true
        logCallback?.invoke("Training [$actionKey] aktif - sentuh tombolnya di $packageName")
        val r = Runnable { if (trainingActive) finishTraining(false) }; trainingTimeoutRunnable = r
        mainHandler.postDelayed(r, timeoutMs.coerceIn(5_000L, 300_000L))
    }

    fun cancelTrainingMode() { finishTraining(false) }
    fun isTrainingActive(): Boolean = trainingActive
    fun getTrainedElements(packageName: String): Map<String, ExecutionStepTarget> = ExecutionMapStore.snapshotForPackage(this, packageName)

    private fun handleTrainingEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED) return
        val pkg = event.packageName?.toString() ?: return
        if (!pkg.equals(trainingPackage, true)) return
        val source = event.source ?: return
        val target = NodeTextMatcher.findClickableAncestorOrSelf(source, 4) ?: source
        val bounds = Rect(); target.getBoundsInScreen(bounds); if (bounds.isEmpty) return
        val label = target.text?.toString()?.trim().orEmpty().ifBlank { source.text?.toString()?.trim().orEmpty() }
            .ifBlank { target.contentDescription?.toString()?.trim().orEmpty() }.ifBlank { source.contentDescription?.toString()?.trim().orEmpty() }
        val viewId = target.viewIdResourceName.orEmpty().ifBlank { source.viewIdResourceName.orEmpty() }
        ExecutionMapStore.recordMatchAndPersist(this, pkg, trainingActionKey, label, viewId, bounds)
        ExecutionMapStore.getTarget(this, pkg, trainingActionKey)?.let { hitMap["$pkg::$trainingActionKey"] = it }
        logCallback?.invoke("Terlatih [$trainingActionKey] \"$label\" @ ${bounds.toShortString()}")
        finishTraining(true)
    }

    private fun finishTraining(success: Boolean) {
        trainingTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }; trainingTimeoutRunnable = null
        if (!trainingActive) return
        trainingActive = false; val cb = trainingCallback; trainingCallback = null
        if (!success) logCallback?.invoke("Training [$trainingActionKey] berakhir tanpa hasil")
        trainingPackage = ""; trainingActionKey = ""
        if (cb != null) mainHandler.post { try { cb.invoke(success) } catch (_: Exception) { } }
    }

    fun executeInstitutionalOrder(
        packageName: String, decision: String,
        @Suppress("UNUSED_PARAMETER") db: AppDatabase, @Suppress("UNUSED_PARAMETER") lotSize: String,
        @Suppress("UNUSED_PARAMETER") slPoints: Int, @Suppress("UNUSED_PARAMETER") tpPoints: Int
    ): Boolean {
        val actionKey = when (decision.uppercase(Locale.ROOT)) {
            "BUY" -> "ORDER_BUY"; "SELL" -> "ORDER_SELL"; "CLOSE_ALL" -> "CLOSE_ALL"; else -> "ORDER_${decision.uppercase(Locale.ROOT)}"
        }
        ExternalActivityTracker.isBotPerformingAction = true
        try {
            val directLabels = AdaptiveLabelResolver.resolveLabels(this, packageName, actionKey)
            val activeRoot = rootInActiveWindow
            val hasDirect = NodeTextMatcher.findClickableTarget(activeRoot, directLabels, NodeTextMatcher.MatchMode.EXACT) != null ||
                NodeTextMatcher.findClickableTarget(activeRoot, directLabels, NodeTextMatcher.MatchMode.CONTAINS) != null
            if (!hasDirect && (actionKey == "ORDER_BUY" || actionKey == "ORDER_SELL")) {
                val savedMenu = ExecutionMapStore.getTarget(this, packageName, "OPEN_ORDER_MENU")
                if (savedMenu != null && savedMenu.hitCount > 0) {
                    executeAdaptiveStepWithRetry(packageName, "OPEN_ORDER_MENU", AdaptiveLabelResolver.resolveLabels(this, packageName, "OPEN_ORDER_MENU"), 2000L, 300L, 1, 2, false)
                    SystemClock.sleep(300L)
                }
            }
            return executeAdaptiveStepWithRetry(packageName, actionKey, AdaptiveLabelResolver.resolveLabels(this, packageName, actionKey), manageBotFlag = false)
        } finally { SystemClock.sleep(250L); ExternalActivityTracker.isBotPerformingAction = false }
    }

    fun closePartialPosition(packageName: String, @Suppress("UNUSED_PARAMETER") entryPrice: Double, @Suppress("UNUSED_PARAMETER") closePercent: Int, @Suppress("UNUSED_PARAMETER") lotVolume: Double, @Suppress("UNUSED_PARAMETER") isBuy: Boolean): Boolean =
        executeAdaptiveStepWithRetry(packageName, "CLOSE_PARTIAL", AdaptiveLabelResolver.resolveLabels(this, packageName, "CLOSE_POSITION"))

    fun closePositionAt(packageName: String, @Suppress("UNUSED_PARAMETER") entryPrice: Double, @Suppress("UNUSED_PARAMETER") isBuy: Boolean): Boolean =
        executeAdaptiveStepWithRetry(packageName, "CLOSE_POSITION", AdaptiveLabelResolver.resolveLabels(this, packageName, "CLOSE_POSITION"))

    fun modifyPositionSL(packageName: String, @Suppress("UNUSED_PARAMETER") entryPrice: Double, @Suppress("UNUSED_PARAMETER") newSL: Double, @Suppress("UNUSED_PARAMETER") isBuy: Boolean): Boolean =
        executeAdaptiveStepWithRetry(packageName, "MODIFY_SL", AdaptiveLabelResolver.resolveLabels(this, packageName, "MODIFY_SL"))
}
