package com.hostscreenshare.domain.model

import kotlinx.serialization.Serializable

/**
 * Exhaustive lifecycle states for Host Screen Share.
 * Transitions are strictly governed by [com.hostscreenshare.session.SessionStateMachine].
 */
enum class SessionState {
    UNPAIRED,
    PAIRED,
    CONNECTING,
    CONNECTED,
    AWAITING_HOST_APPROVAL,
    PERMISSION_PENDING,
    INITIALIZING_CAPTURE,
    SHARING,
    PAUSED,
    RECONNECTING,
    UNAVAILABLE,
    STOPPING,
    TERMINATED
}

@Serializable
enum class ViewerPairingStatus {
    ACTIVE,
    REVOKED
}

@Serializable
data class PairedViewer(
    val viewerId: String,
    val displayName: String,
    val publicKeyBase64: String,
    val keyFingerprint: String,
    val pairedAtEpochMs: Long,
    val lastConnectedEpochMs: Long? = null,
    val status: ViewerPairingStatus = ViewerPairingStatus.ACTIVE
)

data class PairingChallenge(
    val challengeId: String,
    val pairingCode: String,
    val hostIdentityPublicKeyBase64: String,
    val hostKeyFingerprint: String,
    val signalingUrl: String,
    val createdAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    val qrPayloadJson: String
)

data class IncomingPairingRequest(
    val requestId: String,
    val challengeId: String,
    val viewerDisplayName: String,
    val viewerPublicKeyBase64: String,
    val viewerFingerprint: String,
    val receivedAtEpochMs: Long
)

@Serializable
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

@Serializable
enum class QualityPreset(
    val label: String,
    val maxWidth: Int,
    val maxHeight: Int,
    val defaultFps: Int,
    val initialBitrateKbps: Int,
    val minBitrateKbps: Int,
    val maxBitrateKbps: Int
) {
    HIGH_1080P(
        label = "1080p High Clarity",
        maxWidth = 1080,
        maxHeight = 1920,
        defaultFps = 30,
        initialBitrateKbps = 3500,
        minBitrateKbps = 900,
        maxBitrateKbps = 5000
    ),
    BALANCED_720P(
        label = "720p Balanced",
        maxWidth = 720,
        maxHeight = 1280,
        defaultFps = 24,
        initialBitrateKbps = 2000,
        minBitrateKbps = 500,
        maxBitrateKbps = 3200
    ),
    SAVER_540P(
        label = "540p Low Bandwidth",
        maxWidth = 540,
        maxHeight = 960,
        defaultFps = 15,
        initialBitrateKbps = 950,
        minBitrateKbps = 300,
        maxBitrateKbps = 1500
    )
}

@Serializable
data class AppSettings(
    val signalingServerUrl: String = "",
    val stunServerUrls: List<String> = listOf("stun:stun.l.google.com:19302"),
    val turnServerUrl: String = "",
    val turnUsername: String = "",
    val qualityPreset: QualityPreset = QualityPreset.BALANCED_720P,
    val targetFps: Int = 24,
    val adaptiveBitrateEnabled: Boolean = true,
    val connectionTimeoutSec: Int = 15,
    val reconnectionGracePeriodSec: Int = 20,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val onboardingCompleted: Boolean = false
)

@Serializable
enum class SessionOutcome {
    COMPLETED_BY_HOST,
    STOPPED_BY_VIEWER,
    PROJECTION_REVOKED_BY_OS,
    CONNECTION_LOST_TIMEOUT,
    PERMISSION_DENIED,
    HOST_REJECTED,
    UNAVAILABLE_ERROR
}

/**
 * Strictly operational metadata; never records screen content, activity, or PII.
 */
@Serializable
data class SessionHistoryEntry(
    val id: String,
    val viewerFingerprintShort: String,
    val startedAtEpochMs: Long,
    val endedAtEpochMs: Long,
    val durationSec: Long,
    val outcome: SessionOutcome
)

data class DiagnosticsSnapshot(
    val sessionState: SessionState = SessionState.UNPAIRED,
    val signalingConnected: Boolean = false,
    val iceConnectionState: String = "NEW",
    val currentWidth: Int = 0,
    val currentHeight: Int = 0,
    val currentFps: Int = 0,
    val currentBitrateKbps: Int = 0,
    val encoderName: String = "Not initialized",
    val hardwareAccelerated: Boolean = false,
    val lastConnectedAtEpochMs: Long? = null,
    val reconnectAttempt: Int = 0,
    val lastErrorMessage: String? = null
)

data class RedactedLogEntry(
    val timestampEpochMs: Long,
    val level: String,
    val tag: String,
    val message: String
)

enum class StopReason {
    HOST_REQUESTED,
    VIEWER_REQUESTED,
    VIEWER_DISCONNECTED,
    PROJECTION_STOPPED_BY_SYSTEM,
    GRACE_PERIOD_EXPIRED,
    PAIRING_REVOKED,
    PERMISSION_DENIED,
    FATAL_ERROR
}
