package com.hostscreenshare.viewer.session

import com.hostscreenshare.viewer.data.ViewerStorage
import com.hostscreenshare.viewer.domain.ActiveStreamInfo
import com.hostscreenshare.viewer.domain.HostWireStatus
import com.hostscreenshare.viewer.domain.PairedHost
import com.hostscreenshare.viewer.domain.ViewerConnectionState
import com.hostscreenshare.viewer.domain.ViewerSettings
import com.hostscreenshare.viewer.network.AuthChallengePayload
import com.hostscreenshare.viewer.network.AuthHelloPayload
import com.hostscreenshare.viewer.network.AuthResultPayload
import com.hostscreenshare.viewer.network.AuthVerifyPayload
import com.hostscreenshare.viewer.network.ErrorPayload
import com.hostscreenshare.viewer.network.HostStatusPayload
import com.hostscreenshare.viewer.network.PairRequestPayload
import com.hostscreenshare.viewer.network.PairResponsePayload
import com.hostscreenshare.viewer.network.QrPairingPayload
import com.hostscreenshare.viewer.network.SessionControlPayload
import com.hostscreenshare.viewer.network.SessionDecisionPayload
import com.hostscreenshare.viewer.network.SessionRequestPayload
import com.hostscreenshare.viewer.network.StreamMetadataPayload
import com.hostscreenshare.viewer.network.ViewerSignalingClient
import com.hostscreenshare.viewer.network.ViewerSignalingEvent
import com.hostscreenshare.viewer.network.ViewerWebRtcCallbacks
import com.hostscreenshare.viewer.network.ViewerWebRtcReceiver
import com.hostscreenshare.viewer.network.WebRtcIceCandidatePayload
import com.hostscreenshare.viewer.network.WebRtcSdpPayload
import com.hostscreenshare.viewer.network.WireEnvelope
import com.hostscreenshare.viewer.network.WireMessageType
import com.hostscreenshare.viewer.security.ViewerCryptoProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack
import java.nio.charset.StandardCharsets

data class ViewerUiState(
    val connectionState: ViewerConnectionState = ViewerConnectionState.UNPAIRED,
    val hostWireStatus: HostWireStatus = HostWireStatus.OFFLINE,
    val viewerFingerprint: String = "",
    val pairedHost: PairedHost? = null,
    val settings: ViewerSettings = ViewerSettings(),
    val streamInfo: ActiveStreamInfo = ActiveStreamInfo(),
    val statusDetail: String = "Pair with a Host device to begin.",
    val errorBanner: String? = null
)

class ViewerSessionManager(
    private val scope: CoroutineScope,
    private val crypto: ViewerCryptoProvider,
    private val storage: ViewerStorage,
    private val signaling: ViewerSignalingClient,
    val webRtcReceiver: ViewerWebRtcReceiver
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val initial = storage.load()

    private val _uiState = MutableStateFlow(
        ViewerUiState(
            connectionState = if (initial.pairedHost != null) ViewerConnectionState.DISCONNECTED else ViewerConnectionState.UNPAIRED,
            viewerFingerprint = crypto.computeFingerprint(crypto.getOrCreateIdentityPublicKeyBase64()),
            pairedHost = initial.pairedHost,
            settings = initial.settings,
            statusDetail = if (initial.pairedHost != null) "Paired with ${initial.pairedHost.hostDisplayName}. Tap Connect." else "Pair with a Host device to begin."
        )
    )
    val uiState: StateFlow<ViewerUiState> = _uiState.asStateFlow()

    private var pendingPairChallenge: QrPairingPayload? = null
    private var pendingClientNonce: String? = null
    private var activeSessionId: String? = null
    private var lastHostActivityMs: Long = 0L
    private var hostWatchdogJob: Job? = null

    init {
        scope.launch {
            signaling.events.collect { handleSignalingEvent(it) }
        }
    }

    fun updateSettings(next: ViewerSettings) {
        storage.saveSettings(next)
        _uiState.update { it.copy(settings = next) }
    }

    fun submitPairingFromQrJson(qrJson: String) {
        val parsed = runCatching { json.decodeFromString<QrPairingPayload>(qrJson.trim()) }.getOrNull()
        if (parsed == null) {
            _uiState.update { it.copy(errorBanner = "Invalid QR pairing payload JSON.") }
            return
        }
        submitPairingFields(
            signalingUrl = parsed.signalingUrl,
            challengeId = parsed.challengeId,
            pairingCode = parsed.code,
            hostPublicKeyBase64 = parsed.hostPubKey,
            expiresAt = parsed.expiresAt
        )
    }

    fun submitPairingFields(
        signalingUrl: String,
        challengeId: String,
        pairingCode: String,
        hostPublicKeyBase64: String,
        expiresAt: Long = System.currentTimeMillis() + 120_000L
    ) {
        val urlRes = ViewerSignalingClient.validateUrl(signalingUrl)
        if (urlRes.isFailure) {
            _uiState.update { it.copy(errorBanner = urlRes.exceptionOrNull()?.message) }
            return
        }
        val payload = QrPairingPayload(
            v = 1,
            challengeId = challengeId.trim(),
            code = pairingCode.trim(),
            hostPubKey = hostPublicKeyBase64.trim(),
            signalingUrl = signalingUrl.trim(),
            expiresAt = expiresAt
        )
        pendingPairChallenge = payload
        _uiState.update {
            it.copy(
                connectionState = ViewerConnectionState.CONNECTING,
                errorBanner = null,
                statusDetail = "Connecting to Host signaling to submit pairing request..."
            )
        }
        signaling.connect(payload.signalingUrl, crypto.computeFingerprint(payload.hostPubKey), "viewer")
    }

    fun connectToPairedHost() {
        val host = _uiState.value.pairedHost ?: return
        _uiState.update {
            it.copy(
                connectionState = ViewerConnectionState.CONNECTING,
                errorBanner = null,
                statusDetail = "Connecting to ${host.hostDisplayName}..."
            )
        }
        signaling.connect(host.signalingUrl, host.hostFingerprint, "viewer")
    }

    fun requestScreenView() {
        if (_uiState.value.connectionState != ViewerConnectionState.CONNECTED) return
        val sessionId = crypto.generateRandomToken(12)
        activeSessionId = sessionId

        val startRes = webRtcReceiver.startSession(_uiState.value.settings, object : ViewerWebRtcCallbacks {
            override fun onLocalAnswerCreated(sdp: SessionDescription) {
                signaling.sendTyped(
                    WireMessageType.WEBRTC_ANSWER,
                    WebRtcSdpPayload(sessionId, sdp.type.canonicalForm(), sdp.description),
                    sessionId = sessionId
                )
            }
            override fun onLocalIceCandidate(candidate: IceCandidate) {
                signaling.sendTyped(
                    WireMessageType.WEBRTC_ICE_CANDIDATE,
                    WebRtcIceCandidatePayload(sessionId, candidate.sdpMid, candidate.sdpMLineIndex, candidate.sdp),
                    sessionId = sessionId
                )
            }
            override fun onIceConnectionStateChanged(state: PeerConnection.IceConnectionState) {
                if (state == PeerConnection.IceConnectionState.DISCONNECTED || state == PeerConnection.IceConnectionState.FAILED) {
                    _uiState.update {
                        it.copy(
                            connectionState = ViewerConnectionState.RECONNECTING,
                            statusDetail = "Media transport interrupted. Waiting for Host recovery..."
                        )
                    }
                }
            }
            override fun onVideoTrackReady(track: VideoTrack) = Unit
            override fun onReceiverError(message: String) {
                _uiState.update { it.copy(errorBanner = message) }
            }
        })

        if (startRes.isFailure) {
            _uiState.update { it.copy(errorBanner = startRes.exceptionOrNull()?.message) }
            return
        }

        _uiState.update {
            it.copy(
                connectionState = ViewerConnectionState.REQUESTING_VIEW,
                statusDetail = "Waiting for Host approval..."
            )
        }
        signaling.sendTyped(
            WireMessageType.SESSION_REQUEST,
            SessionRequestPayload(sessionId = sessionId, requestedAtEpochMs = System.currentTimeMillis()),
            sessionId = sessionId
        )
    }

    fun stopViewing() {
        val sid = activeSessionId ?: ""
        signaling.sendTyped(
            WireMessageType.SESSION_STOP,
            SessionControlPayload(sid, "Stopped by Viewer"),
            sessionId = sid
        )
        webRtcReceiver.closeSession()
        activeSessionId = null
        _uiState.update {
            it.copy(
                connectionState = ViewerConnectionState.CONNECTED,
                hostWireStatus = HostWireStatus.ONLINE_IDLE,
                statusDetail = "Stopped viewing. Host remains online and idle."
            )
        }
    }

    fun disconnectHost() {
        hostWatchdogJob?.cancel()
        webRtcReceiver.closeSession()
        signaling.disconnect(graceful = true)
        activeSessionId = null
        val isPaired = _uiState.value.pairedHost != null
        _uiState.update {
            it.copy(
                connectionState = if (isPaired) ViewerConnectionState.DISCONNECTED else ViewerConnectionState.UNPAIRED,
                hostWireStatus = HostWireStatus.OFFLINE,
                statusDetail = if (isPaired) "Disconnected from Host." else "Pair with a Host device to begin."
            )
        }
    }

    fun unpairHost() {
        disconnectHost()
        storage.clearAll()
        _uiState.update {
            it.copy(
                connectionState = ViewerConnectionState.UNPAIRED,
                pairedHost = null,
                hostWireStatus = HostWireStatus.OFFLINE,
                statusDetail = "Forgot paired Host credentials."
            )
        }
    }

    private fun handleSignalingEvent(event: ViewerSignalingEvent) {
        when (event) {
            is ViewerSignalingEvent.Connected -> {
                lastHostActivityMs = System.currentTimeMillis()
                startHostWatchdog()
                val pair = pendingPairChallenge
                if (pair != null) {
                    sendPairRequest(pair)
                } else {
                    sendAuthHello()
                }
            }
            is ViewerSignalingEvent.Disconnected -> {
                hostWatchdogJob?.cancel()
                webRtcReceiver.closeSession()
                _uiState.update {
                    it.copy(
                        connectionState = if (it.pairedHost != null) ViewerConnectionState.HOST_UNAVAILABLE else ViewerConnectionState.UNPAIRED,
                        hostWireStatus = HostWireStatus.OFFLINE,
                        statusDetail = "Host unreachable or disconnected."
                    )
                }
            }
            is ViewerSignalingEvent.Failure -> {
                _uiState.update { it.copy(errorBanner = event.message) }
            }
            is ViewerSignalingEvent.RetriesExhausted -> {
                webRtcReceiver.closeSession()
                _uiState.update {
                    it.copy(
                        connectionState = ViewerConnectionState.HOST_UNAVAILABLE,
                        hostWireStatus = HostWireStatus.OFFLINE,
                        statusDetail = "Host unavailable after connection timeout."
                    )
                }
            }
            is ViewerSignalingEvent.EnvelopeReceived -> {
                lastHostActivityMs = System.currentTimeMillis()
                handleEnvelope(event.envelope)
            }
        }
    }

    private fun sendPairRequest(pair: QrPairingPayload) {
        val viewerPub = crypto.getOrCreateIdentityPublicKeyBase64()
        val normCode = pair.code.uppercase().replace("-", "").replace(" ", "").trim()
        val transcript = "HSS-PAIR-V1|${pair.challengeId}|$normCode|${pair.hostPubKey}|$viewerPub"
            .toByteArray(StandardCharsets.UTF_8)
        val sig = crypto.signPayload(transcript)

        signaling.sendTyped(
            WireMessageType.PAIR_REQUEST,
            PairRequestPayload(
                challengeId = pair.challengeId,
                pairingCode = pair.code,
                viewerDisplayName = _uiState.value.settings.viewerDisplayName,
                viewerPublicKeyBase64 = viewerPub,
                signatureBase64 = sig
            )
        )
        _uiState.update { it.copy(statusDetail = "Waiting for Host owner to approve pairing...") }
    }

    private fun sendAuthHello() {
        val host = _uiState.value.pairedHost ?: return
        val nonce = crypto.generateRandomToken(20)
        pendingClientNonce = nonce
        _uiState.update { it.copy(connectionState = ViewerConnectionState.AUTHENTICATING) }
        signaling.sendTyped(
            WireMessageType.AUTH_HELLO,
            AuthHelloPayload(
                viewerFingerprint = _uiState.value.viewerFingerprint,
                viewerDisplayName = _uiState.value.settings.viewerDisplayName,
                clientNonce = nonce
            )
        )
    }

    private fun handleEnvelope(envelope: WireEnvelope) {
        when (envelope.type) {
            WireMessageType.PAIR_RESPONSE -> handlePairResponse(envelope)
            WireMessageType.AUTH_CHALLENGE -> handleAuthChallenge(envelope)
            WireMessageType.AUTH_RESULT -> handleAuthResult(envelope)
            WireMessageType.HOST_STATUS -> handleHostStatus(envelope)
            WireMessageType.SESSION_DECISION -> handleSessionDecision(envelope)
            WireMessageType.STREAM_METADATA -> handleStreamMetadata(envelope)
            WireMessageType.WEBRTC_OFFER -> handleOffer(envelope)
            WireMessageType.WEBRTC_ICE_CANDIDATE -> handleIce(envelope)
            WireMessageType.SESSION_PAUSE -> applyHostWireStatus(HostWireStatus.PAUSED, "Screen sharing paused by Host.")
            WireMessageType.SESSION_RESUME -> applyHostWireStatus(HostWireStatus.SHARING, "Screen sharing active (visual only).")
            WireMessageType.SESSION_STOP -> {
                webRtcReceiver.closeSession()
                applyHostWireStatus(HostWireStatus.TERMINATED, "Session stopped by Host.")
            }
            WireMessageType.ERROR -> {
                val err = runCatching { json.decodeFromString<ErrorPayload>(envelope.payloadJson) }.getOrNull()
                if (err != null) {
                    _uiState.update { it.copy(errorBanner = err.message) }
                }
            }
            else -> Unit
        }
    }

    private fun handlePairResponse(envelope: WireEnvelope) {
        val pending = pendingPairChallenge ?: return
        val resp = runCatching { json.decodeFromString<PairResponsePayload>(envelope.payloadJson) }.getOrNull() ?: return
        if (resp.challengeId != pending.challengeId) return
        pendingPairChallenge = null

        if (!resp.approved || resp.signatureBase64 == null) {
            _uiState.update {
                it.copy(
                    connectionState = ViewerConnectionState.UNPAIRED,
                    errorBanner = resp.rejectionReason ?: "Host rejected pairing."
                )
            }
            signaling.disconnect(graceful = true)
            return
        }

        val ackTranscript = "HSS-PAIR-ACK|${resp.challengeId}|${_uiState.value.viewerFingerprint}|${resp.hostFingerprint}"
            .toByteArray(StandardCharsets.UTF_8)
        if (!crypto.verifySignature(pending.hostPubKey, ackTranscript, resp.signatureBase64)) {
            _uiState.update { it.copy(errorBanner = "Host pairing signature verification failed.") }
            signaling.disconnect(graceful = true)
            return
        }

        val pairedHost = PairedHost(
            hostDisplayName = resp.hostDisplayName,
            hostPublicKeyBase64 = pending.hostPubKey,
            hostFingerprint = resp.hostFingerprint,
            signalingUrl = pending.signalingUrl,
            pairedAtEpochMs = System.currentTimeMillis()
        )
        storage.savePairedHost(pairedHost)
        _uiState.update {
            it.copy(
                pairedHost = pairedHost,
                connectionState = ViewerConnectionState.DISCONNECTED,
                statusDetail = "Paired with ${pairedHost.hostDisplayName}. Tap Connect to authenticate."
            )
        }
        // Proceed straight to mutual auth on the open socket
        sendAuthHello()
    }

    private fun handleAuthChallenge(envelope: WireEnvelope) {
        val host = _uiState.value.pairedHost ?: return
        val challenge = runCatching { json.decodeFromString<AuthChallengePayload>(envelope.payloadJson) }.getOrNull() ?: return
        if (challenge.clientNonce != pendingClientNonce || challenge.hostFingerprint != host.hostFingerprint) return
        val transcript = "HSS-AUTH-V1|${challenge.serverNonce}|${challenge.clientNonce}|${host.hostFingerprint}|${_uiState.value.viewerFingerprint}"
            .toByteArray(StandardCharsets.UTF_8)
        val sig = crypto.signPayload(transcript)
        signaling.sendTyped(
            WireMessageType.AUTH_VERIFY,
            AuthVerifyPayload(
                viewerFingerprint = _uiState.value.viewerFingerprint,
                serverNonce = challenge.serverNonce,
                clientNonce = challenge.clientNonce,
                signatureBase64 = sig
            )
        )
    }

    private fun handleAuthResult(envelope: WireEnvelope) {
        val res = runCatching { json.decodeFromString<AuthResultPayload>(envelope.payloadJson) }.getOrNull() ?: return
        if (!res.authenticated) {
            _uiState.update {
                it.copy(
                    connectionState = ViewerConnectionState.HOST_UNAVAILABLE,
                    errorBanner = res.reason ?: "Host rejected authentication (pairing may be revoked)."
                )
            }
            signaling.disconnect(graceful = true)
            return
        }
        applyHostWireStatus(res.hostState, "Authenticated with Host.")
    }

    private fun handleHostStatus(envelope: WireEnvelope) {
        val st = runCatching { json.decodeFromString<HostStatusPayload>(envelope.payloadJson) }.getOrNull() ?: return
        applyHostWireStatus(st.status, st.reason)
    }

    private fun applyHostWireStatus(status: HostWireStatus, reason: String?) {
        val nextConn = when (status) {
            HostWireStatus.OFFLINE, HostWireStatus.UNAVAILABLE -> {
                webRtcReceiver.closeSession()
                ViewerConnectionState.HOST_UNAVAILABLE
            }
            HostWireStatus.ONLINE_IDLE, HostWireStatus.TERMINATED -> {
                webRtcReceiver.closeSession()
                ViewerConnectionState.CONNECTED
            }
            HostWireStatus.CONNECTING -> ViewerConnectionState.CONNECTING
            HostWireStatus.AWAITING_APPROVAL, HostWireStatus.PERMISSION_PENDING -> ViewerConnectionState.REQUESTING_VIEW
            HostWireStatus.SHARING -> ViewerConnectionState.VIEWING
            HostWireStatus.PAUSED -> ViewerConnectionState.HOST_PAUSED
            HostWireStatus.RECONNECTING -> ViewerConnectionState.RECONNECTING
        }
        _uiState.update {
            it.copy(
                hostWireStatus = status,
                connectionState = nextConn,
                statusDetail = reason ?: "Host state: ${status.name}"
            )
        }
    }

    private fun handleSessionDecision(envelope: WireEnvelope) {
        val dec = runCatching { json.decodeFromString<SessionDecisionPayload>(envelope.payloadJson) }.getOrNull() ?: return
        if (!dec.approved) {
            webRtcReceiver.closeSession()
            _uiState.update {
                it.copy(
                    connectionState = ViewerConnectionState.CONNECTED,
                    statusDetail = dec.reason ?: "Host declined view request."
                )
            }
        }
    }

    private fun handleStreamMetadata(envelope: WireEnvelope) {
        val meta = runCatching { json.decodeFromString<StreamMetadataPayload>(envelope.payloadJson) }.getOrNull() ?: return
        _uiState.update {
            it.copy(
                streamInfo = ActiveStreamInfo(
                    width = meta.width,
                    height = meta.height,
                    rotationDegrees = meta.rotationDegrees,
                    targetFps = meta.targetFps,
                    codec = meta.codec
                )
            )
        }
    }

    private fun handleOffer(envelope: WireEnvelope) {
        val offer = runCatching { json.decodeFromString<WebRtcSdpPayload>(envelope.payloadJson) }.getOrNull() ?: return
        if (offer.sessionId != activeSessionId) return
        webRtcReceiver.handleRemoteOffer(offer.sdp)
    }

    private fun handleIce(envelope: WireEnvelope) {
        val ice = runCatching { json.decodeFromString<WebRtcIceCandidatePayload>(envelope.payloadJson) }.getOrNull() ?: return
        if (ice.sessionId != activeSessionId) return
        webRtcReceiver.addRemoteIceCandidate(ice.sdpMid, ice.sdpMLineIndex, ice.candidate)
    }

    private fun startHostWatchdog() {
        hostWatchdogJob?.cancel()
        hostWatchdogJob = scope.launch {
            while (isActive) {
                delay(5_000L)
                val timeoutMs = _uiState.value.settings.hostTimeoutSec * 1000L
                if (signaling.isConnected.value && System.currentTimeMillis() - lastHostActivityMs > timeoutMs) {
                    webRtcReceiver.closeSession()
                    _uiState.update {
                        it.copy(
                            connectionState = ViewerConnectionState.HOST_UNAVAILABLE,
                            hostWireStatus = HostWireStatus.UNAVAILABLE,
                            statusDetail = "Host heartbeat timed out (Host dormant or unreachable)."
                        )
                    }
                    break
                }
            }
        }
    }
}
