package com.hostscreenshare.viewer.network

import com.hostscreenshare.viewer.domain.HostWireStatus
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
data class QrPairingPayload(
    val v: Int = 1,
    val challengeId: String,
    val code: String,
    val hostPubKey: String,
    val signalingUrl: String,
    val expiresAt: Long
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
