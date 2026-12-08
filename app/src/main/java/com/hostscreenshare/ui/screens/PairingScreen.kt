package com.hostscreenshare.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.hostscreenshare.session.SessionUiState
import com.hostscreenshare.ui.components.QrCodeGenerator
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairingScreen(
    uiState: SessionUiState,
    onBack: () -> Unit,
    onGenerateChallenge: () -> Unit,
    onCancelChallenge: () -> Unit,
    onApprovePairing: () -> Unit,
    onRejectPairing: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val challenge = uiState.activeChallenge
    var secondsLeft by remember(challenge?.challengeId) { mutableLongStateOf(0L) }

    LaunchedEffect(challenge?.challengeId) {
        while (challenge != null) {
            val rem = ((challenge.expiresAtEpochMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
            secondsLeft = rem
            if (rem == 0L) break
            delay(500L)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Pair Companion Viewer") },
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
            Text(
                text = "Generate a short-lived QR code and verification code. Your Viewer scans the QR or enters the code to exchange cryptographic keys.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            uiState.pairingError?.let { err ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        if (uiState.settings.signalingServerUrl.isBlank()) {
                            OutlinedButton(onClick = onOpenSettings) {
                                Text("Configure Signaling Server")
                            }
                        }
                    }
                }
            }

            if (uiState.pendingPairingRequest != null) {
                val req = uiState.pendingPairingRequest
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Approve Pairing Request?",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text("Viewer Name: ${req.viewerDisplayName}")
                        Text(
                            text = "Key Fingerprint: ${req.viewerFingerprint}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OutlinedButton(
                                onClick = onRejectPairing,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                Text("Reject")
                            }
                            Button(
                                onClick = onApprovePairing,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                Text("Approve Pairing")
                            }
                        }
                    }
                }
            } else if (challenge != null) {
                val qrBitmap = remember(challenge.qrPayloadJson) {
                    QrCodeGenerator.generateQrBitmap(challenge.qrPayloadJson)
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        if (qrBitmap != null) {
                            Image(
                                bitmap = qrBitmap,
                                contentDescription = "Pairing QR code for companion Viewer",
                                modifier = Modifier.size(220.dp)
                            )
                        }
                        Text(
                            text = challenge.pairingCode,
                            style = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Monospace)
                        )
                        Text(
                            text = "Expires in ${secondsLeft}s · Single-use · Max 3 failed attempts",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Host Fingerprint: ${challenge.hostKeyFingerprint}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                        )
                        OutlinedButton(
                            onClick = onCancelChallenge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                        ) {
                            Text("Cancel Challenge")
                        }
                    }
                }
            } else {
                Button(
                    onClick = onGenerateChallenge,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                ) {
                    Text("Generate Pairing QR & Code")
                }
            }
        }
    }
}
