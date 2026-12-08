package com.hostscreenshare.viewer.domain

import kotlinx.serialization.Serializable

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
    TERMINATED
}

enum class ViewerConnectionState {
    UNPAIRED,
    DISCONNECTED,
    CONNECTING,
    AUTHENTICATING,
    CONNECTED,
    REQUESTING_VIEW,
    VIEWING,
    HOST_PAUSED,
    RECONNECTING,
    HOST_UNAVAILABLE
}

@Serializable
data class PairedHost(
    val hostDisplayName: String,
    val hostPublicKeyBase64: String,
    val hostFingerprint: String,
    val signalingUrl: String,
    val pairedAtEpochMs: Long
)

@Serializable
data class ViewerSettings(
    val viewerDisplayName: String = "Companion Viewer",
    val stunServerUrl: String = "stun:stun.l.google.com:19302",
    val turnServerUrl: String = "",
    val turnUsername: String = "",
    val hostTimeoutSec: Int = 35
)

data class ActiveStreamInfo(
    val width: Int = 0,
    val height: Int = 0,
    val rotationDegrees: Int = 0,
    val targetFps: Int = 0,
    val codec: String = "H264"
)
