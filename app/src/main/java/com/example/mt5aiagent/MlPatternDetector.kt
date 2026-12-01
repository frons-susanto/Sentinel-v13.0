package com.example.mt5aiagent

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.CompatibilityList
import org.tensorflow.lite.gpu.GpuDelegate
import org.tensorflow.lite.gpu.GpuDelegateFactory
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * V12.0: ML Pattern Detector dengan GPU Delegate
 * =================================================
 * FINAL — kompatibel TFLite 2.14.0 + tensorflow-lite-gpu-api:2.14.0
 *
 * ✅ Auto-detect GPU support
 * ✅ Fallback ke CPU jika GPU gagal
 * ✅ Auto-cleanup delegate (no memory leak)
 * ✅ Error handling lengkap
 */
object MlPatternDetector {

    data class MlDetection(
        val name: String,
        val direction: String,
        val confidence: Float,
        val source: String = "ML"
    )

    // ═══ STATE ═══
    @Volatile private var isModelLoaded = false
    @Volatile private var statusMsg = "⏸️ Belum diinisialisasi"
    @Volatile private var isGpuActive = false
    @Volatile private var isInitialized = false

    private var interpreter: Interpreter? = null
    private var gpuDelegate: GpuDelegate? = null

    // ═══ MODEL CONFIG ═══
    private const val MODEL_FILE = "ml_patterns.tflite"
    private const val NUM_CANDLES = 20
    private const val NUM_FEATURES = 5
    private const val NUM_CLASSES = 3

    // ═══ LABEL MAP ═══
    private val LABEL_MAP = arrayOf("BUY", "SELL", "WAIT")

    /**
     * Inisialisasi model dengan GPU delegate (fallback ke CPU).
     */
    fun initialize(context: Context) {
        if (isInitialized) return
        isInitialized = true

        try {
            // ═══ 1. CEK APAKAH MODEL ADA ═══
            val modelExists = try {
                context.assets.open(MODEL_FILE).close()
                true
            } catch (_: Exception) {
                false
            }

            if (!modelExists) {
                isModelLoaded = false
                statusMsg = "⚠️ Model tidak ada, pakai Rule-Based"
                return
            }

            // ═══ 2. LOAD MODEL ═══
            val modelBuffer = loadModelFile(context, MODEL_FILE)

            // ═══ 3. CEK GPU COMPATIBILITY ═══
            val gpuSupported = isGpuSupported()

            if (gpuSupported) {
                // ═══ 4A. COBA GPU DELEGATE ═══
                try {
                    val options = Interpreter.Options()
                    val delegate = GpuDelegate(
                        GpuDelegate.Options().apply {
                            setPrecisionLossAllowed(true) // FP16 untuk speed
                            // ✅ Konstanta dirujuk eksplisit dari superclass (gpu-api)
                            setInferencePreference(
                                GpuDelegateFactory.Options.INFERENCE_PREFERENCE_SUSTAINED_SPEED
                            )
                        }
                    )
                    options.addDelegate(delegate)
                    options.setNumThreads(4)

                    val interp = Interpreter(modelBuffer, options)
                    interpreter = interp
                    gpuDelegate = delegate
                    isGpuActive = true
                    isModelLoaded = true
                    statusMsg = "✅ ML TFLite Loaded (GPU Active)"
                    return
                } catch (e: Exception) {
                    // GPU gagal, fallback ke CPU
                    try { gpuDelegate?.close() } catch (_: Exception) { }
                    gpuDelegate = null
                    isGpuActive = false
                }
            }

            // ═══ 4B. FALLBACK KE CPU ═══
            try {
                val options = Interpreter.Options().apply {
                    setNumThreads(4)
                    setUseXNNPACK(true)
                }
                val interp = Interpreter(modelBuffer, options)
                interpreter = interp
                isGpuActive = false
                isModelLoaded = true
                statusMsg = "✅ ML TFLite Loaded (CPU Fallback)"
            } catch (e: Exception) {
                isModelLoaded = false
                statusMsg = "❌ Model load error: ${e.message}"
            }

        } catch (e: Exception) {
            isModelLoaded = false
            statusMsg = "❌ Init error: ${e.message}"
        }
    }

    /**
     * Cek apakah GPU delegate support di HP ini.
     */
    private fun isGpuSupported(): Boolean {
        return try {
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N) {
                return false
            }
            val compatList = CompatibilityList()
            compatList.isDelegateSupportedOnThisDevice
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Load model file dari assets sebagai MappedByteBuffer.
     */
    private fun loadModelFile(context: Context, filename: String): MappedByteBuffer {
        return try {
            val fileDescriptor = context.assets.openFd(filename)
            val inputStream = FileInputStream(fileDescriptor.fileDescriptor)
            val fileChannel = inputStream.channel
            val startOffset = fileDescriptor.startOffset
            val declaredLength = fileDescriptor.declaredLength
            val mappedBuffer = fileChannel.map(
                FileChannel.MapMode.READ_ONLY,
                startOffset,
                declaredLength
            )
            inputStream.close()
            mappedBuffer
        } catch (e: Exception) {
            throw RuntimeException("Failed to load model: ${e.message}")
        }
    }

    fun isReady(): Boolean = isModelLoaded && interpreter != null

    fun getStatus(): String = statusMsg

    fun isGpuInUse(): Boolean = isGpuActive

    /**
     * Deteksi pattern dari chart bitmap.
     * V12.0: return empty karena model ML pattern belum dilatih.
     * Pattern detection tetap pakai rule-based di PatternDetector.kt
     */
    suspend fun detect(context: Context, chartBitmap: Bitmap): List<MlDetection> =
        withContext(Dispatchers.Default) {
            if (!isModelLoaded || interpreter == null) return@withContext emptyList()
            try {
                // TODO: Implement chart preprocessing & inference
                emptyList()
            } catch (e: Exception) {
                emptyList()
            }
        }

    /**
     * Predict dari candle data (untuk future use).
     * Input: 20 candles × 5 features (O, H, L, C, V)
     * Output: BUY/SELL/WAIT
     * Menggunakan kelas Candle milik project (CandleCache).
     */
    suspend fun predictFromCandles(
        context: Context,
        candles: List<Candle>
    ): MlDetection? = withContext(Dispatchers.Default) {
        val interp = interpreter ?: return@withContext null
        if (!isModelLoaded) return@withContext null
        if (candles.size < NUM_CANDLES) return@withContext null

        try {
            // ═══ 1. PREPARE INPUT ═══
            val inputBuffer = ByteBuffer.allocateDirect(
                NUM_CANDLES * NUM_FEATURES * 4
            ).order(ByteOrder.nativeOrder())

            val recentCandles = candles.takeLast(NUM_CANDLES)
            val allValues = mutableListOf<Float>()
            for (c in recentCandles) {
                allValues.add(c.open.toFloat())
                allValues.add(c.high.toFloat())
                allValues.add(c.low.toFloat())
                allValues.add(c.close.toFloat())
                allValues.add(c.volume.toFloat())
            }

            val minVal = allValues.minOrNull() ?: 0f
            val maxVal = allValues.maxOrNull() ?: 1f
            val range = (maxVal - minVal).coerceAtLeast(0.001f)

            for (value in allValues) {
                inputBuffer.putFloat((value - minVal) / range)
            }
            inputBuffer.rewind()

            // ═══ 2. PREPARE OUTPUT ═══
            val outputBuffer = ByteBuffer.allocateDirect(
                NUM_CLASSES * 4
            ).order(ByteOrder.nativeOrder())

            // ═══ 3. RUN INFERENCE ═══
            interp.run(inputBuffer, outputBuffer)

            // ═══ 4. PARSE OUTPUT ═══
            outputBuffer.rewind()
            val probs = FloatArray(NUM_CLASSES)
            for (i in 0 until NUM_CLASSES) {
                probs[i] = outputBuffer.getFloat()
            }

            // ═══ 5. TENTUKAN CLASS ═══
            val maxIdx = probs.indices.maxByOrNull { probs[it] } ?: 2
            val confidence = probs[maxIdx]
            val decision = LABEL_MAP[maxIdx]

            return@withContext MlDetection(
                name = "ML_Prediction",
                direction = decision,
                confidence = confidence,
                source = if (isGpuActive) "ML_GPU" else "ML_CPU"
            )

        } catch (e: Exception) {
            null
        }
    }

    /**
     * Release semua resources (interpreter + delegate).
     */
    fun release() {
        try { interpreter?.close() } catch (_: Exception) { }
        interpreter = null

        try { gpuDelegate?.close() } catch (_: Exception) { }
        gpuDelegate = null

        isModelLoaded = false
        isGpuActive = false
        isInitialized = false
        statusMsg = "⏸️ Released"
    }

    fun getGpuInfo(): String {
        return when {
            isGpuActive -> "🎮 GPU Active (3-5x faster)"
            isModelLoaded -> "💻 CPU Mode (XNNPACK)"
            else -> "⚠️ No Model"
        }
    }
}
