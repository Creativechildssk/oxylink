package com.oxylink.app.processing

import androidx.camera.core.ImageProxy
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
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
    private var smoothedBpm: Double? = null

    private val windowMs = 10_000L
    private val analysisWindowMs = 8_000L
    private val minPeakDistanceMs = 520L // ~115 BPM upper bound for conservative peak fallback
    private val alphaLp = 0.1          // low-pass smoothing
    private val alphaHp = 0.1          // high-pass smoothing
    private val warmupMs = 2_000L
    private val minBpm = 45.0
    private val maxBpm = 170.0
    private val bpmSmoothing = 0.28

    data class Sample(val timestamp: Long, val filtered: Double, val raw: Double)
    data class AutoCorrEstimate(val bpm: Double, val periodicity: Double, val sampleCount: Int)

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
        smoothedBpm = null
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
        val threshold = max(std * 1.1, 0.40)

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
        val auto = estimateAutocorrelationBpm(now) ?: return null
        val peakBpm = estimatePeakBpm()
        val candidate = auto.bpm
        val blended = smoothedBpm?.let { prev -> prev + bpmSmoothing * (candidate - prev) } ?: candidate
        smoothedBpm = blended

        val agreement = if (peakBpm == null) {
            0.5
        } else {
            (1.0 - (abs(peakBpm - blended) / 24.0)).coerceIn(0.0, 1.0)
        }
        val conf = confidence(auto, agreement)
        return blended.toFloat() to conf
    }

    private fun estimateAutocorrelationBpm(now: Long): AutoCorrEstimate? {
        val recent = samples.filter { now - it.timestamp <= analysisWindowMs }
        if (recent.size < 45) return null

        val values = recent.map { it.filtered }
        val mean = values.average()
        val centered = DoubleArray(values.size) { idx -> values[idx] - mean }

        val durationMs = (recent.last().timestamp - recent.first().timestamp).coerceAtLeast(1L)
        val avgDtMs = durationMs.toDouble() / (recent.size - 1)
        if (avgDtMs <= 0.0) return null

        val minLag = max(2, floor((60_000.0 / maxBpm) / avgDtMs).toInt())
        val maxLag = min(centered.size - 2, ceil((60_000.0 / minBpm) / avgDtMs).toInt())
        if (maxLag <= minLag) return null

        var bestLag = -1
        var bestCorr = -1.0
        var secondCorr = -1.0

        for (lag in minLag..maxLag) {
            var dot = 0.0
            var energyA = 0.0
            var energyB = 0.0
            for (i in lag until centered.size) {
                val a = centered[i]
                val b = centered[i - lag]
                dot += a * b
                energyA += a * a
                energyB += b * b
            }
            if (energyA <= 1e-9 || energyB <= 1e-9) continue
            val corr = dot / sqrt(energyA * energyB)
            if (corr > bestCorr) {
                secondCorr = bestCorr
                bestCorr = corr
                bestLag = lag
            } else if (corr > secondCorr) {
                secondCorr = corr
            }
        }

        if (bestLag < 0 || bestCorr <= 0.10) return null
        val intervalMs = bestLag * avgDtMs
        val bpm = 60_000.0 / intervalMs
        if (bpm !in minBpm..maxBpm) return null

        val corrStrength = bestCorr.coerceIn(0.0, 1.0)
        val separation = (bestCorr - secondCorr).coerceAtLeast(0.0)
        val periodicity = (0.75 * corrStrength + 0.25 * (separation / 0.25).coerceIn(0.0, 1.0)).coerceIn(0.0, 1.0)

        return AutoCorrEstimate(bpm = bpm, periodicity = periodicity, sampleCount = recent.size)
    }

    private fun estimatePeakBpm(): Double? {
        if (peaks.size < 2) return null
        val intervals = peaks.zipWithNext { a, b -> (b - a).coerceAtLeast(1L) }
        val validIntervals = intervals.filter { it in 450L..1800L }
        if (validIntervals.size < 2) return null

        val sorted = validIntervals.sorted()
        val mid = sorted.size / 2
        val medianIntervalMs = if (sorted.size % 2 == 0) {
            (sorted[mid - 1] + sorted[mid]) / 2.0
        } else {
            sorted[mid].toDouble()
        }
        return 60_000.0 / medianIntervalMs
    }

    private fun confidence(auto: AutoCorrEstimate, peakAgreement: Double): Float {
        val peakDensity = min(1.0, peaks.size / 8.0)
        val snr = (rollingAmplitude() / (rollingStd().takeIf { it > 1e-3 } ?: 1e-3)).coerceIn(0.0, 3.0) / 3.0
        val sampleCoverage = (auto.sampleCount / 120.0).coerceIn(0.0, 1.0)
        val conf = 0.40 * auto.periodicity + 0.20 * snr + 0.20 * peakDensity + 0.20 * peakAgreement
        return (conf * sampleCoverage).toFloat().coerceIn(0f, 1f)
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
        val vBuf = planes[2].buffer.duplicate()

        val yRowStride = planes[0].rowStride
        val yPixelStride = planes[0].pixelStride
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
            val vIndexBase = uvRow * vRowStride
            for (x in 0 until width step stepX) {
                val yIndex = yIndexBase + x * yPixelStride
                val uvCol = x / 2
                val vIndex = vIndexBase + uvCol * vPixelStride

                val yVal = yBuf.getSafe(yIndex)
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