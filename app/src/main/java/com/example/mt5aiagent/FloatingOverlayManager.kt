package com.example.mt5aiagent

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView

class FloatingOverlayManager(private val service: AccessibilityService) {

    private var windowManager: WindowManager? = null
    private val activeMarkers = mutableListOf<View>()

    init {
        try {
            windowManager = service.getSystemService(AccessibilityService.WINDOW_SERVICE) as? WindowManager
        } catch (_: Exception) { }
    }

    fun showMarkerAt(x: Int, y: Int, label: String, mode: String = "execution", durationMs: Long = 2500) {
        try {
            val wm = windowManager ?: return

            val textView = TextView(service).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 12f
                setPadding(16, 8, 16, 8)

                val bg = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 20f
                    setColor(when (mode) {
                        "warning" -> Color.parseColor("#FF9800")
                        "success" -> Color.parseColor("#4CAF50")
                        "error" -> Color.parseColor("#F44336")
                        else -> Color.parseColor("#2196F3")
                    })
                }
                background = bg
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else
                    @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                this.x = x
                this.y = y
            }

            wm.addView(textView, params)
            activeMarkers.add(textView)

            // Auto-hide setelah durationMs
            textView.postDelayed({
                try {
                    wm.removeView(textView)
                    activeMarkers.remove(textView)
                } catch (_: Exception) { }
            }, durationMs)

        } catch (_: Exception) { }
    }

    fun hideAllMarkers() {
        try {
            val wm = windowManager ?: return
            activeMarkers.forEach {
                try { wm.removeView(it) } catch (_: Exception) { }
            }
            activeMarkers.clear()
        } catch (_: Exception) { }
    }
}
