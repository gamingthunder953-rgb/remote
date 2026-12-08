package com.hostscreenshare.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hostscreenshare.domain.model.AppSettings
import com.hostscreenshare.domain.model.QualityPreset
import com.hostscreenshare.domain.model.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    currentSettings: AppSettings,
    onBack: () -> Unit,
    onSave: (AppSettings) -> Unit
) {
    var signalingUrl by remember(currentSettings) { mutableStateOf(currentSettings.signalingServerUrl) }
    var stunUrl by remember(currentSettings) { mutableStateOf(currentSettings.stunServerUrls.firstOrNull() ?: "") }
    var turnUrl by remember(currentSettings) { mutableStateOf(currentSettings.turnServerUrl) }
    var turnUsername by remember(currentSettings) { mutableStateOf(currentSettings.turnUsername) }
    var quality by remember(currentSettings) { mutableStateOf(currentSettings.qualityPreset) }
    var targetFps by remember(currentSettings) { mutableIntStateOf(currentSettings.targetFps) }
    var adaptiveBitrate by remember(currentSettings) { mutableStateOf(currentSettings.adaptiveBitrateEnabled) }
    var connectionTimeout by remember(currentSettings) { mutableIntStateOf(currentSettings.connectionTimeoutSec) }
    var gracePeriod by remember(currentSettings) { mutableIntStateOf(currentSettings.reconnectionGracePeriodSec) }
    var themeMode by remember(currentSettings) { mutableStateOf(currentSettings.themeMode) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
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
            Text("Signaling & NAT Traversal", style = MaterialTheme.typography.titleMedium)

            OutlinedTextField(
                value = signalingUrl,
                onValueChange = { signalingUrl = it },
                label = { Text("Signaling WebSocket URL (wss://...)") },
                placeholder = { Text("wss://signal.example.com/ws") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = stunUrl,
                onValueChange = { stunUrl = it },
                label = { Text("STUN Server URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = turnUrl,
                onValueChange = { turnUrl = it },
                label = { Text("TURN Relay URL (Optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = turnUsername,
                onValueChange = { turnUsername = it },
                label = { Text("TURN Ephemeral Username (Optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            HorizontalDivider()
            Text("Streaming Quality (Visual Only)", style = MaterialTheme.typography.titleMedium)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QualityPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = quality == preset,
                        onClick = {
                            quality = preset
                            targetFps = preset.defaultFps
                        },
                        label = { Text(preset.name.substringBefore("_")) }
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 24, 30).forEach { fps ->
                    FilterChip(
                        selected = targetFps == fps,
                        onClick = { targetFps = fps },
                        label = { Text("$fps FPS") }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Adaptive Bitrate & FPS", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Automatically scales quality down on congestion and recovers gradually.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = adaptiveBitrate, onCheckedChange = { adaptiveBitrate = it })
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(10, 15, 30).forEach { sec ->
                    FilterChip(
                        selected = connectionTimeout == sec,
                        onClick = { connectionTimeout = sec },
                        label = { Text("Timeout ${sec}s") }
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(10, 20, 45).forEach { sec ->
                    FilterChip(
                        selected = gracePeriod == sec,
                        onClick = { gracePeriod = sec },
                        label = { Text("Grace ${sec}s") }
                    )
                }
            }

            HorizontalDivider()
            Text("Appearance", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = themeMode == mode,
                        onClick = { themeMode = mode },
                        label = { Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }) }
                    )
                }
            }

            Button(
                onClick = {
                    onSave(
                        currentSettings.copy(
                            signalingServerUrl = signalingUrl.trim(),
                            stunServerUrls = listOf(stunUrl.trim()).filter { it.isNotEmpty() },
                            turnServerUrl = turnUrl.trim(),
                            turnUsername = turnUsername.trim(),
                            qualityPreset = quality,
                            targetFps = targetFps,
                            adaptiveBitrateEnabled = adaptiveBitrate,
                            connectionTimeoutSec = connectionTimeout,
                            reconnectionGracePeriodSec = gracePeriod,
                            themeMode = themeMode
                        )
                    )
                    onBack()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
            ) {
                Text("Save Settings")
            }
        }
    }
}
