package com.hostscreenshare.session

import android.content.Context
import android.content.Intent
import com.hostscreenshare.capture.AdaptiveBitrateController
import com.hostscreenshare.capture.CaptureCallbacks
import com.hostscreenshare.capture.H264EncoderCapabilities
import com.hostscreenshare.capture.ScreenCaptureEngine
import com.hostscreenshare.data.persistence.HostStorage
import com.hostscreenshare.domain.model.AppSettings
import com.hostscreenshare.domain.model.DiagnosticsSnapshot
import com.hostscreenshare.domain.model.IncomingPairingRequest
import com.hostscreenshare.domain.model.PairedViewer
import com.hostscreenshare.domain.model.PairingChallenge
import com.hostscreenshare.domain.model.RedactedLogEntry
import com.hostscreenshare.domain.model.SessionHistoryEntry
import com.hostscreenshare.domain.model.SessionOutcome
import com.hostscreenshare.domain.model.SessionState
import com.hostscreenshare.domain.model.StopReason
import com.hostscreenshare.domain.model.ViewerPairingStatus
import com.hostscreenshare.network.AuthChallengePayload
import com.hostscreenshare.network.AuthHelloPayload
import com.hostscreenshare.network.AuthResultPayload
import com.hostscreenshare.network.AuthVerifyPayload
import com.hostscreenshare.network.ErrorPayload
import com.hostscreenshare.network.HostStatusPayload
import com.hostscreenshare.network.HostWireStatus
import com.hostscreenshare.network.PairRequestPayload
import com.hostscreenshare.network.PairResponsePayload
import com.hostscreenshare.network.SessionControlPayload
import com.hostscreenshare.network.SessionDecisionPayload
import com.hostscreenshare.network.SessionRequestPayload
import com.hostscreenshare.network.SignalingClient
import com.hostscreenshare.network.SignalingEvent
import com.hostscreenshare.network.StreamMetadataPayload
import com.hostscreenshare.network.WebRtcIceCandidatePayload
import com.hostscreenshare.network.WebRtcSdpPayload
import com.hostscreenshare.network.WebRtcTransport
import com.hostscreenshare.network.WebRtcTransportCallbacks
import com.hostscreenshare.network.WireEnvelope
import com.hostscreenshare.network.WireMessageType
import com.hostscreenshare.security.AppLogger
import com.hostscreenshare.security.CryptoProvider
import com.hostscreenshare.security.PairingFailureReason
import com.hostscreenshare.security.PairingValidationResult
import com.hostscreenshare.security.PairingValidator
import com.hostscreenshare.service.ScreenShareForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection
import org.webrtc.SessionDescription
import java.nio.charset.StandardCharsets

data class SessionUiState(
    val sessionState: SessionState = SessionState.UNPAIRED,
    val hostFingerprint: String = "",
    val pairedViewer: PairedViewer? = null,
    val activeChallenge: PairingChallenge? = null,
    val pendingPairingRequest: IncomingPairingRequest? = null,
    val pairingError: String? = null,
    val pairingLockoutRemainingSec: Long = 0L,
    val settings: AppSettings = AppSettings(),
    val sessionHistory: List<SessionHistoryEntry> = emptyList(),
    val diagnostics: DiagnosticsSnapshot = DiagnosticsSnapshot(),
    val statusMessage: String? = null
)

sealed class UiEffect {
    data object RequestMediaProjectionConsent : UiEffect()
    data class ShowMessage(val text: String) : UiEffect()
}

/**
 * Coordinates the Host lifecycle state machine, pairing, peer authentication,
 * WebRTC signaling/transport, MediaProjection capture, and foreground service.
 */
class SessionManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val crypto: CryptoProvider,
    private val storage: HostStorage,
    private val pairingValidator: PairingValidator,
    private val signalingClient: SignalingClient,
    private val captureEngine: ScreenCaptureEngine,
    private val webRtcTransport: WebRtcTransport,
    private val adaptiveController: AdaptiveBitrateController,
    private val logger: AppLogger
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val transitionMutex = Mutex()
    private val initialPersisted = storage.loadState()
    private val stateMachine = SessionStateMachine(
        initialState = if (initialPersisted.pairedViewer?.status == ViewerPairingStatus.ACTIVE) {
            SessionState.PAIRED
        } else {
            SessionState.UNPAIRED
        }
    )

    private val _uiState = MutableStateFlow(
        SessionUiState(
            sessionState = stateMachine.currentState(),
            hostFingerprint = crypto.computeFingerprint(crypto.getOrCreateIdentityPublicKeyBase64()),
            pairedViewer = initialPersisted.pairedViewer,
            settings = initialPersisted.settings,
            sessionHistory = initialPersisted.sessionHistory,
            diagnostics = DiagnosticsSnapshot(sessionState = stateMachine.currentState())
        )
    )
    val uiState: StateFlow<SessionUiState> = _uiState.asStateFlow()

    val recentLogs: StateFlow<List<RedactedLogEntry>> = logger.recentLogs

    private val _effects = MutableSharedFlow<UiEffect>(extraBufferCapacity = 16)
    val effects: SharedFlow<UiEffect> = _effects.asSharedFlow()

    private var activeSessionId: String? = null
    private var activeSessionStartMs: Long = 0L
    private var pendingAuthChallengeNonce: String? = null
    private var pendingAuthViewerClientNonce: String? = null
    private var pendingAuthExpiresAtMs: Long = 0L
    private var isViewerAuthenticated: Boolean = false

    private var connectTimeoutJob: Job? = null
    private var gracePeriodJob: Job? = null
    private var challengeCountdownJob: Job? = null

    init {
        adaptiveController.configureBounds(
            minKbps = initialPersisted.settings.qualityPreset.minBitrateKbps,
            maxKbps = initialPersisted.settings.qualityPreset.maxBitrateKbps,
            targetFps = initialPersisted.settings.targetFps,
            initialKbps = initialPersisted.settings.qualityPreset.initialBitrateKbps
        )

        scope.launch {
            signalingClient.events.collect { event ->
                handleSignalingEvent(event)
            }
        }
    }

    fun completeOnboarding() {
        val updated = _uiState.value.settings.copy(onboardingCompleted = true)
        storage.saveSettings(updated)
        _uiState.update { it.copy(settings = updated) }
    }

    fun updateSettings(newSettings: AppSettings) {
        storage.saveSettings(newSettings)
        adaptiveController.configureBounds(
            minKbps = newSettings.qualityPreset.minBitrateKbps,
            maxKbps = newSettings.qualityPreset.maxBitrateKbps,
            targetFps = newSettings.targetFps,
            initialKbps = newSettings.qualityPreset.initialBitrateKbps
        )
        _uiState.update { it.copy(settings = newSettings) }
        if (stateMachine.currentState() == SessionState.SHARING) {
            captureEngine.updateResolutionAndFps(
                newMaxWidth = newSettings.qualityPreset.maxWidth,
                newMaxHeight = newSettings.qualityPreset.maxHeight,
                newFps = newSettings.targetFps
            )
        }
        logger.info("Settings", "Updated quality=${newSettings.qualityPreset.name} fps=${newSettings.targetFps}")
    }

    fun generatePairingChallenge() {
        val signalingUrl = _uiState.value.settings.signalingServerUrl.trim()
        val urlValidation = SignalingClient.validateSignalingUrl(signalingUrl)
        if (urlValidation.isFailure) {
            _uiState.update {
                it.copy(pairingError = urlValidation.exceptionOrNull()?.message ?: "Configure signaling server URL in Settings first.")
            }
            return
        }

        val challengeResult = pairingValidator.createChallenge(signalingUrl)
        if (challengeResult.isFailure) {
            _uiState.update {
                it.copy(
                    pairingError = challengeResult.exceptionOrNull()?.message,
                    pairingLockoutRemainingSec = pairingValidator.lockoutRemainingSeconds()
                )
            }
            return
        }

        val challenge = challengeResult.getOrThrow()
        _uiState.update {
            it.copy(
                activeChallenge = challenge,
                pendingPairingRequest = null,
                pairingError = null,
                pairingLockoutRemainingSec = 0L
            )
        }

        // Open signaling channel to receive incoming PAIR_REQUEST if configured
        signalingClient.connect(signalingUrl, _uiState.value.hostFingerprint, "host")
        startChallengeExpiryWatcher()
        logger.info("Pairing", "Generated short-lived pairing challenge id=${challenge.challengeId.take(8)}")
    }

    fun cancelPairingChallenge() {
        pairingValidator.cancelChallenge()
        challengeCountdownJob?.cancel()
        _uiState.update {
            it.copy(
                activeChallenge = null,
                pendingPairingRequest = null,
                pairingError = null
            )
        }
    }

    fun approveIncomingPairing() {
        val pending = _uiState.value.pendingPairingRequest ?: return
        scope.launch {
            transitionMutex.withLock {
                val now = System.currentTimeMillis()
                val paired = PairedViewer(
                    viewerId = pending.viewerFingerprint,
                    displayName = pending.viewerDisplayName,
                    publicKeyBase64 = pending.viewerPublicKeyBase64,
                    keyFingerprint = pending.viewerFingerprint,
                    pairedAtEpochMs = now,
                    lastConnectedEpochMs = now,
                    status = ViewerPairingStatus.ACTIVE
                )
                storage.savePairedViewer(paired)
                val hostPub = crypto.getOrCreateIdentityPublicKeyBase64()
                val hostFp = crypto.computeFingerprint(hostPub)
                val sig = crypto.signPayload(
                    "HSS-PAIR-ACK|${pending.challengeId}|${pending.viewerFingerprint}|$hostFp"
                        .toByteArray(StandardCharsets.UTF_8)
                )
                signalingClient.sendTyped(
                    type = WireMessageType.PAIR_RESPONSE,
                    payload = PairResponsePayload(
                        challengeId = pending.challengeId,
                        approved = true,
                        hostDisplayName = android.os.Build.MODEL ?: "Android Host",
                        hostPublicKeyBase64 = hostPub,
                        hostFingerprint = hostFp,
                        signatureBase64 = sig
                    )
                )
                stateMachine.dispatch(SessionEvent.PairingCompleted, isPaired = true)
                _uiState.update {
                    it.copy(
                        sessionState = stateMachine.currentState(),
                        pairedViewer = paired,
                        activeChallenge = null,
                        pendingPairingRequest = null,
                        pairingError = null,
                        statusMessage = "Paired with ${paired.displayName}. Connect when ready to share."
                    )
                }
                logger.info("Pairing", "Approved pairing with viewer=${paired.keyFingerprint}")
            }
        }
    }

    fun rejectIncomingPairing() {
        val pending = _uiState.value.pendingPairingRequest ?: return
        val hostPub = crypto.getOrCreateIdentityPublicKeyBase64()
        val hostFp = crypto.computeFingerprint(hostPub)
        signalingClient.sendTyped(
            type = WireMessageType.PAIR_RESPONSE,
            payload = PairResponsePayload(
                challengeId = pending.challengeId,
                approved = false,
                hostDisplayName = android.os.Build.MODEL ?: "Android Host",
                hostPublicKeyBase64 = hostPub,
                hostFingerprint = hostFp,
                rejectionReason = "Rejected by Host owner"
            )
        )
        _uiState.update {
            it.copy(
                pendingPairingRequest = null,
                statusMessage = "Pairing request rejected."
            )
        }
        logger.info("Pairing", "Host rejected incoming pairing request")
    }

    fun connectToPairedViewer() {
        val viewer = _uiState.value.pairedViewer ?: return
        val url = _uiState.value.settings.signalingServerUrl
        val urlCheck = SignalingClient.validateSignalingUrl(url)
        if (urlCheck.isFailure) {
            _uiState.update {
                it.copy(statusMessage = urlCheck.exceptionOrNull()?.message)
            }
            return
        }

        scope.launch {
            transitionMutex.withLock {
                val res = stateMachine.dispatch(SessionEvent.ConnectRequested, isPaired = true)
                if (!res.accepted) return@withLock
                isViewerAuthenticated = false
                updateUiStateFromMachine("Connecting to signaling for ${viewer.displayName}...")
                signalingClient.connect(url, _uiState.value.hostFingerprint, "host")
                startConnectionTimeoutWatcher()
            }
        }
    }

    fun disconnectViewer() {
        scope.launch {
            transitionMutex.withLock {
                stopCaptureAndTransportLocked(StopReason.HOST_REQUESTED, SessionOutcome.COMPLETED_BY_HOST)
                signalingClient.disconnect(graceful = true)
                isViewerAuthenticated = false
                stateMachine.dispatch(SessionEvent.ViewerDisconnected, isPaired = _uiState.value.pairedViewer != null)
                if (stateMachine.currentState() == SessionState.STOPPING || stateMachine.currentState() == SessionState.TERMINATED) {
                    stateMachine.dispatch(SessionEvent.CleanupCompleted, isPaired = _uiState.value.pairedViewer != null)
                }
                updateUiStateFromMachine("Viewer disconnected. Pairing preserved.")
            }
        }
    }

    fun revokePairing() {
        scope.launch {
            transitionMutex.withLock {
                stopCaptureAndTransportLocked(StopReason.PAIRING_REVOKED, SessionOutcome.COMPLETED_BY_HOST)
                signalingClient.sendTyped(
                    type = WireMessageType.SESSION_STOP,
                    payload = SessionControlPayload(activeSessionId ?: "", "Pairing revoked by Host")
                )
                signalingClient.disconnect(graceful = true)
                isViewerAuthenticated = false
                val persisted = storage.revokePairedViewer()
                stateMachine.dispatch(SessionEvent.PairingRevoked, isPaired = false)
                if (stateMachine.currentState() == SessionState.STOPPING) {
                    stateMachine.dispatch(SessionEvent.CleanupCompleted, isPaired = false)
                }
                if (stateMachine.currentState() == SessionState.TERMINATED) {
                    stateMachine.dispatch(SessionEvent.CleanupCompleted, isPaired = false)
                }
                _uiState.update {
                    it.copy(
                        sessionState = stateMachine.currentState(),
                        pairedViewer = null,
                        sessionHistory = persisted.sessionHistory,
                        statusMessage = "Pairing revoked and credentials invalidated."
                    )
                }
            }
        }
    }

    fun clearLocalHistoryAndPairing() {
        scope.launch {
            transitionMutex.withLock {
                stopCaptureAndTransportLocked(StopReason.PAIRING_REVOKED, SessionOutcome.COMPLETED_BY_HOST)
                signalingClient.disconnect(graceful = true)
                val persisted = storage.clearPairingAndHistory()
                stateMachine.dispatch(SessionEvent.PairingRevoked, isPaired = false)
                if (stateMachine.currentState() == SessionState.STOPPING || stateMachine.currentState() == SessionState.TERMINATED) {
                    stateMachine.dispatch(SessionEvent.CleanupCompleted, isPaired = false)
                }
                _uiState.update {
                    it.copy(
                        sessionState = stateMachine.currentState(),
                        pairedViewer = null,
                        sessionHistory = persisted.sessionHistory,
                        statusMessage = "Cleared pairing credentials and local history."
                    )
                }
            }
        }
    }

    fun approveSessionAndRequestPermission() {
        scope.launch {
            transitionMutex.withLock {
                val res = stateMachine.dispatch(SessionEvent.HostApprovedSession, isPaired = true)
                if (!res.accepted) return@withLock
                activeSessionId = activeSessionId ?: crypto.generateRandomToken(12)
                signalingClient.sendTyped(
                    type = WireMessageType.SESSION_DECISION,
                    payload = SessionDecisionPayload(activeSessionId!!, approved = true),
                    sessionId = activeSessionId
                )
                broadcastHostStatus(HostWireStatus.PERMISSION_PENDING, "Awaiting Android screen-capture consent")
                updateUiStateFromMachine("Review Android screen-capture consent dialog.")
                _effects.tryEmit(UiEffect.RequestMediaProjectionConsent)
            }
        }
    }

    fun rejectSessionRequest() {
        scope.launch {
            transitionMutex.withLock {
                val sid = activeSessionId ?: ""
                stateMachine.dispatch(SessionEvent.HostRejectedSession, isPaired = true)
                signalingClient.sendTyped(
                    type = WireMessageType.SESSION_DECISION,
                    payload = SessionDecisionPayload(sid, approved = false, reason = "Declined by Host owner"),
                    sessionId = sid
                )
                recordHistoryIfNeeded(SessionOutcome.HOST_REJECTED)
                activeSessionId = null
                broadcastHostStatus(HostWireStatus.ONLINE_IDLE, "Request declined by Host")
                updateUiStateFromMachine("Session request declined.")
            }
        }
    }

    fun onMediaProjectionPermissionResult(resultCode: Int, data: Intent?) {
        scope.launch {
            transitionMutex.withLock {
                if (data == null || resultCode != android.app.Activity.RESULT_OK) {
                    stateMachine.dispatch(SessionEvent.ProjectionPermissionDenied, isPaired = true)
                    recordHistoryIfNeeded(SessionOutcome.PERMISSION_DENIED)
                    broadcastHostStatus(HostWireStatus.ONLINE_IDLE, "Screen capture permission denied")
                    updateUiStateFromMachine("Screen capture permission was not granted. You can retry anytime.")
                    return@withLock
                }

                val res = stateMachine.dispatch(SessionEvent.ProjectionPermissionGranted, isPaired = true)
                if (!res.accepted) {
                    logger.warn("Session", "Ignored projection result outside PERMISSION_PENDING")
                    return@withLock
                }
                val genAtStart = res.generationId
                val viewerName = _uiState.value.pairedViewer?.displayName ?: "Paired Viewer"
                updateUiStateFromMachine("Starting visual screen capture...")

                // Android 14+ requires foreground service active BEFORE getMediaProjection()
                ScreenShareForegroundService.startSharingForeground(context, viewerName)
                delay(150L)

                if (stateMachine.currentGeneration() != genAtStart ||
                    stateMachine.currentState() != SessionState.INITIALIZING_CAPTURE
                ) {
                    ScreenShareForegroundService.stopService(context)
                    return@withLock
                }

                startPipelineLocked(resultCode, data, genAtStart)
            }
        }
    }

    fun pauseSharing() {
        scope.launch {
            transitionMutex.withLock {
                val res = stateMachine.dispatch(SessionEvent.HostPausedSharing, isPaired = true)
                if (!res.accepted) return@withLock
                captureEngine.pauseCapture()
                webRtcTransport.setVideoTrackEnabled(false)
                val viewerName = _uiState.value.pairedViewer?.displayName ?: "Paired Viewer"
                ScreenShareForegroundService.updateNotificationState(context, viewerName, isPaused = true)
                signalingClient.sendTyped(
                    type = WireMessageType.SESSION_PAUSE,
                    payload = SessionControlPayload(activeSessionId ?: "", "Paused by Host"),
                    sessionId = activeSessionId
                )
                broadcastHostStatus(HostWireStatus.PAUSED, "Screen sharing paused by Host")
                updateUiStateFromMachine("Screen sharing paused. No frames are sent.")
            }
        }
    }

    fun resumeSharing() {
        scope.launch {
            transitionMutex.withLock {
                if (!captureEngine.resumeCapture()) {
                    // Projection no longer valid -> cannot silently resume; require fresh authorization
                    stopCaptureAndTransportLocked(
                        StopReason.PROJECTION_STOPPED_BY_SYSTEM,
                        SessionOutcome.PROJECTION_REVOKED_BY_OS
                    )
                    updateUiStateFromMachine("Screen capture session ended. Please start a new session.")
                    return@withLock
                }
                val res = stateMachine.dispatch(SessionEvent.HostResumedSharing, isPaired = true)
                if (!res.accepted) return@withLock
                webRtcTransport.setVideoTrackEnabled(true)
                val viewerName = _uiState.value.pairedViewer?.displayName ?: "Paired Viewer"
                ScreenShareForegroundService.updateNotificationState(context, viewerName, isPaused = false)
                signalingClient.sendTyped(
                    type = WireMessageType.SESSION_RESUME,
                    payload = SessionControlPayload(activeSessionId ?: "", "Resumed by Host"),
                    sessionId = activeSessionId
                )
                broadcastHostStatus(HostWireStatus.SHARING, "Screen sharing active")
                updateUiStateFromMachine("Screen sharing resumed.")
            }
        }
    }

    fun stopSharing(reason: StopReason = StopReason.HOST_REQUESTED) {
        scope.launch {
            transitionMutex.withLock {
                val outcome = when (reason) {
                    StopReason.VIEWER_REQUESTED -> SessionOutcome.STOPPED_BY_VIEWER
                    StopReason.PROJECTION_STOPPED_BY_SYSTEM -> SessionOutcome.PROJECTION_REVOKED_BY_OS
                    StopReason.GRACE_PERIOD_EXPIRED -> SessionOutcome.CONNECTION_LOST_TIMEOUT
                    else -> SessionOutcome.COMPLETED_BY_HOST
                }
                stopCaptureAndTransportLocked(reason, outcome)
                val nextStatus = if (signalingClient.isConnected.value && isViewerAuthenticated) {
                    HostWireStatus.ONLINE_IDLE
                } else {
                    HostWireStatus.TERMINATED
                }
                broadcastHostStatus(nextStatus, "Screen sharing stopped")
                updateUiStateFromMachine("Screen sharing stopped.")
            }
        }
    }

    private fun startPipelineLocked(resultCode: Int, data: Intent, generationId: Long) {
        val settings = _uiState.value.settings
        val sessionId = activeSessionId ?: crypto.generateRandomToken(12).also { activeSessionId = it }
        activeSessionStartMs = System.currentTimeMillis()

        val observerResult = webRtcTransport.createSession(
            settings = settings,
            ephemeralTurnPassword = null,
            transportCallbacks = object : WebRtcTransportCallbacks {
                override fun onLocalOfferCreated(sdp: SessionDescription) {
                    if (stateMachine.currentGeneration() != generationId) return
                    signalingClient.sendTyped(
                        type = WireMessageType.WEBRTC_OFFER,
                        payload = WebRtcSdpPayload(sessionId, sdp.type.canonicalForm(), sdp.description),
                        sessionId = sessionId
                    )
                }

                override fun onLocalIceCandidate(candidate: IceCandidate) {
                    if (stateMachine.currentGeneration() != generationId) return
                    signalingClient.sendTyped(
                        type = WireMessageType.WEBRTC_ICE_CANDIDATE,
                        payload = WebRtcIceCandidatePayload(
                            sessionId = sessionId,
                            sdpMid = candidate.sdpMid,
                            sdpMLineIndex = candidate.sdpMLineIndex,
                            candidate = candidate.sdp
                        ),
                        sessionId = sessionId
                    )
                }

                override fun onIceConnectionStateChanged(state: PeerConnection.IceConnectionState) {
                    if (stateMachine.currentGeneration() != generationId) return
                    _uiState.update {
                        it.copy(diagnostics = it.diagnostics.copy(iceConnectionState = state.name))
                    }
                    when (state) {
                        PeerConnection.IceConnectionState.DISCONNECTED,
                        PeerConnection.IceConnectionState.FAILED -> handleTemporaryNetworkLoss(generationId)
                        PeerConnection.IceConnectionState.CONNECTED,
                        PeerConnection.IceConnectionState.COMPLETED -> handleTransportRestored(generationId)
                        else -> Unit
                    }
                }

                override fun onStatsUpdated(bitrateKbps: Int, fps: Int) {
                    if (stateMachine.currentGeneration() != generationId) return
                    _uiState.update {
                        it.copy(
                            diagnostics = it.diagnostics.copy(
                                currentBitrateKbps = bitrateKbps,
                                currentFps = fps
                            )
                        )
                    }
                }

                override fun onTransportError(message: String) {
                    logger.error("WebRTC", message)
                    _uiState.update {
                        it.copy(diagnostics = it.diagnostics.copy(lastErrorMessage = message))
                    }
                }
            }
        )

        if (observerResult.isFailure) {
            val err = observerResult.exceptionOrNull()?.message ?: "WebRTC initialization failed"
            stateMachine.dispatch(SessionEvent.CaptureInitFailed, isPaired = true)
            stopCaptureAndTransportLocked(StopReason.FATAL_ERROR, SessionOutcome.UNAVAILABLE_ERROR)
            updateUiStateFromMachine(err)
            return
        }

        val captureResult = captureEngine.startCapture(
            resultCode = resultCode,
            resultData = data,
            targetMaxWidth = settings.qualityPreset.maxWidth,
            targetMaxHeight = settings.qualityPreset.maxHeight,
            targetFps = settings.targetFps,
            observer = observerResult.getOrThrow(),
            captureCallbacks = object : CaptureCallbacks {
                override fun onCaptureStarted(
                    width: Int,
                    height: Int,
                    rotationDegrees: Int,
                    fps: Int,
                    capabilities: H264EncoderCapabilities?
                ) {
                    scope.launch {
                        transitionMutex.withLock {
                            if (stateMachine.currentGeneration() != generationId) return@withLock
                            stateMachine.dispatch(SessionEvent.CaptureInitialized, isPaired = true)
                            _uiState.update {
                                it.copy(
                                    sessionState = stateMachine.currentState(),
                                    diagnostics = it.diagnostics.copy(
                                        sessionState = stateMachine.currentState(),
                                        currentWidth = width,
                                        currentHeight = height,
                                        currentFps = fps,
                                        encoderName = capabilities?.codecName ?: "H.264",
                                        hardwareAccelerated = capabilities?.hardwareAccelerated ?: false
                                    ),
                                    statusMessage = "Sharing visual screen only."
                                )
                            }
                            signalingClient.sendTyped(
                                type = WireMessageType.STREAM_METADATA,
                                payload = StreamMetadataPayload(
                                    sessionId = sessionId,
                                    width = width,
                                    height = height,
                                    rotationDegrees = rotationDegrees,
                                    targetFps = fps,
                                    maxBitrateKbps = settings.qualityPreset.maxBitrateKbps
                                ),
                                sessionId = sessionId
                            )
                            broadcastHostStatus(HostWireStatus.SHARING, "Live screen share started")
                            webRtcTransport.createAndSendOffer(iceRestart = false)
                        }
                    }
                }

                override fun onDisplayConfigurationChanged(width: Int, height: Int, rotationDegrees: Int) {
                    if (stateMachine.currentGeneration() != generationId) return
                    _uiState.update {
                        it.copy(diagnostics = it.diagnostics.copy(currentWidth = width, currentHeight = height))
                    }
                    signalingClient.sendTyped(
                        type = WireMessageType.STREAM_METADATA,
                        payload = StreamMetadataPayload(
                            sessionId = sessionId,
                            width = width,
                            height = height,
                            rotationDegrees = rotationDegrees,
                            targetFps = settings.targetFps,
                            maxBitrateKbps = settings.qualityPreset.maxBitrateKbps
                        ),
                        sessionId = sessionId
                    )
                }

                override fun onScreenAvailabilityChanged(available: Boolean, reason: String?) {
                    scope.launch {
                        transitionMutex.withLock {
                            if (stateMachine.currentGeneration() != generationId) return@withLock
                            if (!available && stateMachine.currentState() == SessionState.SHARING) {
                                stateMachine.dispatch(SessionEvent.ScreenOrDisplayUnavailable, isPaired = true)
                                webRtcTransport.setVideoTrackEnabled(false)
                                broadcastHostStatus(HostWireStatus.UNAVAILABLE, reason ?: "Host screen unavailable")
                                updateUiStateFromMachine(reason ?: "Screen unavailable while locked.")
                            } else if (available && stateMachine.currentState() == SessionState.UNAVAILABLE) {
                                stateMachine.dispatch(SessionEvent.ScreenRestoredAvailable, isPaired = true)
                                broadcastHostStatus(HostWireStatus.PAUSED, "Device unlocked; Host must resume sharing")
                                updateUiStateFromMachine("Device unlocked. Tap Resume Sharing to continue.")
                            }
                        }
                    }
                }

                override fun onProjectionTerminatedBySystem() {
                    scope.launch {
                        transitionMutex.withLock {
                            if (stateMachine.currentGeneration() != generationId) return@withLock
                            stopCaptureAndTransportLocked(
                                StopReason.PROJECTION_STOPPED_BY_SYSTEM,
                                SessionOutcome.PROJECTION_REVOKED_BY_OS
                            )
                            broadcastHostStatus(HostWireStatus.TERMINATED, "Android terminated screen capture")
                            updateUiStateFromMachine("Android stopped screen capture. Start a new session to share again.")
                        }
                    }
                }

                override fun onCaptureError(message: String) {
                    scope.launch {
                        transitionMutex.withLock {
                            if (stateMachine.currentGeneration() != generationId) return@withLock
                            stopCaptureAndTransportLocked(StopReason.FATAL_ERROR, SessionOutcome.UNAVAILABLE_ERROR)
                            updateUiStateFromMachine("Capture error: $message")
                        }
                    }
                }
            }
        )

        if (captureResult.isFailure) {
            val err = captureResult.exceptionOrNull()?.message ?: "Unable to start screen capture"
            stateMachine.dispatch(SessionEvent.CaptureInitFailed, isPaired = true)
            stopCaptureAndTransportLocked(StopReason.FATAL_ERROR, SessionOutcome.UNAVAILABLE_ERROR)
            updateUiStateFromMachine(err)
        }
    }

    private fun stopCaptureAndTransportLocked(reason: StopReason, outcome: SessionOutcome) {
        gracePeriodJob?.cancel()
        gracePeriodJob = null
        connectTimeoutJob?.cancel()
        connectTimeoutJob = null

        val wasCaptureSession = stateMachine.isCaptureActiveOrPending()
        if (wasCaptureSession) {
            stateMachine.dispatch(SessionEvent.StopRequested, isPaired = _uiState.value.pairedViewer != null)
        }

        captureEngine.stopCapture()
        webRtcTransport.closeSession()
        ScreenShareForegroundService.stopService(context)

        if (activeSessionStartMs > 0L) {
            recordHistoryIfNeeded(outcome)
        }
        activeSessionId = null
        activeSessionStartMs = 0L

        if (stateMachine.currentState() == SessionState.STOPPING) {
            stateMachine.dispatch(SessionEvent.CleanupCompleted, isPaired = _uiState.value.pairedViewer != null)
        }
        if (stateMachine.currentState() == SessionState.TERMINATED) {
            stateMachine.dispatch(
                SessionEvent.CleanupCompleted,
                isPaired = _uiState.value.pairedViewer != null && reason != StopReason.PAIRING_REVOKED
            )
        }
        if (isViewerAuthenticated && signalingClient.isConnected.value && reason != StopReason.PAIRING_REVOKED) {
            stateMachine.dispatch(SessionEvent.PeerAuthenticated, isPaired = true)
        }
    }

    private fun handleTemporaryNetworkLoss(generationId: Long) {
        scope.launch {
            transitionMutex.withLock {
                if (stateMachine.currentGeneration() != generationId) return@withLock
                val current = stateMachine.currentState()
                if (current != SessionState.SHARING && current != SessionState.PAUSED) return@withLock

                stateMachine.dispatch(SessionEvent.NetworkInterrupted, isPaired = true)
                broadcastHostStatus(HostWireStatus.RECONNECTING, "Network interrupted; attempting recovery")
                updateUiStateFromMachine("Connection interrupted. Waiting up to ${_uiState.value.settings.reconnectionGracePeriodSec}s to recover...")

                gracePeriodJob?.cancel()
                val graceSec = _uiState.value.settings.reconnectionGracePeriodSec.coerceIn(5, 60)
                gracePeriodJob = scope.launch {
                    delay(graceSec * 1000L)
                    transitionMutex.withLock {
                        if (stateMachine.currentGeneration() == generationId &&
                            stateMachine.currentState() == SessionState.RECONNECTING
                        ) {
                            stopCaptureAndTransportLocked(
                                StopReason.GRACE_PERIOD_EXPIRED,
                                SessionOutcome.CONNECTION_LOST_TIMEOUT
                            )
                            broadcastHostStatus(HostWireStatus.UNAVAILABLE, "Reconnection grace period expired")
                            updateUiStateFromMachine("Viewer did not reconnect within grace period. Capture stopped.")
                        }
                    }
                }
            }
        }
    }

    private fun handleTransportRestored(generationId: Long) {
        scope.launch {
            transitionMutex.withLock {
                if (stateMachine.currentGeneration() != generationId) return@withLock
                if (stateMachine.currentState() == SessionState.RECONNECTING) {
                    gracePeriodJob?.cancel()
                    gracePeriodJob = null
                    stateMachine.dispatch(SessionEvent.ReconnectSucceeded, isPaired = true)
                    broadcastHostStatus(HostWireStatus.SHARING, "Connection restored")
                    updateUiStateFromMachine("Connection restored. Sharing screen.")
                }
            }
        }
    }

    private suspend fun handleSignalingEvent(event: SignalingEvent) {
        when (event) {
            is SignalingEvent.Connected -> {
                _uiState.update {
                    it.copy(diagnostics = it.diagnostics.copy(signalingConnected = true, lastErrorMessage = null))
                }
                broadcastHostStatus(HostWireStatus.fromSessionState(stateMachine.currentState()))
            }

            is SignalingEvent.Disconnected -> {
                _uiState.update {
                    it.copy(diagnostics = it.diagnostics.copy(signalingConnected = false))
                }
                if (stateMachine.isCaptureActiveOrPending()) {
                    handleTemporaryNetworkLoss(stateMachine.currentGeneration())
                }
            }

            is SignalingEvent.Failure -> {
                _uiState.update {
                    it.copy(
                        diagnostics = it.diagnostics.copy(
                            signalingConnected = false,
                            lastErrorMessage = event.message
                        )
                    )
                }
            }

            is SignalingEvent.RetriesExhausted -> {
                transitionMutex.withLock {
                    if (stateMachine.isCaptureActiveOrPending()) {
                        stopCaptureAndTransportLocked(
                            StopReason.GRACE_PERIOD_EXPIRED,
                            SessionOutcome.CONNECTION_LOST_TIMEOUT
                        )
                    } else {
                        stateMachine.dispatch(SessionEvent.NetworkInterrupted, isPaired = _uiState.value.pairedViewer != null)
                    }
                    updateUiStateFromMachine("Signaling server unreachable after bounded retries.")
                }
            }

            is SignalingEvent.EnvelopeReceived -> handleWireEnvelope(event.envelope)
        }
    }

    private suspend fun handleWireEnvelope(envelope: WireEnvelope) {
        when (envelope.type) {
            WireMessageType.PAIR_REQUEST -> handlePairRequest(envelope)
            WireMessageType.AUTH_HELLO -> handleAuthHello(envelope)
            WireMessageType.AUTH_VERIFY -> handleAuthVerify(envelope)
            WireMessageType.SESSION_REQUEST -> handleSessionRequest(envelope)
            WireMessageType.WEBRTC_ANSWER -> handleWebRtcAnswer(envelope)
            WireMessageType.WEBRTC_ICE_CANDIDATE -> handleIceCandidate(envelope)
            WireMessageType.SESSION_STOP -> stopSharing(StopReason.VIEWER_REQUESTED)
            WireMessageType.HEARTBEAT -> signalingClient.sendTyped(
                type = WireMessageType.HEARTBEAT_ACK,
                payload = json.decodeFromString<com.hostscreenshare.network.HeartbeatPayload>(envelope.payloadJson)
            )
            else -> Unit
        }
    }

    private fun handlePairRequest(envelope: WireEnvelope) {
        val payload = runCatching {
            json.decodeFromString<PairRequestPayload>(envelope.payloadJson)
        }.getOrNull() ?: return

        val validation = pairingValidator.validateIncomingRequest(
            requestId = envelope.messageId,
            challengeId = payload.challengeId,
            submittedCode = payload.pairingCode,
            viewerDisplayName = payload.viewerDisplayName,
            viewerPublicKeyBase64 = payload.viewerPublicKeyBase64,
            viewerSignatureBase64 = payload.signatureBase64
        )

        when (validation) {
            is PairingValidationResult.Valid -> {
                challengeCountdownJob?.cancel()
                _uiState.update {
                    it.copy(
                        pendingPairingRequest = validation.request,
                        pairingError = null
                    )
                }
                logger.info("Pairing", "Valid pairing request awaiting Host approval")
            }
            is PairingValidationResult.Rejected -> {
                val msg = when (validation.reason) {
                    PairingFailureReason.RATE_LIMITED -> "Too many failed pairing attempts. Locked temporarily."
                    PairingFailureReason.CHALLENGE_EXPIRED -> "Pairing code expired. Generate a new code."
                    PairingFailureReason.INVALID_CODE -> "Invalid pairing code (${validation.remainingAttempts} attempts left)."
                    PairingFailureReason.INVALID_SIGNATURE -> "Viewer signature verification failed."
                    else -> "Pairing request rejected (${validation.reason.name})."
                }
                _uiState.update {
                    it.copy(
                        pairingError = msg,
                        pairingLockoutRemainingSec = pairingValidator.lockoutRemainingSeconds()
                    )
                }
                signalingClient.sendTyped(
                    type = WireMessageType.ERROR,
                    payload = ErrorPayload(code = validation.reason.name, message = msg, recoverable = validation.remainingAttempts > 0)
                )
            }
        }
    }

    private fun handleAuthHello(envelope: WireEnvelope) {
        val paired = _uiState.value.pairedViewer
        val hello = runCatching { json.decodeFromString<AuthHelloPayload>(envelope.payloadJson) }.getOrNull() ?: return

        if (paired == null || paired.status != ViewerPairingStatus.ACTIVE || paired.keyFingerprint != hello.viewerFingerprint) {
            signalingClient.sendTyped(
                type = WireMessageType.AUTH_RESULT,
                payload = AuthResultPayload(
                    authenticated = false,
                    hostState = HostWireStatus.OFFLINE,
                    reason = "Unknown or revoked Viewer identity"
                )
            )
            logger.warn("Auth", "Rejected AUTH_HELLO from unrecognized or revoked viewer")
            return
        }

        val serverNonce = crypto.generateRandomToken(24)
        pendingAuthChallengeNonce = serverNonce
        pendingAuthViewerClientNonce = hello.clientNonce
        pendingAuthExpiresAtMs = System.currentTimeMillis() + 30_000L

        signalingClient.sendTyped(
            type = WireMessageType.AUTH_CHALLENGE,
            payload = AuthChallengePayload(
                serverNonce = serverNonce,
                clientNonce = hello.clientNonce,
                hostFingerprint = _uiState.value.hostFingerprint,
                expiresAtEpochMs = pendingAuthExpiresAtMs
            )
        )
    }

    private suspend fun handleAuthVerify(envelope: WireEnvelope) {
        val paired = _uiState.value.pairedViewer ?: return
        val verify = runCatching { json.decodeFromString<AuthVerifyPayload>(envelope.payloadJson) }.getOrNull() ?: return

        val nonce = pendingAuthChallengeNonce
        val clientNonce = pendingAuthViewerClientNonce
        val now = System.currentTimeMillis()

        val transcript = "HSS-AUTH-V1|$nonce|$clientNonce|${_uiState.value.hostFingerprint}|${paired.keyFingerprint}"
            .toByteArray(StandardCharsets.UTF_8)

        val valid = nonce != null &&
            clientNonce != null &&
            now <= pendingAuthExpiresAtMs &&
            verify.serverNonce == nonce &&
            verify.clientNonce == clientNonce &&
            verify.viewerFingerprint == paired.keyFingerprint &&
            crypto.verifySignature(paired.publicKeyBase64, transcript, verify.signatureBase64)

        pendingAuthChallengeNonce = null
        pendingAuthViewerClientNonce = null

        if (!valid) {
            isViewerAuthenticated = false
            signalingClient.sendTyped(
                type = WireMessageType.AUTH_RESULT,
                payload = AuthResultPayload(
                    authenticated = false,
                    hostState = HostWireStatus.fromSessionState(stateMachine.currentState()),
                    reason = "Viewer cryptographic authentication failed"
                )
            )
            logger.warn("Auth", "AUTH_VERIFY failed signature/nonce check")
            return
        }

        transitionMutex.withLock {
            isViewerAuthenticated = true
            connectTimeoutJob?.cancel()
            val updatedViewer = paired.copy(lastConnectedEpochMs = now)
            storage.savePairedViewer(updatedViewer)
            stateMachine.dispatch(SessionEvent.PeerAuthenticated, isPaired = true)
            val sessionToken = crypto.generateRandomToken(24)
            signalingClient.sendTyped(
                type = WireMessageType.AUTH_RESULT,
                payload = AuthResultPayload(
                    authenticated = true,
                    sessionToken = sessionToken,
                    hostState = HostWireStatus.fromSessionState(stateMachine.currentState())
                )
            )
            _uiState.update {
                it.copy(
                    sessionState = stateMachine.currentState(),
                    pairedViewer = updatedViewer,
                    diagnostics = it.diagnostics.copy(
                        sessionState = stateMachine.currentState(),
                        lastConnectedAtEpochMs = now
                    ),
                    statusMessage = "${updatedViewer.displayName} authenticated and ready."
                )
            }
            logger.info("Auth", "Authenticated paired viewer=${updatedViewer.keyFingerprint}")
        }
    }

    private suspend fun handleSessionRequest(envelope: WireEnvelope) {
        if (!isViewerAuthenticated) {
            signalingClient.sendTyped(
                type = WireMessageType.ERROR,
                payload = ErrorPayload("UNAUTHENTICATED", "Authenticate before requesting screen share.", false)
            )
            return
        }
        val req = runCatching { json.decodeFromString<SessionRequestPayload>(envelope.payloadJson) }.getOrNull() ?: return
        transitionMutex.withLock {
            val res = stateMachine.dispatch(SessionEvent.ViewerRequestedSession, isPaired = true)
            if (res.accepted) {
                activeSessionId = req.sessionId
                broadcastHostStatus(HostWireStatus.AWAITING_APPROVAL, "Waiting for Host approval")
                updateUiStateFromMachine("Viewer requested to view your screen. Approve or decline.")
            }
        }
    }

    private fun handleWebRtcAnswer(envelope: WireEnvelope) {
        if (!isViewerAuthenticated) return
        val answer = runCatching { json.decodeFromString<WebRtcSdpPayload>(envelope.payloadJson) }.getOrNull() ?: return
        if (answer.sessionId != activeSessionId) return
        webRtcTransport.setRemoteAnswer(answer.sdp)
    }

    private fun handleIceCandidate(envelope: WireEnvelope) {
        if (!isViewerAuthenticated) return
        val ice = runCatching { json.decodeFromString<WebRtcIceCandidatePayload>(envelope.payloadJson) }.getOrNull() ?: return
        if (ice.sessionId != activeSessionId) return
        webRtcTransport.addRemoteIceCandidate(ice.sdpMid, ice.sdpMLineIndex, ice.candidate)
    }

    private fun broadcastHostStatus(status: HostWireStatus, reason: String? = null) {
        signalingClient.sendTyped(
            type = WireMessageType.HOST_STATUS,
            payload = HostStatusPayload(status = status, reason = reason, audioIncluded = false),
            sessionId = activeSessionId
        )
    }

    private fun recordHistoryIfNeeded(outcome: SessionOutcome) {
        val viewer = _uiState.value.pairedViewer ?: return
        val start = if (activeSessionStartMs > 0L) activeSessionStartMs else System.currentTimeMillis()
        val end = System.currentTimeMillis()
        val durationSec = ((end - start) / 1000L).coerceAtLeast(0L)
        val entry = SessionHistoryEntry(
            id = crypto.generateRandomToken(8),
            viewerFingerprintShort = viewer.keyFingerprint.take(9),
            startedAtEpochMs = start,
            endedAtEpochMs = end,
            durationSec = durationSec,
            outcome = outcome
        )
        storage.appendHistory(entry)
        _uiState.update {
            it.copy(sessionHistory = storage.loadState().sessionHistory)
        }
    }

    private fun startConnectionTimeoutWatcher() {
        connectTimeoutJob?.cancel()
        val timeoutSec = _uiState.value.settings.connectionTimeoutSec.coerceIn(5, 60)
        connectTimeoutJob = scope.launch {
            delay(timeoutSec * 1000L)
            transitionMutex.withLock {
                if (stateMachine.currentState() == SessionState.CONNECTING) {
                    signalingClient.disconnect(graceful = true)
                    stateMachine.dispatch(SessionEvent.ViewerDisconnected, isPaired = true)
                    updateUiStateFromMachine("Connection timed out after ${timeoutSec}s. Check network and signaling URL.")
                }
            }
        }
    }

    private fun startChallengeExpiryWatcher() {
        challengeCountdownJob?.cancel()
        challengeCountdownJob = scope.launch {
            while (_uiState.value.activeChallenge != null) {
                delay(1_000L)
                val active = pairingValidator.getActiveChallenge()
                if (active == null && _uiState.value.activeChallenge != null) {
                    _uiState.update {
                        it.copy(
                            activeChallenge = null,
                            pairingError = "Pairing challenge expired. Generate a fresh code."
                        )
                    }
                    break
                }
            }
        }
    }

    private fun updateUiStateFromMachine(message: String?) {
        val current = stateMachine.currentState()
        _uiState.update {
            it.copy(
                sessionState = current,
                diagnostics = it.diagnostics.copy(sessionState = current),
                statusMessage = message
            )
        }
    }
}
