package com.example.mt5aiagent

import android.content.Context

object IndicatorCalibrator {
    fun cancelWizard() { /* Dummy */ }
    fun getCalibratedRegion(context: Context, key: String): FloatArray = floatArrayOf(0.85f, 0.10f, 0.98f, 0.15f)
}
