package com.hostscreenshare.session

import com.hostscreenshare.domain.model.SessionState

sealed class SessionEvent {
    data object PairingCompleted : SessionEvent()
    data object PairingRevoked : SessionEvent()
    data object ConnectRequested : SessionEvent()
    data object PeerAuthenticated : SessionEvent()
    data object PeerAuthFailed : SessionEvent()
    data object ViewerRequestedSession : SessionEvent()
    data object HostApprovedSession : SessionEvent()
    data object HostRejectedSession : SessionEvent()
    data object ProjectionPermissionGranted : SessionEvent()
    data object ProjectionPermissionDenied : SessionEvent()
    data object CaptureInitialized : SessionEvent()
    data object CaptureInitFailed : SessionEvent()
    data object HostPausedSharing : SessionEvent()
    data object HostResumedSharing : SessionEvent()
    data object NetworkInterrupted : SessionEvent()
    data object ReconnectSucceeded : SessionEvent()
    data object GracePeriodExpired : SessionEvent()
    data object ScreenOrDisplayUnavailable : SessionEvent()
    data object ScreenRestoredAvailable : SessionEvent()
    data object StopRequested : SessionEvent()
    data object ProjectionTerminatedBySystem : SessionEvent()
    data object ViewerDisconnected : SessionEvent()
    data object CleanupCompleted : SessionEvent()
}

data class StateTransitionResult(
    val accepted: Boolean,
    val previousState: SessionState,
    val nextState: SessionState,
    val generationId: Long,
    val rejectionReason: String? = null
)

/**
 * Pure, deterministic lifecycle state machine for Host Screen Share.
 * Centralizes all state transitions and uses a monotonic generation counter
 * to discard stale callbacks from terminated sessions.
 */
class SessionStateMachine(
    initialState: SessionState = SessionState.UNPAIRED
) {
    private var state: SessionState = initialState
    private var generationId: Long = 1L

    @Synchronized
    fun currentState(): SessionState = state

    @Synchronized
    fun currentGeneration(): Long = generationId

    @Synchronized
    fun isCaptureActiveOrPending(): Boolean = state in setOf(
        SessionState.PERMISSION_PENDING,
        SessionState.INITIALIZING_CAPTURE,
        SessionState.SHARING,
        SessionState.PAUSED,
        SessionState.RECONNECTING
    )

    @Synchronized
    fun dispatch(event: SessionEvent, isPaired: Boolean): StateTransitionResult {
        val prev = state
        val next = computeNextState(prev, event, isPaired)
            ?: return StateTransitionResult(
                accepted = false,
                previousState = prev,
                nextState = prev,
                generationId = generationId,
                rejectionReason = "Illegal transition from $prev on $event"
            )

        if (next != prev) {
            if (next == SessionState.STOPPING || next == SessionState.TERMINATED || next == SessionState.UNPAIRED) {
                generationId += 1L
            }
            state = next
        }
        return StateTransitionResult(
            accepted = true,
            previousState = prev,
            nextState = next,
            generationId = generationId
        )
    }

    private fun computeNextState(
        from: SessionState,
        event: SessionEvent,
        isPaired: Boolean
    ): SessionState? {
        if (event is SessionEvent.PairingRevoked) {
            return if (from in setOf(
                    SessionState.INITIALIZING_CAPTURE,
                    SessionState.SHARING,
                    SessionState.PAUSED,
                    SessionState.RECONNECTING
                )
            ) {
                SessionState.STOPPING
            } else {
                SessionState.UNPAIRED
            }
        }

        return when (from) {
            SessionState.UNPAIRED -> when (event) {
                SessionEvent.PairingCompleted -> SessionState.PAIRED
                else -> null
            }

            SessionState.PAIRED -> when (event) {
                SessionEvent.ConnectRequested -> SessionState.CONNECTING
                SessionEvent.PeerAuthenticated -> SessionState.CONNECTED
                SessionEvent.ScreenOrDisplayUnavailable -> SessionState.UNAVAILABLE
                else -> null
            }

            SessionState.CONNECTING -> when (event) {
                SessionEvent.PeerAuthenticated -> SessionState.CONNECTED
                SessionEvent.PeerAuthFailed,
                SessionEvent.ViewerDisconnected,
                SessionEvent.StopRequested -> SessionState.PAIRED
                SessionEvent.NetworkInterrupted -> SessionState.UNAVAILABLE
                else -> null
            }

            SessionState.CONNECTED -> when (event) {
                SessionEvent.ViewerRequestedSession -> SessionState.AWAITING_HOST_APPROVAL
                SessionEvent.HostApprovedSession -> SessionState.PERMISSION_PENDING
                SessionEvent.ViewerDisconnected,
                SessionEvent.StopRequested -> SessionState.PAIRED
                SessionEvent.NetworkInterrupted -> SessionState.RECONNECTING
                SessionEvent.ScreenOrDisplayUnavailable -> SessionState.UNAVAILABLE
                else -> null
            }

            SessionState.AWAITING_HOST_APPROVAL -> when (event) {
                SessionEvent.HostApprovedSession -> SessionState.PERMISSION_PENDING
                SessionEvent.HostRejectedSession -> SessionState.CONNECTED
                SessionEvent.ViewerDisconnected -> SessionState.PAIRED
                SessionEvent.NetworkInterrupted -> SessionState.RECONNECTING
                SessionEvent.StopRequested -> SessionState.STOPPING
                else -> null
            }

            SessionState.PERMISSION_PENDING -> when (event) {
                SessionEvent.ProjectionPermissionGranted -> SessionState.INITIALIZING_CAPTURE
                SessionEvent.ProjectionPermissionDenied -> SessionState.CONNECTED
                SessionEvent.ViewerDisconnected,
                SessionEvent.StopRequested -> SessionState.STOPPING
                else -> null
            }

            SessionState.INITIALIZING_CAPTURE -> when (event) {
                SessionEvent.CaptureInitialized -> SessionState.SHARING
                SessionEvent.CaptureInitFailed,
                SessionEvent.ProjectionTerminatedBySystem,
                SessionEvent.StopRequested -> SessionState.STOPPING
                else -> null
            }

            SessionState.SHARING -> when (event) {
                SessionEvent.HostPausedSharing -> SessionState.PAUSED
                SessionEvent.NetworkInterrupted,
                SessionEvent.ViewerDisconnected -> SessionState.RECONNECTING
                SessionEvent.ScreenOrDisplayUnavailable -> SessionState.UNAVAILABLE
                SessionEvent.StopRequested,
                SessionEvent.ProjectionTerminatedBySystem -> SessionState.STOPPING
                else -> null
            }

            SessionState.PAUSED -> when (event) {
                SessionEvent.HostResumedSharing -> SessionState.SHARING
                SessionEvent.NetworkInterrupted,
                SessionEvent.ViewerDisconnected -> SessionState.RECONNECTING
                SessionEvent.ScreenOrDisplayUnavailable -> SessionState.UNAVAILABLE
                SessionEvent.StopRequested,
                SessionEvent.ProjectionTerminatedBySystem -> SessionState.STOPPING
                else -> null
            }

            SessionState.RECONNECTING -> when (event) {
                SessionEvent.ReconnectSucceeded -> SessionState.SHARING
                SessionEvent.GracePeriodExpired,
                SessionEvent.StopRequested,
                SessionEvent.ProjectionTerminatedBySystem -> SessionState.STOPPING
                else -> null
            }

            SessionState.UNAVAILABLE -> when (event) {
                SessionEvent.ScreenRestoredAvailable -> if (isPaired) SessionState.PAUSED else SessionState.UNPAIRED
                SessionEvent.StopRequested,
                SessionEvent.ProjectionTerminatedBySystem,
                SessionEvent.GracePeriodExpired -> SessionState.STOPPING
                SessionEvent.ViewerDisconnected -> if (isPaired) SessionState.PAIRED else SessionState.UNPAIRED
                SessionEvent.CleanupCompleted -> if (isPaired) SessionState.PAIRED else SessionState.UNPAIRED
                else -> null
            }

            SessionState.STOPPING -> when (event) {
                SessionEvent.CleanupCompleted -> SessionState.TERMINATED
                else -> null
            }

            SessionState.TERMINATED -> when (event) {
                SessionEvent.CleanupCompleted -> if (isPaired) SessionState.PAIRED else SessionState.UNPAIRED
                SessionEvent.ConnectRequested -> if (isPaired) SessionState.CONNECTING else null
                SessionEvent.PeerAuthenticated -> if (isPaired) SessionState.CONNECTED else null
                else -> null
            }
        }
    }
}
