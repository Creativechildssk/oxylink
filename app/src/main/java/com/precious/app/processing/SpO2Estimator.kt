package com.precious.app.processing

import kotlin.math.max
import kotlin.math.sqrt

class SpO2Estimator {
    private val window = ArrayDeque<RgbMean>()
    private val windowMs = 10_000L

    /** Returns SpO2 (percentage) and confidence 0..1, or null if not enough data */
    fun consume(rgb: RgbMean, timestampMs: Long): Pair<Float, Float>? {
        window += rgb
        while (window.size > 1200) window.removeFirst()
        // No per-sample timestamp stored; assume 30fps ~ 33ms spacing
        val approximateDuration = window.size * 33L
        if (approximateDuration < 5000) return null

        val reds = window.map { it.r }
        val blues = window.map { it.b }
        val redMean = reds.average()
        val blueMean = blues.average()
        val redAc = std(reds, redMean)
        val blueAc = std(blues, blueMean)
        if (redMean == 0.0 || blueMean == 0.0 || blueAc == 0.0) return null

        val ratio = (redAc / redMean) / (blueAc / blueMean)
        val spo2 = (110.0 - 25.0 * ratio).coerceIn(80.0, 100.0)

        // Confidence: based on number of samples and signal stability
        val stability = (1.0 - (redAc / redMean)).coerceIn(0.0, 1.0)
        val countFactor = (window.size / 200.0).coerceIn(0.0, 1.0)
        val confidence = (0.5 * stability + 0.5 * countFactor).toFloat()
        return spo2.toFloat() to confidence
    }

    fun reset() {
        window.clear()
    }

    private fun std(values: List<Double>, mean: Double): Double {
        if (values.size < 2) return 0.0
        val variance = values.sumOf { (it - mean) * (it - mean) } / (values.size - 1)
        return sqrt(variance)
    }
}