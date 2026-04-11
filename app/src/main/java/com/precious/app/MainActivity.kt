package com.precious.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    private val viewModel: MeasurementViewModel by viewModels()

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            viewModel.setPermissionGranted(granted)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { PreciousApp(viewModel) }
        ensureCameraPermission()
    }

    private fun ensureCameraPermission() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            viewModel.setPermissionGranted(true)
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }
}

@Composable
fun PreciousApp(vm: MeasurementViewModel = viewModel()) {
    MaterialTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color(0xFF0B0F1A) // dark background for clarity
        ) {
            MeasurementScreen(vm = vm)
        }
    }
}

@Composable
fun MeasurementScreen(vm: MeasurementViewModel) {
    val state by vm.uiState.collectAsState()
    val history by vm.history.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(text = "Precious", style = MaterialTheme.typography.headlineMedium, color = Color.White)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            MetricChip(label = "BPM", value = state.bpm?.toInt()?.toString() ?: "--")
            MetricChip(label = "SpO₂", value = state.spo2?.toInt()?.toString() ?: "--%")
            val secs = if (state.isMeasuring) "%.1f".format(state.remainingMillis / 1000.0) else "--"
            MetricChip(label = "Timer", value = "${secs}s")
        }

        if (!state.permissionGranted) {
            Text(
                text = "Camera permission required. Grant to measure using camera + flash.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFFF8A80)
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .size(220.dp)
                .clip(CircleShape)
                .background(Color(0xFF121A2B))
                .drawBehind {
                    drawCircle(
                        color = Color(0xFF4FD1FF),
                        style = Stroke(width = 4f)
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            CameraPreview(
                analyzer = vm.cameraAnalyzer,
                enabled = state.isMeasuring,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (state.isMeasuring) "Measuring..." else "Ready",
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "${state.bpm?.toInt() ?: "--"} BPM",
                    color = Color.White,
                    style = MaterialTheme.typography.headlineSmall
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 8.dp)
        ) {
            itemsIndexed(history) { _, item ->
                val time = java.text.SimpleDateFormat("HH:mm:ss").format(java.util.Date(item.timestamp))
                Text(
                    text = "${item.bpm.toInt()} BPM - ${(item.confidence * 100).toInt()}% - SpO₂ ${(item.spo2?.toInt() ?: 0)}% - $time",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        Button(
            onClick = {
                if (state.isMeasuring) vm.stop() else vm.start()
            },
            enabled = state.permissionGranted
        ) {
            Text(text = if (state.isMeasuring) "Stop" else "Start measurement")
        }
    }
}

@Composable
private fun MetricChip(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = value, style = MaterialTheme.typography.titleLarge, color = Color.White)
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = Color(0xFFB0B8C6))
    }
}

@Composable
private fun CameraPreview(
    analyzer: ImageAnalysis.Analyzer,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val preview = PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
            val controller = LifecycleCameraController(ctx).apply {
                cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
                setEnabledUseCases(CameraController.IMAGE_CAPTURE or CameraController.IMAGE_ANALYSIS)
                imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
                setImageAnalysisAnalyzer(ContextCompat.getMainExecutor(ctx), analyzer)
            }
            preview.controller = controller
            controller.bindToLifecycle(lifecycleOwner)
            preview
        },
        update = { view ->
            val controller = view.controller as LifecycleCameraController
            controller.enableTorch(enabled)
            controller.setImageAnalysisAnalyzer(ContextCompat.getMainExecutor(context), analyzer)
        }
    )
}
