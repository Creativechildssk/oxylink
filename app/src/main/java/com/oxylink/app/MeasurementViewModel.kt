package com.oxylink.app

import android.app.Application
import androidx.camera.core.ImageAnalysis
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.oxylink.app.data.AppDatabase
import com.oxylink.app.data.BpmSample
import com.oxylink.app.data.BpmStatsRow
import com.oxylink.app.data.DailyBpmRow
import com.oxylink.app.data.WeeklyBpmRow
import com.oxylink.app.processing.SignalProcessor
import com.oxylink.app.processing.SpO2Estimator
import com.oxylink.app.processing.FrameAverages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

data class UiState(
    val bpm: Float? = null,
    val confidence: Float = 0f,
    val spo2: Float? = null,
    val spo2Confidence: Float = 0f,
    val isMeasuring: Boolean = false,
    val permissionGranted: Boolean = false,
    val remainingMillis: Long = 0L,
    val guidanceMessage: String? = null,
    val torchEnabled: Boolean = false
)

data class PeriodSummaryUi(
    val minBpm: Int? = null,
    val maxBpm: Int? = null,
    val avgBpm: Int? = null,
    val readings: Int = 0
)

data class TrendPointUi(
    val label: String,
    val minBpm: Int,
    val maxBpm: Int,
    val avgBpm: Int,
    val readings: Int
)

data class ReportsUiState(
    val today: PeriodSummaryUi = PeriodSummaryUi(),
    val week: PeriodSummaryUi = PeriodSummaryUi(),
    val month: PeriodSummaryUi = PeriodSummaryUi(),
    val weeklyTrend: List<TrendPointUi> = emptyList(),
    val monthlyTrend: List<TrendPointUi> = emptyList()
)

private data class ReportWindow(
    val todayStartMs: Long,
    val todayEndMs: Long,
    val weekStartMs: Long,
    val weekEndMs: Long,
    val monthStartMs: Long,
    val monthEndMs: Long
) {
    companion object {
        fun current(zoneId: ZoneId): ReportWindow {
            val nowDate = LocalDate.now(zoneId)
            val startOfToday = nowDate.toEpochStartMs(zoneId)
            val endOfToday = nowDate.plusDays(1).toEpochStartMs(zoneId) - 1

            val startOfWeekDate = nowDate.with(DayOfWeek.MONDAY)
            val endOfWeekDate = startOfWeekDate.plusDays(7)

            val startOfMonthDate = nowDate.withDayOfMonth(1)
            val endOfMonthDate = startOfMonthDate.plusMonths(1)

            return ReportWindow(
                todayStartMs = startOfToday,
                todayEndMs = endOfToday,
                weekStartMs = startOfWeekDate.toEpochStartMs(zoneId),
                weekEndMs = endOfWeekDate.toEpochStartMs(zoneId) - 1,
                monthStartMs = startOfMonthDate.toEpochStartMs(zoneId),
                monthEndMs = endOfMonthDate.toEpochStartMs(zoneId) - 1
            )
        }

        private fun LocalDate.toEpochStartMs(zoneId: ZoneId): Long =
            atStartOfDay(zoneId).toInstant().toEpochMilli()
    }
}

class MeasurementViewModel(application: Application) : AndroidViewModel(application) {
    private val processor = SignalProcessor()
    private val spo2Estimator = SpO2Estimator()
    private val db by lazy {
        Room.databaseBuilder(application, AppDatabase::class.java, "oxylink.db")
            .fallbackToDestructiveMigration()
            .build()
    }
    private val dao by lazy { db.bpmDao() }
    private var timerJob: Job? = null
    private val measurementDurationMs = 8_000L
    private val maxTorchSessionMs = 20_000L
    private val minimumReportConfidence = 0.45f
    private val motionFrameThreshold = 140
    private val noFingerFrameThreshold = 180
    private val stabilizationMs = 4_500L
    private val calibrationMs = 3_500L
    private val restartCooldownMs = 6_000L
    private val stabilityThresholdConfidence = 0.6f
    private val stabilityLockWindowMs = 1_500L   // confidence must hold for this long before locking
    private val zoneId = ZoneId.systemDefault()
    private val reportWindow = MutableStateFlow(ReportWindow.current(zoneId))
    private var motionFrameStreak = 0
    private var noFingerFrameStreak = 0
    private var lastRedValue: Double? = null
    private var lastForcedRestartMs = 0L
    private var measurementSessionStartedMs = 0L
    private var measurementStartedMs = 0L
    private var achievedStabilityOnce = false
    private var stabilityStartMs = 0L   // when we first hit stabilityThresholdConfidence in this streak
    private var calibrationSamples = 0
    private var sumR = 0.0
    private var sumRG = 0.0
    private var sumRB = 0.0
    private var jumpMean = 0.0
    private var jumpM2 = 0.0
    private var adaptiveMinRed = 45.0
    private var adaptiveRgRatio = 1.03
    private var adaptiveRbRatio = 1.05
    private var adaptiveMotionThreshold = 0.18

    private enum class FrameIssue {
        NO_FINGER,
        MOTION
    }

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState
    val history = dao.latest(20).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val reports: StateFlow<ReportsUiState> = reportWindow
        .flatMapLatest { window ->
            combine(
                dao.statsBetween(window.todayStartMs, window.todayEndMs, minimumReportConfidence),
                dao.statsBetween(window.weekStartMs, window.weekEndMs, minimumReportConfidence),
                dao.statsBetween(window.monthStartMs, window.monthEndMs, minimumReportConfidence),
                dao.dailyStatsBetween(window.weekStartMs, window.weekEndMs, minimumReportConfidence),
                dao.dailyStatsBetween(window.monthStartMs, window.monthEndMs, minimumReportConfidence)
            ) { today, week, month, weeklyRows, monthlyRows ->
                ReportsUiState(
                    today = today.toSummary(),
                    week = week.toSummary(),
                    month = month.toSummary(),
                    weeklyTrend = weeklyRows.map { it.toTrendPoint() },
                    monthlyTrend = monthlyRows.map { it.toTrendPoint() }
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReportsUiState())

    val cameraAnalyzer: ImageAnalysis.Analyzer = ImageAnalysis.Analyzer { image ->
        if (!_uiState.value.isMeasuring) {
            image.close()
            return@Analyzer
        }

        val ts = System.currentTimeMillis()
        if (measurementSessionStartedMs > 0L && ts - measurementSessionStartedMs >= maxTorchSessionMs) {
            image.close()
            stopForFlashSafety()
            return@Analyzer
        }

        val rgb = FrameAverages.rgbMean(image)
        val inCalibration = ts - measurementStartedMs <= calibrationMs

        rgb?.let { frame ->
            if (inCalibration) {
                updateCalibration(frame.r, frame.g, frame.b)
                _uiState.update {
                    it.copy(guidanceMessage = "Calibrating sensor... keep finger still for a moment.")
                }
            }
        }

        // Null frames can happen transiently on some devices; do not treat them as finger-loss.
        val issue = rgb?.let { assessFrameQuality(it.r, it.g, it.b) }
        if (!inCalibration) {
            when (issue) {
            FrameIssue.NO_FINGER -> {
                noFingerFrameStreak += 1
                motionFrameStreak = 0
                _uiState.update {
                    it.copy(guidanceMessage = "Finger removed. Place finger fully over camera and flash.")
                }
            }

            FrameIssue.MOTION -> {
                motionFrameStreak += 1
                noFingerFrameStreak = 0
                _uiState.update {
                    it.copy(guidanceMessage = "Too much movement. Keep finger still.")
                }
            }

            null -> {
                motionFrameStreak = 0
                noFingerFrameStreak = 0
                _uiState.update { it.copy(guidanceMessage = null) }
            }
        }
        }

        // Stability-lock: confidence must hold >= stabilityThresholdConfidence for stabilityLockWindowMs
        // before we permanently disable restarts for this measurement session.
        val currentConfidence = _uiState.value.confidence
        if (!achievedStabilityOnce) {
            if (currentConfidence >= stabilityThresholdConfidence) {
                if (stabilityStartMs == 0L) {
                    stabilityStartMs = ts   // start timing the stable window
                } else if (ts - stabilityStartMs >= stabilityLockWindowMs) {
                    achievedStabilityOnce = true
                    _uiState.update { it.copy(guidanceMessage = null) }   // clear any residual guidance
                }
            } else {
                stabilityStartMs = 0L   // confidence dropped — reset stability timer
            }
        }

        val shouldRestart = !achievedStabilityOnce && 
            ts - measurementStartedMs > max(stabilizationMs, calibrationMs) &&
            (motionFrameStreak >= motionFrameThreshold || noFingerFrameStreak >= noFingerFrameThreshold)

        if (shouldRestart && ts - lastForcedRestartMs >= restartCooldownMs) {
            lastForcedRestartMs = ts
            restartFromBeginning("Signal reset. Keep finger still and measurement starts again.")
            image.close()
            return@Analyzer
        }

        val redResult = rgb?.let { processor.consumeValues(it.r, ts) }
        val spo2Result = rgb?.let { spo2Estimator.consume(it, ts) }
        image.close()

        redResult?.let { (bpm, confidence) ->
            _uiState.update { it.copy(bpm = bpm, confidence = confidence) }
            val spo2Snapshot = _uiState.value.spo2
            val spo2ConfidenceSnapshot = _uiState.value.spo2Confidence
            viewModelScope.launch(Dispatchers.IO) {
                dao.insert(
                    BpmSample(
                        bpm = bpm,
                        confidence = confidence,
                        timestamp = ts,
                        spo2 = spo2Snapshot,
                        spo2Confidence = spo2ConfidenceSnapshot
                    )
                )
            }
        }
        spo2Result?.let { (spo2, conf) ->
            _uiState.update { it.copy(spo2 = spo2, spo2Confidence = conf) }
        }
    }

    fun start() {
        timerJob?.cancel()
        motionFrameStreak = 0
        noFingerFrameStreak = 0
        lastRedValue = null
        achievedStabilityOnce = false
        stabilityStartMs = 0L
        resetCalibration()
        measurementSessionStartedMs = System.currentTimeMillis()
        measurementStartedMs = System.currentTimeMillis()
        _uiState.update {
            it.copy(
                isMeasuring = true,
                torchEnabled = true,
                remainingMillis = measurementDurationMs,
                bpm = null,
                confidence = 0f,
                spo2 = null,
                spo2Confidence = 0f,
                guidanceMessage = "Keep finger still. Flash auto-stops after about 20 seconds for safety."
            )
        }
        processor.reset()
        spo2Estimator.reset()
        timerJob = viewModelScope.launch {
            var remaining = measurementDurationMs
            while (remaining > 0) {
                delay(200)
                remaining -= 200
                _uiState.update { it.copy(remainingMillis = remaining.coerceAtLeast(0)) }
            }
            stop()
        }
    }

    fun stop() {
        timerJob?.cancel()
        timerJob = null
        _uiState.update {
            it.copy(
                isMeasuring = false,
                torchEnabled = false,
                remainingMillis = 0L,
                guidanceMessage = null
            )
        }
        processor.reset()
        spo2Estimator.reset()
        motionFrameStreak = 0
        noFingerFrameStreak = 0
        lastRedValue = null
        achievedStabilityOnce = false
        stabilityStartMs = 0L
        resetCalibration()
        measurementSessionStartedMs = 0L
        measurementStartedMs = 0L
    }

    fun setPermissionGranted(granted: Boolean) {
        _uiState.update { it.copy(permissionGranted = granted) }
    }

    fun refreshReportWindow() {
        reportWindow.value = ReportWindow.current(zoneId)
    }

    private fun restartFromBeginning(message: String) {
        timerJob?.cancel()
        motionFrameStreak = 0
        noFingerFrameStreak = 0
        lastRedValue = null
        achievedStabilityOnce = false
        stabilityStartMs = 0L
        resetCalibration()
        measurementStartedMs = System.currentTimeMillis()
        processor.reset()
        spo2Estimator.reset()
        _uiState.update {
            it.copy(
                bpm = null,
                confidence = 0f,
                spo2 = null,
                spo2Confidence = 0f,
                torchEnabled = true,
                remainingMillis = measurementDurationMs,
                guidanceMessage = message
            )
        }
        timerJob = viewModelScope.launch {
            var remaining = measurementDurationMs
            while (remaining > 0) {
                delay(200)
                remaining -= 200
                _uiState.update { it.copy(remainingMillis = remaining.coerceAtLeast(0)) }
            }
            stop()
        }
    }

    private fun assessFrameQuality(r: Double, g: Double, b: Double): FrameIssue? {
        val fingerPresent = r > adaptiveMinRed && r > g * adaptiveRgRatio && r > b * adaptiveRbRatio
        val prev = lastRedValue
        lastRedValue = r
        if (!fingerPresent) {
            return FrameIssue.NO_FINGER
        }
        if (prev != null) {
            val relativeJump = abs(r - prev) / max(prev, 1.0)
            if (relativeJump > adaptiveMotionThreshold) {
                return FrameIssue.MOTION
            }
        }
        return null
    }

    private fun stopForFlashSafety() {
        timerJob?.cancel()
        timerJob = null
        _uiState.update {
            it.copy(
                isMeasuring = false,
                torchEnabled = false,
                remainingMillis = 0L,
                guidanceMessage = "Flash turned off to prevent overheating. Let the phone cool before the next reading."
            )
        }
        processor.reset()
        spo2Estimator.reset()
        motionFrameStreak = 0
        noFingerFrameStreak = 0
        lastRedValue = null
        achievedStabilityOnce = false
        stabilityStartMs = 0L
        resetCalibration()
        measurementSessionStartedMs = 0L
        measurementStartedMs = 0L
    }

    private fun updateCalibration(r: Double, g: Double, b: Double) {
        calibrationSamples += 1
        sumR += r
        sumRG += if (g > 1.0) r / g else 1.0
        sumRB += if (b > 1.0) r / b else 1.0

        val prev = lastRedValue
        if (prev != null) {
            val jump = abs(r - prev) / max(prev, 1.0)
            val delta = jump - jumpMean
            jumpMean += delta / calibrationSamples
            val delta2 = jump - jumpMean
            jumpM2 += delta * delta2
        }

        if (calibrationSamples >= 20) {
            val avgR = sumR / calibrationSamples
            val avgRg = sumRG / calibrationSamples
            val avgRb = sumRB / calibrationSamples
            val variance = if (calibrationSamples > 1) jumpM2 / (calibrationSamples - 1) else 0.0
            val std = sqrt(variance.coerceAtLeast(0.0))

            adaptiveMinRed = (avgR * 0.45).coerceIn(30.0, 90.0)
            adaptiveRgRatio = (avgRg * 0.87).coerceIn(1.01, 1.2)
            adaptiveRbRatio = (avgRb * 0.87).coerceIn(1.02, 1.25)
            adaptiveMotionThreshold = (jumpMean + 3.0 * std).coerceIn(0.12, 0.3)
        }
    }

    private fun resetCalibration() {
        calibrationSamples = 0
        sumR = 0.0
        sumRG = 0.0
        sumRB = 0.0
        jumpMean = 0.0
        jumpM2 = 0.0
        adaptiveMinRed = 45.0
        adaptiveRgRatio = 1.03
        adaptiveRbRatio = 1.05
        adaptiveMotionThreshold = 0.18
    }

    private fun BpmStatsRow.toSummary(): PeriodSummaryUi {
        return PeriodSummaryUi(
            minBpm = minBpm?.toInt(),
            maxBpm = maxBpm?.toInt(),
            avgBpm = avgBpm?.toInt(),
            readings = count
        )
    }

    private fun DailyBpmRow.toTrendPoint(): TrendPointUi {
        return TrendPointUi(
            label = bucketLabel.substringAfterLast('-'),
            minBpm = minBpm.toInt(),
            maxBpm = maxBpm.toInt(),
            avgBpm = avgBpm.toInt(),
            readings = count
        )
    }

    private fun WeeklyBpmRow.toTrendPoint(): TrendPointUi {
        return TrendPointUi(
            label = bucketLabel.substringAfter('W'),
            minBpm = minBpm.toInt(),
            maxBpm = maxBpm.toInt(),
            avgBpm = avgBpm.toInt(),
            readings = count
        )
    }
}
