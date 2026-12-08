package com.hostscreenshare.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.hostscreenshare.domain.model.SessionState
import com.hostscreenshare.session.SessionUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainHostScreen(
    uiState: SessionUiState,
    onNavigateToPairing: () -> Unit,
    onNavigateToDevices: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToDiagnostics: () -> Unit,
    onConnectViewer: () -> Unit,
    onDisconnectViewer: () -> Unit,
    onApproveSession: () -> Unit,
    onRejectSession: () -> Unit,
    onStartSharing: () -> Unit,
    onPauseSharing: () -> Unit,
    onResumeSharing: () -> Unit,
    onStopSharing: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Host Screen Share") },
                actions = {
                    IconButton(onClick = onNavigateToDevices) {
                        Icon(Icons.Outlined.Devices, contentDescription = "Manage Paired Devices")
                    }
                    IconButton(onClick = onNavigateToDiagnostics) {
                        Icon(Icons.Outlined.Info, contentDescription = "Diagnostics")
                    }
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Settings")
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
            if (uiState.sessionState == SessionState.SHARING || uiState.sessionState == SessionState.PAUSED) {
                ActiveSharingBanner(
                    isPaused = uiState.sessionState == SessionState.PAUSED,
                    viewerName = uiState.pairedViewer?.displayName ?: "Paired Viewer",
                    onPause = onPauseSharing,
                    onResume = onResumeSharing,
                    onStop = onStopSharing
                )
            }

            if (uiState.sessionState == SessionState.AWAITING_HOST_APPROVAL) {
                ApprovalRequestCard(
                    viewerName = uiState.pairedViewer?.displayName ?: "Paired Viewer",
                    onApprove = onApproveSession,
                    onReject = onRejectSession
                )
            }

            StatusSummaryCard(uiState = uiState)

            uiState.statusMessage?.let { msg ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }

            PrimaryActionSection(
                uiState = uiState,
                onPairDevice = onNavigateToPairing,
                onConnectViewer = onConnectViewer,
                onDisconnectViewer = onDisconnectViewer,
                onStartSharing = onStartSharing,
                onStopSharing = onStopSharing,
                onManageDevices = onNavigateToDevices
            )
        }
    }
}

@Composable
private fun ActiveSharingBanner(
    isPaused: Boolean,
    viewerName: String,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isPaused) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.errorContainer
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (isPaused) {
                    "Screen Sharing Paused ($viewerName)"
                } else {
                    "Screen Sharing Active — $viewerName"
                },
                style = MaterialTheme.typography.titleMedium,
                color = if (isPaused) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onErrorContainer
                },
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = if (isPaused) {
                    "Frame transmission is halted. Tap Resume Sharing to send frames again or Stop Sharing to end the session."
                } else {
                    "Visual screen content only is transmitting. Microphone and device audio remain off."
                },
                style = MaterialTheme.typography.bodyMedium
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = if (isPaused) onResume else onPause,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text(if (isPaused) "Resume Sharing" else "Pause Sharing")
                }
                Button(
                    onClick = onStop,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text("Stop Sharing")
                }
            }
        }
    }
}

@Composable
private fun ApprovalRequestCard(
    viewerName: String,
    onApprove: () -> Unit,
    onReject: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Incoming Screen View Request",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = "$viewerName is authenticated and requesting to view your screen. Approving opens the Android screen-capture consent dialog.",
                style = MaterialTheme.typography.bodyMedium
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onReject,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text("Decline")
                }
                Button(
                    onClick = onApprove,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text("Approve")
                }
            }
        }
    }
}

@Composable
private fun StatusSummaryCard(uiState: SessionUiState) {
    val viewer = uiState.pairedViewer
    val pairingLabel = if (viewer != null) "Paired" else "Unpaired"
    val connectionLabel = when (uiState.sessionState) {
        SessionState.CONNECTING -> "Connecting"
        SessionState.CONNECTED,
        SessionState.AWAITING_HOST_APPROVAL,
        SessionState.PERMISSION_PENDING,
        SessionState.INITIALIZING_CAPTURE,
        SessionState.SHARING,
        SessionState.PAUSED -> "Connected"
        SessionState.RECONNECTING -> "Reconnecting"
        SessionState.UNAVAILABLE -> "Unavailable"
        else -> "Disconnected"
    }
    val sharingLabel = when (uiState.sessionState) {
        SessionState.SHARING -> "Active (Visual Only)"
        SessionState.PAUSED -> "Paused"
        SessionState.AWAITING_HOST_APPROVAL -> "Waiting for Host Approval"
        SessionState.PERMISSION_PENDING -> "Awaiting OS Permission"
        SessionState.INITIALIZING_CAPTURE -> "Initializing Capture"
        SessionState.RECONNECTING -> "Interrupted (Grace Period)"
        SessionState.UNAVAILABLE -> "Capture Unavailable"
        else -> "Not Sharing"
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Host Status",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }
            )
            StatusRow("Pairing Status", pairingLabel)
            HorizontalDivider()
            StatusRow("Connection Status", connectionLabel)
            HorizontalDivider()
            StatusRow("Sharing Status", sharingLabel)
            HorizontalDivider()
            StatusRow("Authorized Viewer", viewer?.displayName ?: "None")
            if (viewer != null) {
                StatusRow("Viewer Key ID", viewer.keyFingerprint, isMonospace = true)
            }
            StatusRow("Host Key ID", uiState.hostFingerprint, isMonospace = true)
        }
    }
}

@Composable
private fun StatusRow(label: String, value: String, isMonospace: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.padding(horizontal = 8.dp))
        Text(
            text = value,
            style = if (isMonospace) {
                MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
            } else {
                MaterialTheme.typography.bodyMedium
            }
        )
    }
}

@Composable
private fun PrimaryActionSection(
    uiState: SessionUiState,
    onPairDevice: () -> Unit,
    onConnectViewer: () -> Unit,
    onDisconnectViewer: () -> Unit,
    onStartSharing: () -> Unit,
    onStopSharing: () -> Unit,
    onManageDevices: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (uiState.sessionState) {
            SessionState.UNPAIRED -> {
                Button(
                    onClick = onPairDevice,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                ) {
                    Text("Pair Device")
                }
            }

            SessionState.PAIRED, SessionState.TERMINATED -> {
                Button(
                    onClick = onConnectViewer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                ) {
                    Text("Connect to Viewer")
                }
                OutlinedButton(
                    onClick = onManageDevices,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text("Manage Paired Devices")
                }
            }

            SessionState.CONNECTING -> {
                OutlinedButton(
                    onClick = onDisconnectViewer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                ) {
                    Text("Cancel Connection")
                }
            }

            SessionState.CONNECTED -> {
                Button(
                    onClick = onStartSharing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                ) {
                    Text("Start Screen Sharing")
                }
                OutlinedButton(
                    onClick = onDisconnectViewer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text("Disconnect Viewer")
                }
            }

            SessionState.RECONNECTING, SessionState.UNAVAILABLE,
            SessionState.PERMISSION_PENDING, SessionState.INITIALIZING_CAPTURE -> {
                Button(
                    onClick = onStopSharing,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                ) {
                    Text("Stop Sharing")
                }
                OutlinedButton(
                    onClick = onDisconnectViewer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text("Disconnect Viewer")
                }
            }

            SessionState.SHARING, SessionState.PAUSED -> {
                OutlinedButton(
                    onClick = onDisconnectViewer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text("Disconnect Viewer")
                }
            }

            else -> Unit
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}
