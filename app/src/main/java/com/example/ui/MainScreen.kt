package com.example.ui

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.CandlestickChart
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.analysis.AnalysisStatus
import com.example.analysis.ChartAnalysisResult
import com.example.analysis.MarketBias
import com.example.analysis.SignalDirection
import com.example.analysis.TimeframeBias
import com.example.analysis.TimeframeBiasStore
import com.example.state.AppConstants
import com.example.state.MonitorStatus
import com.example.state.OverlayTelemetry
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmberText
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CrimsonText
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldOk
import com.example.ui.theme.GoldPrimary
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SignalCyan
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun MainScreen(
    telemetry: OverlayTelemetry,
    checks: DeviceChecks,
    onRequestOverlayPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onStartMonitoring: () -> Unit,
    onOpenMt5: () -> Unit,
    onStopMonitoring: () -> Unit,
    onToggleVisibility: () -> Unit,
    onTogglePause: () -> Unit,
    onAlphaChanged: (Float) -> Unit,
    onDismissBanner: () -> Unit
) {
    val scrollState = rememberScrollState()
    val bannerMessage = telemetry.errorMessage ?: checks.transientMessage

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF15191F),
                        ObsidianBg,
                        ObsidianBg
                    )
                )
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(240.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            GoldPrimary.copy(alpha = 0.14f),
                            Color.Transparent
                        ),
                        radius = 650f
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 620.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                HeaderSection(telemetry = telemetry)

                AnimatedVisibility(
                    visible = telemetry.isBlackFrame,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    BlackFrameWarningBanner(consecutiveCount = telemetry.consecutiveBlackFrames)
                }

                AnimatedVisibility(
                    visible = bannerMessage != null,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    bannerMessage?.let { msg ->
                        ErrorMessageBanner(message = msg, onDismiss = onDismissBanner)
                    }
                }

                SessionControlsCard(
                    telemetry = telemetry,
                    onStartMonitoring = onStartMonitoring,
                    onOpenMt5 = onOpenMt5,
                    onStopMonitoring = onStopMonitoring,
                    onToggleVisibility = onToggleVisibility,
                    onTogglePause = onTogglePause
                )

                SignalSummaryCard(analysis = telemetry.analysis, isChartMoving = telemetry.isChartMoving)

                SavedBiasMemoryCard(savedBiases = telemetry.savedBiases)

                TelemetryCard(telemetry = telemetry)

                OverlayAppearanceCard(
                    alpha = telemetry.overlayAlpha,
                    onAlphaChanged = onAlphaChanged
                )

                PermissionsCard(
                    checks = checks,
                    onRequestOverlayPermission = onRequestOverlayPermission,
                    onRequestNotificationPermission = onRequestNotificationPermission,
                    onOpenMt5 = onOpenMt5
                )

                PhaseScopeCard()

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun HeaderSection(telemetry: OverlayTelemetry) {
    val infiniteTransition = rememberInfiniteTransition(label = "status_pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    val (statusLabelRes, statusColor, statusBg) = when {
        telemetry.isBlackFrame -> Triple(R.string.warning_black_frame_title, CrimsonError, CrimsonContainer)
        telemetry.status == MonitorStatus.RUNNING -> Triple(R.string.status_running, EmeraldOk, EmeraldContainer)
        telemetry.status == MonitorStatus.PAUSED -> Triple(R.string.status_paused, AmberWarn, AmberContainer)
        telemetry.status == MonitorStatus.STARTING -> Triple(R.string.status_starting, SignalCyan, MaterialTheme.colorScheme.secondaryContainer)
        telemetry.status == MonitorStatus.ERROR -> Triple(R.string.status_error, CrimsonError, CrimsonContainer)
        else -> Triple(R.string.status_idle, TextSecondary, MaterialTheme.colorScheme.surfaceVariant)
    }

    val statusCd = stringResource(R.string.cd_status_indicator)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_launcher_art_1797884651695),
                contentDescription = stringResource(R.string.cd_app_emblem),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .border(1.dp, GoldPrimary.copy(alpha = 0.65f), RoundedCornerShape(13.dp))
            )

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        border = BorderStroke(1.dp, GoldPrimary.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.phase_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.subtitle_phase_2),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Surface(
            color = statusBg,
            border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f)),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("status_banner")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val dotAlpha = if (telemetry.status == MonitorStatus.RUNNING || telemetry.isBlackFrame) {
                    pulseAlpha
                } else {
                    1f
                }
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .alpha(dotAlpha)
                        .background(statusColor, CircleShape)
                        .semantics { contentDescription = statusCd }
                )
                Text(
                    text = stringResource(statusLabelRes),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (telemetry.status == MonitorStatus.IDLE) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        statusColor
                    },
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = stringResource(R.string.mt5_package),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SignalSummaryCard(
    analysis: ChartAnalysisResult,
    isChartMoving: Boolean
) {
    val sig = analysis.signal
    val (sigColor, sigBg) = when (sig.direction) {
        SignalDirection.BUY -> EmeraldOk to EmeraldContainer
        SignalDirection.SELL -> CrimsonError to CrimsonContainer
        SignalDirection.WAIT -> GoldPrimary to MaterialTheme.colorScheme.surfaceVariant
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("signal_summary_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                SectionHeader(
                    title = stringResource(R.string.section_signal),
                    icon = Icons.Outlined.CandlestickChart
                )
                val symTf = listOfNotNull(analysis.symbol, analysis.timeframe).joinToString(" · ")
                if (symTf.isNotEmpty()) {
                    Text(
                        text = symTf,
                        style = MaterialTheme.typography.labelMedium,
                        color = SignalCyan
                    )
                }
            }

            if (analysis.status == AnalysisStatus.CANNOT_READ) {
                Surface(
                    color = CrimsonContainer,
                    border = BorderStroke(1.dp, CrimsonError.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = stringResource(R.string.cd_warning_icon),
                            tint = CrimsonError,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = analysis.message ?: stringResource(R.string.cannot_read_chart),
                            style = MaterialTheme.typography.labelMedium,
                            color = CrimsonText
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = sigBg,
                    border = BorderStroke(1.dp, sigColor.copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = if (isChartMoving) "READING" else sig.direction.name,
                        fontFamily = MonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = sigColor,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${stringResource(R.string.metric_checklist)}: ${sig.checklistScore}/${sig.checklistMax}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = sig.reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (sig.direction != SignalDirection.WAIT && sig.entryPrice != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    MiniStat(stringResource(R.string.metric_entry), fmtPrice(sig.entryPrice))
                    MiniStat(stringResource(R.string.metric_sl), fmtPrice(sig.stopLoss))
                    MiniStat(
                        stringResource(R.string.metric_rr),
                        sig.riskRewardTp1?.let { String.format(Locale.US, "1:%.1f", it) } ?: "—"
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    MiniStat(stringResource(R.string.metric_tp1), fmtPrice(sig.tp1))
                    MiniStat(stringResource(R.string.metric_tp2), fmtPrice(sig.tp2))
                    MiniStat(stringResource(R.string.metric_tp3), fmtPrice(sig.tp3))
                }
            }

            if (sig.checklist.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    sig.checklist.forEach { item ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (item.passed) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = if (item.passed) EmeraldOk else TextMuted,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = item.label,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (item.passed) MaterialTheme.colorScheme.onSurface else TextMuted
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedBiasMemoryCard(savedBiases: List<TimeframeBias>) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SectionHeader(
                title = stringResource(R.string.section_bias_memory),
                icon = Icons.Filled.Schedule
            )

            if (savedBiases.isEmpty()) {
                Text(
                    text = stringResource(R.string.bias_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted
                )
            } else {
                savedBiases.forEach { item ->
                    val biasColor = when (item.bias) {
                        MarketBias.BULLISH -> EmeraldOk
                        MarketBias.BEARISH -> CrimsonError
                        MarketBias.NEUTRAL -> TextSecondary
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "${item.symbol} ${item.timeframe}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = item.bias.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = biasColor
                            )
                        }
                        Text(
                            text = TimeframeBiasStore.formatAge(item.updatedAtMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BlackFrameWarningBanner(consecutiveCount: Int) {
    Surface(
        color = CrimsonContainer,
        border = BorderStroke(1.5.dp, CrimsonError),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("black_frame_warning_banner")
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = stringResource(R.string.cd_warning_icon),
                tint = CrimsonError,
                modifier = Modifier.size(22.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "${stringResource(R.string.warning_black_frame_title)} ($consecutiveCount×)",
                    style = MaterialTheme.typography.labelMedium,
                    color = CrimsonText
                )
                Text(
                    text = stringResource(R.string.warning_black_frame_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = CrimsonText.copy(alpha = 0.88f)
                )
            }
        }
    }
}

@Composable
private fun ErrorMessageBanner(message: String, onDismiss: () -> Unit) {
    Surface(
        color = AmberContainer,
        border = BorderStroke(1.dp, AmberWarn.copy(alpha = 0.6f)),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("error_message_banner")
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                tint = AmberWarn,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = AmberText,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Dismiss message",
                    tint = AmberText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun SessionControlsCard(
    telemetry: OverlayTelemetry,
    onStartMonitoring: () -> Unit,
    onOpenMt5: () -> Unit,
    onStopMonitoring: () -> Unit,
    onToggleVisibility: () -> Unit,
    onTogglePause: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SectionHeader(
                title = stringResource(R.string.section_controls),
                icon = Icons.Filled.Layers
            )

            Button(
                onClick = onStartMonitoring,
                enabled = !telemetry.isServiceActive,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    disabledContentColor = TextMuted
                ),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(vertical = 14.dp, horizontal = 18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("start_monitoring_button")
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.btn_start_monitoring), style = MaterialTheme.typography.labelLarge)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenMt5,
                    border = BorderStroke(1.dp, SignalCyan.copy(alpha = 0.55f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = SignalCyan),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("open_mt5_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.btn_open_mt5), style = MaterialTheme.typography.labelLarge)
                }

                Button(
                    onClick = onStopMonitoring,
                    enabled = telemetry.isServiceActive,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CrimsonContainer,
                        contentColor = CrimsonText,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        disabledContentColor = TextMuted
                    ),
                    border = BorderStroke(
                        1.dp,
                        if (telemetry.isServiceActive) CrimsonError.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outline
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("stop_monitoring_button")
                ) {
                    Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.btn_stop_monitoring), style = MaterialTheme.typography.labelLarge)
                }
            }

            AnimatedVisibility(visible = telemetry.isServiceActive) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onToggleVisibility,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("toggle_visibility_button")
                    ) {
                        Icon(
                            imageVector = if (telemetry.isOverlayVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            stringResource(if (telemetry.isOverlayVisible) R.string.btn_hide else R.string.btn_show),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }

                    OutlinedButton(
                        onClick = onTogglePause,
                        border = BorderStroke(1.dp, GoldPrimary.copy(alpha = 0.55f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = GoldPrimary),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("toggle_pause_button")
                    ) {
                        val isPaused = telemetry.status == MonitorStatus.PAUSED
                        Icon(
                            imageVector = if (isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            stringResource(if (isPaused) R.string.btn_resume else R.string.btn_pause),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryCard(telemetry: OverlayTelemetry) {
    val analysis = telemetry.analysis
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("telemetry_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SectionHeader(
                title = stringResource(R.string.section_telemetry),
                icon = Icons.Outlined.Layers
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = stringResource(R.string.metric_candles_read),
                    value = analysis.candleCount.toString(),
                    accent = if (analysis.candleCount >= 30) EmeraldOk else GoldPrimary,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = stringResource(R.string.metric_price_fit),
                    value = analysis.priceAxisFit?.let { String.format(Locale.US, "%.4f", it.rSquared) } ?: "—",
                    accent = if (analysis.priceAxisFit?.isReliable == true) SignalCyan else TextSecondary,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = stringResource(R.string.metric_zones),
                    value = "${analysis.activeFvgs.size} / ${analysis.activeOrderBlocks.size}",
                    accent = GoldPrimary,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = stringResource(R.string.metric_frame_size),
                    value = telemetry.formattedFrameSize,
                    accent = SignalCyan,
                    modifier = Modifier.weight(1f)
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MiniStat(stringResource(R.string.metric_frame_count), telemetry.frameCount.toString())
                MiniStat(stringResource(R.string.metric_change_count), telemetry.changeCount.toString())
                MiniStat(stringResource(R.string.metric_resizes), telemetry.resizeCount.toString())
                MiniStat(
                    stringResource(R.string.metric_alpha),
                    "${(telemetry.overlayAlpha * 100).roundToInt()}%"
                )
            }
        }
    }
}

@Composable
private fun MetricTile(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.85f)),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = label.uppercase(Locale.US),
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                fontFamily = MonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MiniStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Spacer(modifier = Modifier.height(2.dp))
        Text(text = value, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun OverlayAppearanceCard(alpha: Float, onAlphaChanged: (Float) -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                SectionHeader(title = stringResource(R.string.section_overlay), icon = Icons.Filled.Tune)
                Text(
                    text = String.format(Locale.US, "%.2f (%d%%)", alpha, (alpha * 100).roundToInt()),
                    style = MaterialTheme.typography.labelMedium,
                    color = GoldPrimary
                )
            }
            Text(stringResource(R.string.alpha_label), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            val sliderDesc = stringResource(R.string.cd_alpha_slider)
            Slider(
                value = alpha,
                onValueChange = onAlphaChanged,
                valueRange = AppConstants.MIN_OVERLAY_ALPHA..AppConstants.MAX_OVERLAY_ALPHA,
                colors = SliderDefaults.colors(
                    thumbColor = GoldPrimary,
                    activeTrackColor = GoldPrimary,
                    inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("alpha_slider")
                    .semantics { contentDescription = sliderDesc }
            )
            Text(stringResource(R.string.alpha_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PermissionsCard(
    checks: DeviceChecks,
    onRequestOverlayPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenMt5: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SectionHeader(title = stringResource(R.string.section_permissions), icon = Icons.Filled.Security)

            CheckItemRow(
                icon = if (checks.hasOverlayPermission) Icons.Filled.CheckCircle else Icons.Outlined.Layers,
                iconTint = if (checks.hasOverlayPermission) EmeraldOk else AmberWarn,
                title = stringResource(R.string.perm_overlay_title),
                subtitle = stringResource(R.string.perm_overlay_desc),
                badgeText = stringResource(if (checks.hasOverlayPermission) R.string.perm_overlay_granted else R.string.perm_overlay_missing),
                badgeColor = if (checks.hasOverlayPermission) EmeraldOk else AmberWarn,
                actionLabel = if (!checks.hasOverlayPermission) stringResource(R.string.perm_overlay_grant) else null,
                actionTag = "grant_overlay_button",
                onAction = onRequestOverlayPermission
            )

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                CheckItemRow(
                    icon = if (checks.hasNotificationPermission) Icons.Filled.CheckCircle else Icons.Outlined.Notifications,
                    iconTint = if (checks.hasNotificationPermission) EmeraldOk else SignalCyan,
                    title = stringResource(R.string.perm_notif_title),
                    subtitle = stringResource(R.string.perm_notif_desc),
                    badgeText = stringResource(if (checks.hasNotificationPermission) R.string.perm_overlay_granted else R.string.perm_overlay_missing),
                    badgeColor = if (checks.hasNotificationPermission) EmeraldOk else SignalCyan,
                    actionLabel = if (!checks.hasNotificationPermission) stringResource(R.string.perm_notif_allow) else null,
                    actionTag = "grant_notification_button",
                    onAction = onRequestNotificationPermission
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))

            CheckItemRow(
                icon = if (checks.isMt5Installed) Icons.Filled.CheckCircle else Icons.Outlined.CandlestickChart,
                iconTint = if (checks.isMt5Installed) EmeraldOk else TextSecondary,
                title = stringResource(R.string.mt5_title),
                subtitle = stringResource(R.string.mt5_package),
                badgeText = stringResource(if (checks.isMt5Installed) R.string.mt5_installed else R.string.mt5_missing),
                badgeColor = if (checks.isMt5Installed) EmeraldOk else TextSecondary,
                actionLabel = if (checks.isMt5Installed) stringResource(R.string.btn_open_mt5) else null,
                actionTag = "check_open_mt5_button",
                onAction = onOpenMt5
            )
        }
    }
}

@Composable
private fun CheckItemRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    badgeText: String,
    badgeColor: Color,
    actionLabel: String?,
    actionTag: String,
    onAction: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = stringResource(R.string.cd_permission_icon),
                tint = iconTint,
                modifier = Modifier.padding(top = 2.dp).size(20.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(color = badgeColor.copy(alpha = 0.14f), shape = RoundedCornerShape(6.dp)) {
                        Text(badgeText, style = MaterialTheme.typography.labelSmall, color = badgeColor, modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp))
                    }
                }
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (actionLabel != null) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = onAction,
                    modifier = Modifier.heightIn(min = 48.dp).testTag(actionTag)
                ) {
                    Text(actionLabel, style = MaterialTheme.typography.labelLarge, color = GoldPrimary)
                }
            }
        }
    }
}

@Composable
private fun PhaseScopeCard() {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(Icons.Outlined.Info, contentDescription = null, tint = TextMuted, modifier = Modifier.padding(top = 1.dp).size(18.dp))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(stringResource(R.string.section_scope).uppercase(Locale.US), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                Text(stringResource(R.string.scope_body), style = MaterialTheme.typography.bodySmall, color = TextMuted)
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, icon: ImageVector) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, contentDescription = null, tint = GoldPrimary, modifier = Modifier.size(18.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

private fun fmtPrice(price: Double?): String {
    if (price == null) return "—"
    return when {
        price >= 1000.0 -> String.format(Locale.US, "%.2f", price)
        price >= 10.0 -> String.format(Locale.US, "%.3f", price)
        else -> String.format(Locale.US, "%.5f", price)
    }
}
