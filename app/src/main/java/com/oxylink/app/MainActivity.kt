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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.EaseOutQuart
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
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

private val bgTop = Color(0xFF040812)
private val bgBottom = Color(0xFF0C1733)
private val panelBase = Color(0xFF0D162A)
private val panelLine = Color(0xFF2BE3FF)
private val panelSoftLine = Color(0x4449D0FF)
private val textMuted = Color(0xFF9EB3D2)
private val accentMint = Color(0xFF34E5B2)
private val accentBlue = Color(0xFF39B8FF)
private val accentRose = Color(0xFFFF4E8A)

private data class AppTabItem(
    val tab: AppTab,
    val title: String,
    val icon: ImageVector
)

private val appTabs = listOf(
    AppTabItem(AppTab.MEASURE, "Scan", Icons.Default.FavoriteBorder),
    AppTabItem(AppTab.DASHBOARD, "Pulse Grid", Icons.Default.FavoriteBorder),
    AppTabItem(AppTab.REPORTS, "Intel", Icons.Default.FavoriteBorder)
)

@Composable
private fun PreciousApp(vm: MeasurementViewModel) {
    val state = vm.uiState.collectAsStateWithLifecycle().value
    val history = vm.history.collectAsStateWithLifecycle(initialValue = emptyList()).value
    val reports = vm.reports.collectAsStateWithLifecycle(initialValue = ReportsUiState()).value
    var tab by rememberSaveable { mutableIntStateOf(AppTab.MEASURE.ordinal) }

    Surface(modifier = Modifier.fillMaxSize(), color = bgTop) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    brush = Brush.verticalGradient(
                        colors = listOf(bgTop, bgBottom)
                    )
                )
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    color = Color(0x223BC7FF),
                    radius = size.minDimension * 0.46f,
                    center = Offset(size.width * 0.12f, size.height * 0.06f)
                )
                drawCircle(
                    color = Color(0x2226FFC3),
                    radius = size.minDimension * 0.52f,
                    center = Offset(size.width * 0.92f, size.height * 0.22f)
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Text(
                    text = "OXylink // Vitals Studio",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color(0xFFCBF4FF),
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 10.dp)
                )

                FuturisticTabBar(
                    selectedTab = AppTab.entries[tab],
                    onSelect = { tab = it.ordinal }
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = 12.dp)
                ) {
                    val currentTab = AppTab.entries[tab]
                    AnimatedContent(
                        targetState = currentTab,
                        transitionSpec = {
                            val direction = if (targetState.ordinal > initialState.ordinal) 1 else -1
                            (slideInHorizontally(
                                initialOffsetX = { it * direction },
                                animationSpec = tween(320, easing = FastOutSlowInEasing)
                            ) + fadeIn(tween(220, 80))) togetherWith
                            (slideOutHorizontally(
                                targetOffsetX = { -it * direction },
                                animationSpec = tween(280, easing = EaseOutQuart)
                            ) + fadeOut(tween(180)))
                        },
                        label = "TabContent"
                    ) { activeTab ->
                        when (activeTab) {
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
                }
            }
        }
    }
}

@Composable
private fun FuturisticTabBar(
    selectedTab: AppTab,
    onSelect: (AppTab) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = CutCornerShape(14.dp),
        border = BorderStroke(1.dp, panelSoftLine),
        colors = CardDefaults.cardColors(containerColor = panelBase.copy(alpha = 0.90f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            appTabs.forEach { item ->
                val selected = item.tab == selectedTab
                val tint = if (selected) Color(0xFF02111C) else textMuted
                val chipContainer = if (selected) Color(0xFFD9F4FF) else Color(0x1AFFFFFF)
                FilterChip(
                    selected = selected,
                    onClick = { onSelect(item.tab) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = chipContainer,
                        containerColor = chipContainer
                    ),
                    label = {
                        Text(
                            text = item.title,
                            color = tint,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.title,
                            tint = tint
                        )
                    }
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
            .padding(horizontal = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Live Bio Scan",
            style = MaterialTheme.typography.headlineSmall,
            color = Color(0xFFCBF4FF),
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold
        )

        SessionStateBanner(
            isMeasuring = state.isMeasuring,
            confidence = state.confidence,
            remainingMillis = state.remainingMillis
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

        SignalQualityCard(label = quality.first, guidance = quality.second, accent = quality.third)

        state.guidanceMessage?.let { msg ->
            Text(
                text = msg,
                color = Color(0xFFFFC857),
                style = MaterialTheme.typography.bodySmall
            )
        }

        if (!state.permissionGranted) {
            Text(
                text = "Camera permission required. Grant access to measure using camera.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFFF8A80)
            )
        }

        Text(
            text = "Safety: the flash auto-stops after about 20 seconds to avoid overheating.",
            color = textMuted,
            style = MaterialTheme.typography.bodySmall
        )

        ScanOrb(
            modifier = Modifier.align(Alignment.CenterHorizontally),
            isMeasuring = state.isMeasuring,
            torchEnabled = state.torchEnabled,
            bpmText = "${state.bpm?.toInt() ?: "--"} BPM",
            analyzer = analyzer
        )

        NeonActionButton(
            text = if (state.isMeasuring) "Stop Measurement" else "Start Measurement",
            enabled = state.permissionGranted,
            onClick = onToggleMeasurement
        )

        Text(
            text = "Latest readings",
            color = Color(0xFFCBF4FF),
            fontFamily = FontFamily.Monospace,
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
            .padding(horizontal = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Pulse Grid",
            style = MaterialTheme.typography.headlineSmall,
            color = Color(0xFFCBF4FF),
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold
        )

        VitalsHeroCard(summary = reports.today)

        SummaryCard("Today", reports.today, accentMint, 3)
        SummaryCard("This Week", reports.week, accentBlue, 8)
        SummaryCard("This Month", reports.month, Color(0xFFFFB86B), 20)

        Text(
            text = "Weekly trend (avg BPM)",
            style = MaterialTheme.typography.titleMedium,
            color = Color(0xFFE1F4FF)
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
            .padding(horizontal = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Analytics Intel",
            style = MaterialTheme.typography.headlineSmall,
            color = Color(0xFFCBF4FF),
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold
        )

        AiDoctorCard()
        LockedAdviceCard()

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
                color = textMuted,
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
private fun SessionStateBanner(
    isMeasuring: Boolean,
    confidence: Float,
    remainingMillis: Long
) {
    val phase = when {
        !isMeasuring -> "Standby"
        confidence >= 0.7f -> "Locked Signal"
        confidence >= 0.4f -> "Acquiring"
        else -> "Calibrating"
    }
    val phaseColor = when {
        !isMeasuring -> textMuted
        confidence >= 0.7f -> accentMint
        confidence >= 0.4f -> Color(0xFFFFCF66)
        else -> accentBlue
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = CutCornerShape(12.dp),
        border = BorderStroke(1.dp, panelSoftLine),
        colors = CardDefaults.cardColors(containerColor = panelBase.copy(alpha = 0.82f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = phase,
                color = phaseColor,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = if (isMeasuring) "${(remainingMillis / 1000f).coerceAtLeast(0f).toInt()}s left" else "Ready",
                color = textMuted,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun NeonActionButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val buttonBrush = if (enabled) {
        Brush.horizontalGradient(listOf(Color(0xFF6F7CFF), Color(0xFF5A4ED9), Color(0xFF7A45C8)))
    } else {
        Brush.horizontalGradient(listOf(Color(0xFF2A3451), Color(0xFF2A3451)))
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(buttonBrush)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (enabled) Color(0xFFF2F7FF) else Color(0xFF7D8AA8),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun VitalsHeroCard(summary: PeriodSummaryUi) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = CutCornerShape(20.dp),
        border = BorderStroke(1.dp, Color(0x4468C8FF)),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF16264A), Color(0xFF151B3D), Color(0xFF0F1C38))
                    )
                )
                .padding(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Session Snapshot",
                    color = Color(0xFFE8F4FF),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    ReadingRow("Average", "${summary.avgBpm ?: "--"} BPM")
                    ReadingRow("Range", "${summary.minBpm ?: "--"}-${summary.maxBpm ?: "--"}")
                }
            }
        }
    }
}

@Composable
private fun AiDoctorCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = CutCornerShape(18.dp),
        border = BorderStroke(1.dp, Color(0x4F6F7CFF)),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF0B1B4A), Color(0xFF242985), Color(0xFF552AA4))
                    )
                )
                .padding(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Need interpretation? Ask AI doctor now",
                    color = Color(0xFFE9F2FF),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                NeonActionButton(text = "Ask AI Doctor", enabled = true, onClick = {})
            }
        }
    }
}

@Composable
private fun LockedAdviceCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = CutCornerShape(16.dp),
        border = BorderStroke(1.dp, panelSoftLine),
        colors = CardDefaults.cardColors(containerColor = panelBase.copy(alpha = 0.9f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Exclusive Advice",
                color = Color(0xFFE4F2FF),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Unlock deeper insights once enough high-quality readings are collected.",
                color = textMuted,
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                text = "LOCKED",
                color = accentRose,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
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
        colors = CardDefaults.cardColors(containerColor = panelBase.copy(alpha = 0.86f)),
        shape = CutCornerShape(16.dp),
        border = BorderStroke(1.dp, panelSoftLine),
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
                    color = textMuted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun SignalQualityCard(label: String, guidance: String, accent: Color) {
    Card(
        colors = CardDefaults.cardColors(containerColor = panelBase.copy(alpha = 0.86f)),
        shape = CutCornerShape(12.dp),
        border = BorderStroke(1.dp, panelSoftLine),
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
                color = textMuted,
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
        colors = CardDefaults.cardColors(containerColor = panelBase.copy(alpha = 0.86f)),
        shape = CutCornerShape(16.dp),
        border = BorderStroke(1.dp, panelSoftLine),
        modifier = Modifier
            .fillMaxWidth()
            .height(170.dp)
    ) {
        if (points.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(text = "No trend data", color = textMuted)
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
                        color = Color(0xFF5FE2FF),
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
            .background(Color(0xE0142038), CutCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = textMuted, style = MaterialTheme.typography.bodySmall)
        Spacer(modifier = Modifier.size(8.dp))
        Text(text = value, color = Color(0xFFE6F6FF), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun MetricChip(label: String, value: String) {
    Card(
        shape = CutCornerShape(12.dp),
        border = BorderStroke(1.dp, panelSoftLine),
        colors = CardDefaults.cardColors(containerColor = panelBase.copy(alpha = 0.88f))
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = Color(0xFFCCF5FF),
                fontFamily = FontFamily.Monospace
            )
            Text(text = label, style = MaterialTheme.typography.bodySmall, color = textMuted)
        }
    }
}

@Composable
private fun ScanOrb(
    modifier: Modifier = Modifier,
    isMeasuring: Boolean,
    torchEnabled: Boolean,
    bpmText: String,
    analyzer: ImageAnalysis.Analyzer
) {
    val infinite = rememberInfiniteTransition(label = "orb")

    // pulsing outer ring scale
    val pulseScale by infinite.animateFloat(
        initialValue = 1f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    // pulsing outer ring alpha
    val pulseAlpha by infinite.animateFloat(
        initialValue = 0.55f,
        targetValue = 0.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    // second, slower ring
    val pulseScale2 by infinite.animateFloat(
        initialValue = 1.05f,
        targetValue = 1.28f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse2"
    )
    val pulseAlpha2 by infinite.animateFloat(
        initialValue = 0.30f,
        targetValue = 0.03f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha2"
    )

    // rotating sweep angle
    val sweepAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sweep"
    )

    val showMotion = isMeasuring

    Box(
        modifier = modifier
            .size(220.dp),
        contentAlignment = Alignment.Center
    ) {
        // animated outer glow rings (only while measuring)
        if (showMotion) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val radius = size.minDimension / 2f
                drawCircle(
                    color = panelLine.copy(alpha = pulseAlpha),
                    radius = radius * pulseScale,
                    style = Stroke(width = 3.5f)
                )
                drawCircle(
                    color = Color(0xFF26FFC3).copy(alpha = pulseAlpha2),
                    radius = radius * pulseScale2,
                    style = Stroke(width = 2f)
                )
            }
        }

        // main orb with camera inside
        Box(
            modifier = Modifier
                .size(220.dp)
                .clip(CircleShape)
                .background(Color(0xFF0B1224)),
            contentAlignment = Alignment.Center
        ) {
            CameraPreview(
                analyzer = analyzer,
                enabled = torchEnabled,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
            )

            // static border
            Canvas(modifier = Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                drawCircle(color = panelLine, radius = r, style = Stroke(width = 4f))
            }

            // rotating sweep when measuring
            if (showMotion) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val r = size.minDimension / 2f
                    rotate(sweepAngle) {
                        drawArc(
                            brush = Brush.sweepGradient(
                                0f to Color.Transparent,
                                0.25f to Color(0x4426FFC3),
                                0.5f to Color(0xFF2BE3FF),
                                1f to Color.Transparent
                            ),
                            startAngle = -90f,
                            sweepAngle = 160f,
                            useCenter = false,
                            style = Stroke(width = 3f)
                        )
                        // leading dot
                        drawCircle(
                            color = Color(0xFF99FBFF),
                            radius = 5f,
                            center = Offset(center.x, center.y - r + 2f)
                        )
                    }
                }
            }

            // BPM overlay
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.background(Color(0x99040C1A), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = if (isMeasuring) "Scanning..." else "Ready",
                    color = Color(0xFFD7EEFF),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = bpmText,
                    color = Color(0xFFCBF4FF),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.headlineSmall
                )
            }
        }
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
