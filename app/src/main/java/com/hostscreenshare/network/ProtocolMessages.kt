package com.hostscreenshare.network

import com.hostscreenshare.domain.model.SessionState
import kotlinx.serialization.Serializable

@Serializable
enum class WireMessageType {
    PAIR_REQUEST,
    PAIR_RESPONSE,
    AUTH_HELLO,
    AUTH_CHALLENGE,
    AUTH_VERIFY,
    AUTH_RESULT,
    HOST_STATUS,
    SESSION_REQUEST,
    SESSION_DECISION,
    STREAM_METADATA,
    WEBRTC_OFFER,
    WEBRTC_ANSWER,
    WEBRTC_ICE_CANDIDATE,
    SESSION_PAUSE,
    SESSION_RESUME,
    SESSION_STOP,
    HEARTBEAT,
    HEARTBEAT_ACK,
    ERROR
}

@Serializable
data class WireEnvelope(
    val protocolVersion: Int = 1,
    val type: WireMessageType,
    val messageId: String,
    val sessionId: String? = null,
    val senderFingerprint: String,
    val timestampEpochMs: Long,
    val payloadJson: String
)

@Serializable
data class PairRequestPayload(
    val challengeId: String,
    val pairingCode: String,
    val viewerDisplayName: String,
    val viewerPublicKeyBase64: String,
    val signatureBase64: String
)

@Serializable
data class PairResponsePayload(
    val challengeId: String,
    val approved: Boolean,
    val hostDisplayName: String,
    val hostPublicKeyBase64: String,
    val hostFingerprint: String,
    val rejectionReason: String? = null,
    val signatureBase64: String? = null
)

@Serializable
data class AuthHelloPayload(
    val viewerFingerprint: String,
    val viewerDisplayName: String,
    val clientNonce: String
)

@Serializable
data class AuthChallengePayload(
    val serverNonce: String,
    val clientNonce: String,
    val hostFingerprint: String,
    val expiresAtEpochMs: Long
)

@Serializable
data class AuthVerifyPayload(
    val viewerFingerprint: String,
    val serverNonce: String,
    val clientNonce: String,
    val signatureBase64: String
)

@Serializable
data class AuthResultPayload(
    val authenticated: Boolean,
    val sessionToken: String? = null,
    val hostState: HostWireStatus,
    val reason: String? = null
)

@Serializable
enum class HostWireStatus {
    OFFLINE,
    ONLINE_IDLE,
    CONNECTING,
    AWAITING_APPROVAL,
    PERMISSION_PENDING,
    SHARING,
    PAUSED,
    RECONNECTING,
    UNAVAILABLE,
    TERMINATED;

    companion object {
        fun fromSessionState(state: SessionState): HostWireStatus = when (state) {
            SessionState.UNPAIRED -> OFFLINE
            SessionState.PAIRED -> ONLINE_IDLE
            SessionState.CONNECTING -> CONNECTING
            SessionState.CONNECTED -> ONLINE_IDLE
            SessionState.AWAITING_HOST_APPROVAL -> AWAITING_APPROVAL
            SessionState.PERMISSION_PENDING -> PERMISSION_PENDING
            SessionState.INITIALIZING_CAPTURE -> PERMISSION_PENDING
            SessionState.SHARING -> SHARING
            SessionState.PAUSED -> PAUSED
            SessionState.RECONNECTING -> RECONNECTING
            SessionState.UNAVAILABLE -> UNAVAILABLE
            SessionState.STOPPING -> TERMINATED
            SessionState.TERMINATED -> TERMINATED
        }
    }
}

@Serializable
data class HostStatusPayload(
    val status: HostWireStatus,
    val reason: String? = null,
    val audioIncluded: Boolean = false
)

@Serializable
data class SessionRequestPayload(
    val sessionId: String,
    val requestedAtEpochMs: Long,
    val viewerSupportsH264: Boolean = true
)

@Serializable
data class SessionDecisionPayload(
    val sessionId: String,
    val approved: Boolean,
    val reason: String? = null
)

@Serializable
data class StreamMetadataPayload(
    val sessionId: String,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val targetFps: Int,
    val maxBitrateKbps: Int,
    val codec: String = "H264",
    val audioIncluded: Boolean = false
)

@Serializable
data class WebRtcSdpPayload(
    val sessionId: String,
    val sdpType: String,
    val sdp: String
)

@Serializable
data class WebRtcIceCandidatePayload(
    val sessionId: String,
    val sdpMid: String,
    val sdpMLineIndex: Int,
    val candidate: String
)

@Serializable
data class SessionControlPayload(
    val sessionId: String,
    val reason: String? = null
)

@Serializable
data class HeartbeatPayload(
    val sentAtEpochMs: Long
)

@Serializable
data class ErrorPayload(
    val code: String,
    val message: String,
    val recoverable: Boolean
)
