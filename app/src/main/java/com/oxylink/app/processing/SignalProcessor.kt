package com.oxylink.app.processing

import androidx.camera.core.ImageProxy
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Signal pipeline for camera-based PPG:
 * - Extracts average red channel per frame (downsampled)
 * - Applies single-pole low-pass + high-pass (to remove drift)
 * - Detects peaks with adaptive threshold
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
        detectPeak()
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
        lp = alphaLp * x + (1 - alphaLp) * lp
        val hpIn = x - lp
        hp = alphaHp * hpIn + (1 - alphaHp) * hp
        return hp
    }

    private fun pushSample(sample: Sample) {
        samples += sample
        while (samples.size > 1200) samples.removeFirst()
    }

    private fun detectPeak() {
        if (samples.size < 3) return
        val a = samples.elementAt(samples.size - 3)
        val b = samples.elementAt(samples.size - 2)
        val c = samples.elementAt(samples.size - 1)

        val mean = rollingMean()
        val std = rollingStd().coerceAtLeast(1e-3)
        val prominence = b.filtered - mean
        val threshold = max(std * 0.9, 0.35)

        if (prominence > threshold && b.filtered > a.filtered && b.filtered > c.filtered) {
            val lastPeak = peaks.lastOrNull() ?: 0L
            if (b.timestamp - lastPeak > minPeakDistanceMs) peaks += b.timestamp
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

        val intervals = peaks.zipWithNext { a, b -> (b - a).coerceAtLeast(1L) }
        val validIntervals = intervals.filter { it in 350L..1800L }
        if (validIntervals.size < 2) return null

        val sorted = validIntervals.sorted()
        val mid = sorted.size / 2
        val medianIntervalMs = if (sorted.size % 2 == 0) {
            (sorted[mid - 1] + sorted[mid]) / 2.0
        } else {
            sorted[mid].toDouble()
        }
        val bpm = 60_000.0 / medianIntervalMs
        if (bpm < 35 || bpm > 190) return null

        val conf = confidence(medianIntervalMs, validIntervals)
        return bpm.toFloat() to conf
    }

    private fun confidence(medianIntervalMs: Double, intervals: List<Long>): Float {
        val peakDensity = min(1.0, peaks.size / 8.0)
        val snr = (rollingAmplitude() / (rollingStd().takeIf { it > 1e-3 } ?: 1e-3)).coerceIn(0.0, 3.0) / 3.0
        val intervalStd = if (intervals.size < 2) {
            0.0
        } else {
            val variance = intervals.sumOf { (it - medianIntervalMs).pow(2) } / (intervals.size - 1)
            sqrt(variance)
        }
        val rhythm = (1.0 - (intervalStd / (medianIntervalMs * 0.25)).coerceIn(0.0, 1.0))
        return (0.35 * peakDensity + 0.35 * snr + 0.30 * rhythm).toFloat().coerceIn(0f, 1f)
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
    private fun java.nio.ByteBuffer.getSafe(index: Int): Int =
        if (index in 0 until limit()) (get(index).toInt() and 0xFF) else 0
}