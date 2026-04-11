package com.precious.app.processing

import androidx.camera.core.ImageProxy
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Signal pipeline for camera-based PPG:
 * - Extracts average red channel per frame (downsampled)
 * - Applies single-pole low-pass + high-pass (to remove drift)
+ * - Detects peaks with adaptive threshold
 * - Computes BPM over sliding window with a confidence metric
 */
class SignalProcessor {
    private val samples: ArrayDeque<Sample> = ArrayDeque()
    private val peaks: ArrayDeque<Long> = ArrayDeque()

    private var lp: Double = 0.0
    private var hp: Double = 0.0

    private val windowMs = 10_000L
    private val minPeakDistanceMs = 450L // ~133 BPM upper bound
    private val alphaLp = 0.1          // low-pass smoothing
    private val alphaHp = 0.1          // high-pass smoothing
    private val warmupMs = 2_000L

    data class Sample(val timestamp: Long, val filtered: Double, val raw: Double)

    /** Production entrypoint: read intensity from image, close image, process sample. */
    fun consume(image: ImageProxy): Pair<Float, Float>? {
        val ts = System.currentTimeMillis()
        val intensity = extractRedMean(image) ?: run {
            image.close()
            return null
        }
        image.close()
        return consumeValues(intensity, ts)
    }

    /** Test-friendly entrypoint: inject raw intensity + timestamp. */
    fun consumeValues(redValue: Double, timestampMs: Long): Pair<Float, Float>? {
        val filtered = bandpass(redValue)
        pushSample(Sample(timestampMs, filtered, redValue))
        detectPeak(timestampMs, filtered)
        trimOld(timestampMs)
        return computeBpm(timestampMs)
    }

    fun reset() {
        samples.clear()
        peaks.clear()
        lp = 0.0
        hp = 0.0
    }

    private fun bandpass(x: Double): Double {
        // low-pass
        lp = alphaLp * x + (1 - alphaLp) * lp
        // high-pass (remove drift)
        val hpIn = x - lp
        hp = alphaHp * hpIn + (1 - alphaHp) * hp
        return hp
    }

    private fun pushSample(sample: Sample) {
        samples += sample
        while (samples.size > 1200) samples.removeFirst()
    }

    private fun detectPeak(ts: Long, value: Double) {
        if (samples.size < 3) return
        val prev = samples.elementAt(samples.size - 2).filtered
        val prevPrev = samples.elementAt(samples.size - 3).filtered

        // Simple peak: value greater than neighbors and above adaptive threshold
        val amplitude = value - rollingMean()
        val threshold = rollingStd() * 0.8
        if (amplitude > threshold && prev > prevPrev && prev > value) {
            val lastPeak = peaks.lastOrNull() ?: 0L
            if (ts - lastPeak > minPeakDistanceMs) peaks += ts
        }
    }

    private fun trimOld(now: Long) {
        while (samples.isNotEmpty() && now - samples.first().timestamp > windowMs) {
            samples.removeFirst()
        }
        while (peaks.isNotEmpty() && now - peaks.first() > windowMs) {
            peaks.removeFirst()
        }
    }

    private fun computeBpm(now: Long): Pair<Float, Float>? {
        if (now - (samples.firstOrNull()?.timestamp ?: now) < warmupMs) return null
        if (peaks.size < 2) return null

        // Use average RR interval for better stability
        val intervals = peaks.zipWithNext { a, b -> (b - a).coerceAtLeast(1L) }
        val avgIntervalMs = intervals.average()
        val bpm = 60_000.0 / avgIntervalMs

        // Clamp to physiological range; drop outliers
        if (bpm < 35 || bpm > 190) return null

        val conf = confidence()
        return bpm.toFloat() to conf
    }

    private fun confidence(): Float {
        // Confidence from peak count density and signal-to-noise ratio
        val peakDensity = min(1.0, peaks.size / 8.0) // 8 peaks ~10s at 48 BPM+
        val snr = (rollingAmplitude() / (rollingStd().takeIf { it > 1e-3 } ?: 1e-3)).coerceIn(0.0, 3.0) / 3.0
        return ((peakDensity + snr) / 2.0).toFloat()
    }

    private fun rollingMean(): Double {
        if (samples.isEmpty()) return 0.0
        val sum = samples.sumOf { it.filtered }
        return sum / samples.size
    }

    private fun rollingStd(): Double {
        if (samples.size < 2) return 1.0
        val mean = rollingMean()
        val variance = samples.sumOf { (it.filtered - mean).pow(2) } / (samples.size - 1)
        return sqrt(variance)
    }

    private fun rollingAmplitude(): Double {
        if (samples.isEmpty()) return 0.0
        val values = samples.map { it.filtered }
        return (values.maxOrNull() ?: 0.0) - (values.minOrNull() ?: 0.0)
    }

    private fun extractRedMean(image: ImageProxy): Double? {
        if (image.format != android.graphics.ImageFormat.YUV_420_888) return null
        val planes = image.planes
        if (planes.size < 3) return null

        val yBuf = planes[0].buffer.duplicate()
        val uBuf = planes[1].buffer.duplicate()
        val vBuf = planes[2].buffer.duplicate()

        val yRowStride = planes[0].rowStride
        val yPixelStride = planes[0].pixelStride
        val uRowStride = planes[1].rowStride
        val uPixelStride = planes[1].pixelStride
        val vRowStride = planes[2].rowStride
        val vPixelStride = planes[2].pixelStride

        val width = image.width
        val height = image.height
        val stepX = max(1, width / 64)
        val stepY = max(1, height / 64)

        var sum = 0.0
        var count = 0
        for (y in 0 until height step stepY) {
            val yIndexBase = y * yRowStride
            val uvRow = (y / 2)
            val uIndexBase = uvRow * uRowStride
            val vIndexBase = uvRow * vRowStride
            for (x in 0 until width step stepX) {
                val yIndex = yIndexBase + x * yPixelStride
                val uvCol = x / 2
                val uIndex = uIndexBase + uvCol * uPixelStride
                val vIndex = vIndexBase + uvCol * vPixelStride

                val yVal = yBuf.getSafe(yIndex)
                val uVal = uBuf.getSafe(uIndex)
                val vVal = vBuf.getSafe(vIndex)

                val r = (yVal + 1.402 * (vVal - 128)).coerceIn(0.0, 255.0)
                sum += r
                count++
            }
        }
        if (count == 0) return null
        return sum / count
    }
    private fun ByteBuffer.getSafe(index: Int): Int =
        if (index in 0 until limit()) (get(index).toInt() and 0xFF) else 0
}
