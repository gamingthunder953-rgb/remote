package com.hostscreenshare

import com.hostscreenshare.domain.model.SessionState
import com.hostscreenshare.session.SessionEvent
import com.hostscreenshare.session.SessionStateMachine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionStateMachineTest {

    @Test
    fun fullConsentSharePauseStopLifecycle() {
        val sm = SessionStateMachine(SessionState.UNPAIRED)
        assertTrue(sm.dispatch(SessionEvent.PairingCompleted, isPaired = true).accepted)
        assertEquals(SessionState.PAIRED, sm.currentState())

        assertTrue(sm.dispatch(SessionEvent.ConnectRequested, isPaired = true).accepted)
        assertTrue(sm.dispatch(SessionEvent.PeerAuthenticated, isPaired = true).accepted)
        assertTrue(sm.dispatch(SessionEvent.ViewerRequestedSession, isPaired = true).accepted)
        assertEquals(SessionState.AWAITING_HOST_APPROVAL, sm.currentState())

        assertTrue(sm.dispatch(SessionEvent.HostApprovedSession, isPaired = true).accepted)
        assertEquals(SessionState.PERMISSION_PENDING, sm.currentState())

        assertTrue(sm.dispatch(SessionEvent.ProjectionPermissionGranted, isPaired = true).accepted)
        assertTrue(sm.dispatch(SessionEvent.CaptureInitialized, isPaired = true).accepted)
        assertEquals(SessionState.SHARING, sm.currentState())

        assertTrue(sm.dispatch(SessionEvent.HostPausedSharing, isPaired = true).accepted)
        assertEquals(SessionState.PAUSED, sm.currentState())

        assertTrue(sm.dispatch(SessionEvent.HostResumedSharing, isPaired = true).accepted)
        assertEquals(SessionState.SHARING, sm.currentState())

        val genBeforeStop = sm.currentGeneration()
        assertTrue(sm.dispatch(SessionEvent.StopRequested, isPaired = true).accepted)
        assertEquals(SessionState.STOPPING, sm.currentState())
        assertTrue(sm.currentGeneration() > genBeforeStop)

        assertTrue(sm.dispatch(SessionEvent.CleanupCompleted, isPaired = true).accepted)
        assertEquals(SessionState.TERMINATED, sm.currentState())
        assertTrue(sm.dispatch(SessionEvent.CleanupCompleted, isPaired = true).accepted)
        assertEquals(SessionState.PAIRED, sm.currentState())
    }

    @Test
    fun permissionDeniedReturnsToConnectedWithoutCapture() {
        val sm = SessionStateMachine(SessionState.CONNECTED)
        sm.dispatch(SessionEvent.ViewerRequestedSession, isPaired = true)
        sm.dispatch(SessionEvent.HostApprovedSession, isPaired = true)
        assertEquals(SessionState.PERMISSION_PENDING, sm.currentState())

        assertTrue(sm.dispatch(SessionEvent.ProjectionPermissionDenied, isPaired = true).accepted)
        assertEquals(SessionState.CONNECTED, sm.currentState())
        assertFalse(sm.isCaptureActiveOrPending())
    }

    @Test
    fun systemProjectionTerminationCannotSilentlyResume() {
        val sm = SessionStateMachine(SessionState.SHARING)
        val genBefore = sm.currentGeneration()
        assertTrue(sm.dispatch(SessionEvent.ProjectionTerminatedBySystem, isPaired = true).accepted)
        assertEquals(SessionState.STOPPING, sm.currentState())
        assertTrue(sm.currentGeneration() > genBefore)

        // Attempting to resume or initialize capture while stopping must be rejected
        assertFalse(sm.dispatch(SessionEvent.HostResumedSharing, isPaired = true).accepted)
        assertFalse(sm.dispatch(SessionEvent.CaptureInitialized, isPaired = true).accepted)
    }

    @Test
    fun reconnectionGracePeriodAndRevocationRules() {
        val sm = SessionStateMachine(SessionState.SHARING)
        assertTrue(sm.dispatch(SessionEvent.NetworkInterrupted, isPaired = true).accepted)
        assertEquals(SessionState.RECONNECTING, sm.currentState())

        assertTrue(sm.dispatch(SessionEvent.GracePeriodExpired, isPaired = true).accepted)
        assertEquals(SessionState.STOPPING, sm.currentState())
        sm.dispatch(SessionEvent.CleanupCompleted, isPaired = true)
        sm.dispatch(SessionEvent.CleanupCompleted, isPaired = true)
        assertEquals(SessionState.PAIRED, sm.currentState())

        // Revoking pairing from PAIRED goes straight to UNPAIRED
        assertTrue(sm.dispatch(SessionEvent.PairingRevoked, isPaired = false).accepted)
        assertEquals(SessionState.UNPAIRED, sm.currentState())
        assertFalse(sm.dispatch(SessionEvent.ConnectRequested, isPaired = false).accepted)
    }
}
