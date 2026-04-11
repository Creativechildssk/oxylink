package com.precious.app

import android.app.Application
import androidx.camera.core.ImageAnalysis
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.precious.app.data.AppDatabase
import com.precious.app.data.BpmSample
import com.precious.app.processing.SignalProcessor
import com.precious.app.processing.SpO2Estimator
import com.precious.app.processing.FrameAverages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

data class UiState(
    val bpm: Float? = null,
    val confidence: Float = 0f,
    val spo2: Float? = null,
    val spo2Confidence: Float = 0f,
    val isMeasuring: Boolean = false,
    val permissionGranted: Boolean = false,
    val remainingMillis: Long = 0L
)

class MeasurementViewModel(application: Application) : AndroidViewModel(application) {
    private val processor = SignalProcessor()
    private val spo2Estimator = SpO2Estimator()
    private val db by lazy {
        Room.databaseBuilder(application, AppDatabase::class.java, "precious.db")
            .fallbackToDestructiveMigration()
            .build()
    }
    private val dao by lazy { db.bpmDao() }
    private var timerJob: Job? = null
    private val measurementDurationMs = 15_000L

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState
    val history = dao.latest(20).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val cameraAnalyzer: ImageAnalysis.Analyzer = ImageAnalysis.Analyzer { image ->
        if (!_uiState.value.isMeasuring) {
            image.close()
            return@Analyzer
        }

        val ts = System.currentTimeMillis()
        val rgb = FrameAverages.rgbMean(image)
        val redResult = rgb?.let { processor.consumeValues(it.r, ts) }
        val spo2Result = rgb?.let { spo2Estimator.consume(it, ts) }
        image.close()

        redResult?.let { (bpm, confidence) ->
            _uiState.update { it.copy(bpm = bpm, confidence = confidence) }
            viewModelScope.launch(Dispatchers.IO) {
                dao.insert(BpmSample(bpm = bpm, confidence = confidence, timestamp = ts))
            }
        }
        spo2Result?.let { (spo2, conf) ->
            _uiState.update { it.copy(spo2 = spo2, spo2Confidence = conf) }
        }
    }

    fun start() {
        timerJob?.cancel()
        _uiState.update {
            it.copy(
                isMeasuring = true,
                remainingMillis = measurementDurationMs,
                bpm = null,
                confidence = 0f,
                spo2 = null,
                spo2Confidence = 0f
            )
        }
        processor.reset()
        timerJob = viewModelScope.launch {
            var remaining = measurementDurationMs
            while (remaining > 0) {
                delay(200)
                remaining -= 200
                _uiState.update { it.copy(remainingMillis = remaining.coerceAtLeast(0)) }
            }
            // auto-stop when timer hits zero
            stop()
        }
    }

    fun stop() {
        timerJob?.cancel()
        timerJob = null
        _uiState.update { it.copy(isMeasuring = false, remainingMillis = 0L) }
        processor.reset()
        spo2Estimator.reset()
    }

    fun setPermissionGranted(granted: Boolean) {
        _uiState.update { it.copy(permissionGranted = granted) }
    }
}
