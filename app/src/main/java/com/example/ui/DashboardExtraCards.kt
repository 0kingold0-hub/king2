package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.analysis.JournalEntry
import com.example.analysis.JournalSummary
import com.example.analysis.LotSizeCalculator
import com.example.analysis.SignalMode
import com.example.analysis.StrategySettings
import com.example.analysis.TradeOutcome
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldOk
import com.example.ui.theme.GoldPrimary
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.SignalCyan
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary
import java.util.Locale

@Composable
fun StrategySettingsCard(
    settings: StrategySettings,
    onToggleSmc: () -> Unit,
    onToggleIct: () -> Unit,
    onToggleSr: () -> Unit,
    onToggleAlerts: () -> Unit,
    onSelectMode: (SignalMode) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("strategy_settings_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Settings, contentDescription = null, tint = GoldPrimary, modifier = Modifier.size(18.dp))
                Text("Strategies & Signal Mode", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToggleChip("SMC", settings.smcEnabled, onToggleSmc, Modifier.weight(1f), "toggle_smc_chip")
                ToggleChip("ICT", settings.ictEnabled, onToggleIct, Modifier.weight(1f), "toggle_ict_chip")
                ToggleChip("S/R", settings.srEnabled, onToggleSr, Modifier.weight(1f), "toggle_sr_chip")
                ToggleChip("Alerts", settings.alertsEnabled, onToggleAlerts, Modifier.weight(1f), "toggle_alerts_chip")
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeChip(
                    label = "SCALP (1:1.5)",
                    selected = settings.signalMode == SignalMode.SCALP,
                    onClick = { onSelectMode(SignalMode.SCALP) },
                    modifier = Modifier.weight(1f).testTag("mode_scalp_chip")
                )
                ModeChip(
                    label = "NORMAL (1:2 + HTF)",
                    selected = settings.signalMode == SignalMode.NORMAL,
                    onClick = { onSelectMode(SignalMode.NORMAL) },
                    modifier = Modifier.weight(1f).testTag("mode_normal_chip")
                )
            }
        }
    }
}

@Composable
private fun ToggleChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    tag: String
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = EmeraldContainer,
            selectedLabelColor = EmeraldOk
        ),
        modifier = modifier.heightIn(min = 48.dp).testTag(tag)
    )
}

@Composable
private fun ModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = GoldPrimary.copy(alpha = 0.2f),
            selectedLabelColor = GoldPrimary
        ),
        modifier = modifier.heightIn(min = 48.dp)
    )
}

@Composable
fun TradeJournalCard(
    summary: JournalSummary,
    entries: List<JournalEntry>,
    onClearJournal: () -> Unit,
    onTradeSelected: (title: String, body: String) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("trade_journal_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.List, contentDescription = null, tint = GoldPrimary, modifier = Modifier.size(18.dp))
                    Text("Trade Journal", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                }
                if (entries.isNotEmpty()) {
                    IconButton(onClick = onClearJournal, modifier = Modifier.testTag("clear_journal_button")) {
                        Icon(Icons.Filled.Delete, contentDescription = "Clear journal", tint = TextMuted, modifier = Modifier.size(18.dp))
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                JournalStat("Wins", summary.wins.toString(), EmeraldOk)
                JournalStat("Losses", summary.losses.toString(), CrimsonError)
                JournalStat("Win Rate", "${summary.winRatePercent}%", SignalCyan)
                JournalStat("Net R", String.format(Locale.US, "%+.1fR", summary.totalR), GoldPrimary)
            }

            if (entries.isEmpty()) {
                Text(
                    text = "Closed trades appear here. SL and TP in the same candle count as a loss.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted
                )
            } else {
                entries.take(6).forEachIndexed { idx, e ->
                    if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                    val isWin = e.outcome == TradeOutcome.WIN
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onTradeSelected(
                                    "${e.symbol} ${e.timeframe} · ${e.direction.name} (${e.outcome.label})",
                                    "Mode: ${e.mode.label}\nExit: ${e.exitReason}\nEntry: ${e.entryPrice}\nSL: ${e.stopLoss}\nTP1: ${e.tp1} / TP2: ${e.tp2} / TP3: ${e.tp3}\nR Multiple: ${String.format(Locale.US, "%+.2fR", e.rMultiple)}\n\nWhy: ${e.reason}"
                                )
                            }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "${e.symbol} ${e.timeframe} · ${e.direction.name}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "${e.exitReason} · Tap to see why",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted
                            )
                        }
                        Surface(
                            color = if (isWin) EmeraldContainer else CrimsonContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "${e.outcome.label} ${String.format(Locale.US, "%+.1fR", e.rMultiple)}",
                                fontFamily = MonoFontFamily,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isWin) EmeraldOk else CrimsonError,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JournalStat(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Spacer(modifier = Modifier.height(2.dp))
        Text(value, fontFamily = MonoFontFamily, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = color)
    }
}

@Composable
fun LotSizeCalculatorCard(suggestedSlDistance: Double?) {
    var balanceText by remember { mutableStateOf("1000") }
    var riskText by remember { mutableStateOf("1.0") }
    var slText by remember(suggestedSlDistance) {
        mutableStateOf(suggestedSlDistance?.let { String.format(Locale.US, "%.2f", it) } ?: "5.0")
    }
    var contractSize by remember { mutableStateOf(LotSizeCalculator.CONTRACT_GOLD) }

    val result = LotSizeCalculator.calculate(
        accountBalance = balanceText.toDoubleOrNull() ?: 0.0,
        riskPercent = riskText.toDoubleOrNull() ?: 0.0,
        stopDistancePrice = slText.toDoubleOrNull() ?: 0.0,
        contractSize = contractSize
    )

    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("lot_calculator_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Build, contentDescription = null, tint = GoldPrimary, modifier = Modifier.size(18.dp))
                Text("Lot Size Calculator", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeChip("Gold (100)", contractSize == LotSizeCalculator.CONTRACT_GOLD, { contractSize = LotSizeCalculator.CONTRACT_GOLD }, Modifier.weight(1f))
                ModeChip("FX (100k)", contractSize == LotSizeCalculator.CONTRACT_FOREX, { contractSize = LotSizeCalculator.CONTRACT_FOREX }, Modifier.weight(1f))
                ModeChip("BTC (1)", contractSize == LotSizeCalculator.CONTRACT_BTC, { contractSize = LotSizeCalculator.CONTRACT_BTC }, Modifier.weight(1f))
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = balanceText,
                    onValueChange = { balanceText = it },
                    label = { Text("Balance ($)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = riskText,
                    onValueChange = { riskText = it },
                    label = { Text("Risk (%)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(0.75f)
                )
                OutlinedTextField(
                    value = slText,
                    onValueChange = { slText = it },
                    label = { Text("SL Dist") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(0.85f)
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Risk: $${String.format(Locale.US, "%.2f", result.riskAmount)}", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                    Text(
                        text = if (result.isValid) "${String.format(Locale.US, "%.2f", result.lots)} lots" else "Enter valid values",
                        fontFamily = MonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = if (result.isValid) EmeraldOk else TextMuted
                    )
                }
            }
        }
    }
}

@Composable
fun TradeReasonDialog(title: String, body: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = { Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close", color = GoldPrimary) }
        }
    )
}
