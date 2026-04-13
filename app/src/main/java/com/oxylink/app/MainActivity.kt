package com.oxylink.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val vm: MeasurementViewModel by viewModels()

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            vm.setPermissionGranted(granted)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        val splashStartTime = SystemClock.uptimeMillis()
        splashScreen.setKeepOnScreenCondition {
            SystemClock.uptimeMillis() - splashStartTime < 900L
        }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PreciousApp(vm)
        }
        ensureCameraPermission()
    }

    private fun ensureCameraPermission() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            vm.setPermissionGranted(true)
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }
}

private enum class AppTab {
    MEASURE,
    DASHBOARD,
    REPORTS
}

private enum class ReportMode {
    WEEKLY,
    MONTHLY
}

@Composable
private fun PreciousApp(vm: MeasurementViewModel) {
    val state = vm.uiState.collectAsStateWithLifecycle().value
    val history = vm.history.collectAsStateWithLifecycle(initialValue = emptyList()).value
    val reports = vm.reports.collectAsStateWithLifecycle(initialValue = ReportsUiState()).value
    var tab by rememberSaveable { mutableIntStateOf(AppTab.MEASURE.ordinal) }

    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0B1020)) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(1f)) {
                when (AppTab.entries[tab]) {
                    AppTab.MEASURE -> MeasurementScreen(
                        state = state,
                        history = history,
                        analyzer = vm.cameraAnalyzer,
                        onToggleMeasurement = {
                            if (state.isMeasuring) vm.stop() else vm.start()
                        }
                    )

                    AppTab.DASHBOARD -> DashboardScreen(reports)
                    AppTab.REPORTS -> ReportsScreen(reports)
                }
            }

            NavigationBar(containerColor = Color(0xFF0F1529)) {
                NavigationBarItem(
                    selected = tab == AppTab.MEASURE.ordinal,
                    onClick = { tab = AppTab.MEASURE.ordinal },
                    icon = { Icon(Icons.Default.FavoriteBorder, contentDescription = "Measure") },
                    label = { Text("Measure") }
                )
                NavigationBarItem(
                    selected = tab == AppTab.DASHBOARD.ordinal,
                    onClick = { tab = AppTab.DASHBOARD.ordinal },
                    icon = { Icon(Icons.Default.FavoriteBorder, contentDescription = "Dashboard") },
                    label = { Text("Dashboard") }
                )
                NavigationBarItem(
                    selected = tab == AppTab.REPORTS.ordinal,
                    onClick = { tab = AppTab.REPORTS.ordinal },
                    icon = { Icon(Icons.Default.FavoriteBorder, contentDescription = "Reports") },
                    label = { Text("Reports") }
                )
            }
        }
    }
}

@Composable
private fun MeasurementScreen(
    state: UiState,
    history: List<com.oxylink.app.data.BpmSample>,
    analyzer: ImageAnalysis.Analyzer,
    onToggleMeasurement: () -> Unit
) {
    val context = LocalContext.current
    val vibrator = remember(context) { context.resolveVibrator() }

    LaunchedEffect(state.isMeasuring, state.bpm, state.confidence) {
        while (state.isMeasuring) {
            val bpm = state.bpm
            if (bpm != null && state.confidence >= 0.45f) {
                vibrateMildBeat(vibrator)
                val beatMs = (60_000f / bpm).toLong().coerceIn(420L, 1_250L)
                delay(beatMs)
            } else {
                delay(250L)
            }
        }
    }

    val quality = qualityForConfidence(state.confidence, state.isMeasuring)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Live Measurement",
            style = MaterialTheme.typography.headlineSmall,
            color = Color.White,
            fontWeight = FontWeight.SemiBold
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            MetricChip(label = "BPM", value = state.bpm?.toInt()?.toString() ?: "--")
            MetricChip(label = "SpO2", value = state.spo2?.toInt()?.toString()?.plus("%") ?: "--%")
            val secs = if (state.isMeasuring) "%.1f".format(state.remainingMillis / 1000.0) else "--"
            MetricChip(label = "Time", value = secs)
        }

        SignalQualityCard(
            label = quality.first,
            guidance = quality.second,
            accent = quality.third
        )

        state.guidanceMessage?.let { msg ->
            Text(
                text = msg,
                color = Color(0xFFFFC857),
                style = MaterialTheme.typography.bodySmall
            )
        }

        if (!state.permissionGranted) {
            Text(
                text = "Camera permission required. Grant access to measure using camera + flash.",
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
                analyzer = analyzer,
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

        Button(
            onClick = onToggleMeasurement,
            enabled = state.permissionGranted,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(text = if (state.isMeasuring) "Stop" else "Start measurement")
        }

        Text(
            text = "Latest readings",
            color = Color.White,
            style = MaterialTheme.typography.titleMedium
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            itemsIndexed(history) { _, item ->
                val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(item.timestamp))
                ReadingRow(
                    label = time,
                    value = "${item.bpm.toInt()} BPM | SpO2 ${item.spo2?.toInt() ?: 0}% | ${(item.confidence * 100).toInt()}%"
                )
            }
        }
    }
}

@Composable
private fun DashboardScreen(reports: ReportsUiState) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Health Dashboard",
            style = MaterialTheme.typography.headlineSmall,
            color = Color.White,
            fontWeight = FontWeight.SemiBold
        )

        SummaryCard("Today", reports.today, Color(0xFF57D6A5), 3)
        SummaryCard("This Week", reports.week, Color(0xFF5AB3FF), 8)
        SummaryCard("This Month", reports.month, Color(0xFFFFB86B), 20)

        Text(
            text = "Weekly trend (avg BPM)",
            style = MaterialTheme.typography.titleMedium,
            color = Color.White
        )
        TrendChart(reports.weeklyTrend)
    }
}

@Composable
private fun ReportsScreen(reports: ReportsUiState) {
    var mode by rememberSaveable { mutableIntStateOf(ReportMode.WEEKLY.ordinal) }
    val weeklyMode = mode == ReportMode.WEEKLY.ordinal
    val points = if (weeklyMode) reports.weeklyTrend else reports.monthlyTrend
    val summary = if (weeklyMode) reports.week else reports.month

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Reports",
            style = MaterialTheme.typography.headlineSmall,
            color = Color.White,
            fontWeight = FontWeight.SemiBold
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterChip(
                selected = weeklyMode,
                onClick = { mode = ReportMode.WEEKLY.ordinal },
                label = { Text("Weekly") }
            )
            FilterChip(
                selected = !weeklyMode,
                onClick = { mode = ReportMode.MONTHLY.ordinal },
                label = { Text("Monthly") }
            )
        }

        SummaryCard(
            title = if (weeklyMode) "Weekly High/Low" else "Monthly High/Low",
            summary = summary,
            accent = if (weeklyMode) Color(0xFF5AB3FF) else Color(0xFFFFB86B),
            minReadings = if (weeklyMode) 8 else 20
        )

        Text(
            text = if (weeklyMode) "Daily breakdown" else "Weekly breakdown",
            style = MaterialTheme.typography.titleMedium,
            color = Color.White
        )

        TrendChart(points)

        if (points.isEmpty()) {
            Text(
                text = "Not enough readings yet for this period.",
                color = Color(0xFFB0B8C6),
                style = MaterialTheme.typography.bodySmall
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                itemsIndexed(points) { _, point ->
                    ReadingRow(
                        label = point.label,
                        value = "Low ${point.minBpm} | Avg ${point.avgBpm} | High ${point.maxBpm} | n=${point.readings}"
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryCard(
    title: String,
    summary: PeriodSummaryUi,
    accent: Color,
    minReadings: Int
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF111A2C)),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(title, color = accent, style = MaterialTheme.typography.titleSmall)
            if (summary.readings >= minReadings) {
                ReadingRow("Low", "${summary.minBpm ?: "--"} BPM")
                ReadingRow("Average", "${summary.avgBpm ?: "--"} BPM")
                ReadingRow("High", "${summary.maxBpm ?: "--"} BPM")
                ReadingRow("Samples", "${summary.readings}")
            } else {
                Text(
                    text = "Need ${minReadings - summary.readings} more readings",
                    color = Color(0xFFB0B8C6),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun SignalQualityCard(label: String, guidance: String, accent: Color) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF111A2C)),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "Signal quality: $label",
                color = accent,
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                text = guidance,
                color = Color(0xFFCAD4E8),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

private fun qualityForConfidence(confidence: Float, isMeasuring: Boolean): Triple<String, String, Color> {
    if (!isMeasuring) {
        return Triple("Idle", "Start a measurement to evaluate signal quality.", Color(0xFF8AB4FF))
    }
    return when {
        confidence >= 0.75f -> Triple("Excellent", "Readings are stable and ready for reports.", Color(0xFF57D6A5))
        confidence >= 0.45f -> Triple("Fair", "Keep finger steady and fully cover lens for higher accuracy.", Color(0xFFFFC857))
        else -> Triple("Low", "Retake measurement. Warm finger, reduce movement, and keep flash unobstructed.", Color(0xFFFF7A7A))
    }
}

@Composable
private fun TrendChart(points: List<TrendPointUi>) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF111A2C)),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(170.dp)
    ) {
        if (points.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(text = "No trend data", color = Color(0xFF8A96AC))
            }
        } else {
            val maxAvg = (points.maxOfOrNull { it.avgBpm } ?: 120).coerceAtLeast(1)
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 14.dp)
            ) {
                val barGap = 10f
                val availableWidth = size.width - barGap * (points.size + 1)
                val barWidth = (availableWidth / points.size).coerceAtLeast(8f)

                points.forEachIndexed { index, point ->
                    val x = barGap + index * (barWidth + barGap)
                    val normalized = point.avgBpm / maxAvg.toFloat()
                    val barHeight = normalized * (size.height - 30f)
                    drawRoundRect(
                        color = Color(0xFF5AB3FF),
                        topLeft = Offset(x, size.height - barHeight),
                        size = Size(barWidth, barHeight),
                        cornerRadius = CornerRadius(10f, 10f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ReadingRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF121A2B), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = Color(0xFFB0B8C6), style = MaterialTheme.typography.bodySmall)
        Spacer(modifier = Modifier.size(8.dp))
        Text(text = value, color = Color.White, style = MaterialTheme.typography.bodySmall)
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
    val lifecycleOwner = LocalLifecycleOwner.current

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

private fun Context.resolveVibrator(): Vibrator? {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val manager = getSystemService(VibratorManager::class.java)
        manager?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }
}

private fun vibrateMildBeat(vibrator: Vibrator?) {
    if (vibrator == null || !vibrator.hasVibrator()) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        vibrator.vibrate(VibrationEffect.createOneShot(16L, 28))
    } else {
        @Suppress("DEPRECATION")
        vibrator.vibrate(16L)
    }
}
