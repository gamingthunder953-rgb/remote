package com.hostscreenshare.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.hostscreenshare.domain.model.RedactedLogEntry
import com.hostscreenshare.session.SessionUiState
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(
    uiState: SessionUiState,
    logs: List<RedactedLogEntry>,
    onBack: () -> Unit
) {
    val diag = uiState.diagnostics
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Diagnostics & History") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Stream & Connection Health", style = MaterialTheme.typography.titleMedium)
                    MetricLine("Lifecycle State", diag.sessionState.name)
                    MetricLine("Signaling Link", if (diag.signalingConnected) "Connected" else "Disconnected")
                    MetricLine("ICE State", diag.iceConnectionState)
                    MetricLine("Resolution", if (diag.currentWidth > 0) "${diag.currentWidth}x${diag.currentHeight}" else "Idle")
                    MetricLine("Approx. Bitrate", "${diag.currentBitrateKbps} kbps")
                    MetricLine("Frame Rate", "${diag.currentFps} fps")
                    MetricLine("H.264 Encoder", "${diag.encoderName} (HW=${diag.hardwareAccelerated})")
                    MetricLine(
                        "Last Connected",
                        diag.lastConnectedAtEpochMs?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: "Never"
                    )
                    diag.lastErrorMessage?.let { err ->
                        HorizontalDivider()
                        Text(
                            text = "Last Notice: $err",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            Text("Session Metadata History", style = MaterialTheme.typography.titleMedium)
            if (uiState.sessionHistory.isEmpty()) {
                Text(
                    text = "No completed sessions recorded yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                uiState.sessionHistory.take(15).forEach { entry ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "${entry.outcome.name} · ${entry.durationSec}s",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = "${DateFormat.getDateTimeInstance().format(Date(entry.startedAtEpochMs))} · Viewer ${entry.viewerFingerprintShort}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Text("Redacted Event Log", style = MaterialTheme.typography.titleMedium)
            logs.takeLast(20).reversed().forEach { log ->
                Text(
                    text = "[${log.level}/${log.tag}] ${log.message}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun MetricLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
        )
    }
}
