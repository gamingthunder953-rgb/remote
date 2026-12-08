package com.hostscreenshare.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.hostscreenshare.viewer.domain.ViewerConnectionState
import com.hostscreenshare.viewer.domain.ViewerSettings
import com.hostscreenshare.viewer.network.ViewerWebRtcReceiver
import com.hostscreenshare.viewer.session.ViewerUiState
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerMainScreen(
    uiState: ViewerUiState,
    webRtcReceiver: ViewerWebRtcReceiver,
    onOpenPair: () -> Unit,
    onOpenSettings: () -> Unit,
    onConnectHost: () -> Unit,
    onRequestView: () -> Unit,
    onStopViewing: () -> Unit,
    onDisconnectHost: () -> Unit,
    onUnpairHost: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Viewer Screen Share") },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Viewer Settings")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            uiState.errorBanner?.let { err ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = err,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            // Video Receiver Viewport (never shows stale frame when paused, unavailable, or stopped)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp)
                    .background(Color(0xFF020617)),
                contentAlignment = Alignment.Center
            ) {
                if (uiState.connectionState == ViewerConnectionState.VIEWING) {
                    WebRtcSurfaceView(receiver = webRtcReceiver)
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(20.dp)
                    ) {
                        Text(
                            text = when (uiState.connectionState) {
                                ViewerConnectionState.HOST_PAUSED -> "Host Paused Sharing"
                                ViewerConnectionState.HOST_UNAVAILABLE -> "Host Screen Unavailable"
                                ViewerConnectionState.REQUESTING_VIEW -> "Waiting for Host Approval..."
                                ViewerConnectionState.RECONNECTING -> "Reconnecting..."
                                else -> "No Active Video Stream"
                            },
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = uiState.statusDetail,
                            color = Color(0xFF94A3B8),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Host: ${uiState.pairedHost?.hostDisplayName ?: "Not Paired"}",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = "Host Wire State: ${uiState.hostWireStatus.name} · View-only (No Audio)",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (uiState.streamInfo.width > 0 && uiState.connectionState == ViewerConnectionState.VIEWING) {
                        Text(
                            text = "Stream: ${uiState.streamInfo.width}x${uiState.streamInfo.height} @ ${uiState.streamInfo.targetFps}fps (${uiState.streamInfo.codec})",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                        )
                    }
                    Text(
                        text = "Viewer Key ID: ${uiState.viewerFingerprint}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    )
                }
            }

            when (uiState.connectionState) {
                ViewerConnectionState.UNPAIRED -> {
                    Button(
                        onClick = onOpenPair,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                    ) {
                        Text("Pair with Host Device")
                    }
                }

                ViewerConnectionState.DISCONNECTED,
                ViewerConnectionState.HOST_UNAVAILABLE -> {
                    Button(
                        onClick = onConnectHost,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                    ) {
                        Text("Connect to Paired Host")
                    }
                    OutlinedButton(
                        onClick = onUnpairHost,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Text("Forget Paired Host")
                    }
                }

                ViewerConnectionState.CONNECTED -> {
                    Button(
                        onClick = onRequestView,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                    ) {
                        Text("Request Screen View")
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDisconnectHost,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Text("Disconnect")
                        }
                        OutlinedButton(
                            onClick = onUnpairHost,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Text("Unpair")
                        }
                    }
                }

                ViewerConnectionState.VIEWING,
                ViewerConnectionState.HOST_PAUSED,
                ViewerConnectionState.REQUESTING_VIEW,
                ViewerConnectionState.RECONNECTING,
                ViewerConnectionState.CONNECTING,
                ViewerConnectionState.AUTHENTICATING -> {
                    Button(
                        onClick = onStopViewing,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                    ) {
                        Text("Stop Viewing")
                    }
                    OutlinedButton(
                        onClick = onDisconnectHost,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Text("Disconnect Host")
                    }
                }
            }
        }
    }
}

@Composable
private fun WebRtcSurfaceView(receiver: ViewerWebRtcReceiver) {
    val rendererState = remember { mutableStateOf<SurfaceViewRenderer?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            rendererState.value?.let { r ->
                receiver.detachRenderer(r)
                runCatching { r.release() }
            }
        }
    }

    AndroidView(
        factory = { ctx ->
            SurfaceViewRenderer(ctx).apply {
                init(receiver.eglBase.eglBaseContext, null)
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                setEnableHardwareScaler(true)
                receiver.attachRenderer(this)
                rendererState.value = this
            }
        },
        modifier = Modifier.fillMaxSize()
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerPairingScreen(
    onBack: () -> Unit,
    onScanQr: () -> Unit,
    onSubmitQrJson: (String) -> Unit,
    onSubmitManual: (signalingUrl: String, challengeId: String, code: String, hostPubKey: String) -> Unit
) {
    var qrJson by remember { mutableStateOf("") }
    var signalingUrl by remember { mutableStateOf("") }
    var challengeId by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var hostPubKey by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Pair with Host") },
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
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Scan the QR displayed on the Host phone, or paste its JSON payload below:",
                style = MaterialTheme.typography.bodyMedium
            )
            OutlinedButton(
                onClick = onScanQr,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Text("Scan Host QR Code")
            }
            OutlinedTextField(
                value = qrJson,
                onValueChange = { qrJson = it },
                label = { Text("QR JSON Payload") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    onSubmitQrJson(qrJson)
                    onBack()
                },
                enabled = qrJson.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Text("Pair Using QR Payload")
            }

            OutlinedTextField(
                value = signalingUrl,
                onValueChange = { signalingUrl = it },
                label = { Text("Signaling URL (wss://...)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = challengeId,
                onValueChange = { challengeId = it },
                label = { Text("Challenge ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = code,
                onValueChange = { code = it },
                label = { Text("Pairing Code (XXXX-XXXX)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = hostPubKey,
                onValueChange = { hostPubKey = it },
                label = { Text("Host Public Key (Base64)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(
                onClick = {
                    onSubmitManual(signalingUrl, challengeId, code, hostPubKey)
                    onBack()
                },
                enabled = signalingUrl.isNotBlank() && code.isNotBlank() && hostPubKey.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Text("Pair Using Manual Fields")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerSettingsScreen(
    current: ViewerSettings,
    onBack: () -> Unit,
    onSave: (ViewerSettings) -> Unit
) {
    var displayName by remember(current) { mutableStateOf(current.viewerDisplayName) }
    var stunUrl by remember(current) { mutableStateOf(current.stunServerUrl) }
    var turnUrl by remember(current) { mutableStateOf(current.turnServerUrl) }
    var turnUser by remember(current) { mutableStateOf(current.turnUsername) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Viewer Settings") },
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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it },
                label = { Text("Viewer Display Name") },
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
                label = { Text("TURN Server URL (Optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = turnUser,
                onValueChange = { turnUser = it },
                label = { Text("TURN Username (Optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    onSave(
                        current.copy(
                            viewerDisplayName = displayName.trim().ifEmpty { "Companion Viewer" },
                            stunServerUrl = stunUrl.trim(),
                            turnServerUrl = turnUrl.trim(),
                            turnUsername = turnUser.trim()
                        )
                    )
                    onBack()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
            ) {
                Text("Save Settings")
            }
        }
    }
}
