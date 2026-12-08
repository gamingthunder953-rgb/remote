package com.hostscreenshare.ui

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.hostscreenshare.domain.model.AppSettings
import com.hostscreenshare.domain.model.RedactedLogEntry
import com.hostscreenshare.domain.model.StopReason
import com.hostscreenshare.session.SessionManager
import com.hostscreenshare.session.SessionUiState
import com.hostscreenshare.session.UiEffect
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

class MainViewModel(
    private val sessionManager: SessionManager
) : ViewModel() {

    val uiState: StateFlow<SessionUiState> = sessionManager.uiState
    val recentLogs: StateFlow<List<RedactedLogEntry>> = sessionManager.recentLogs
    val effects: SharedFlow<UiEffect> = sessionManager.effects

    fun completeOnboarding() = sessionManager.completeOnboarding()
    fun generatePairingChallenge() = sessionManager.generatePairingChallenge()
    fun cancelPairingChallenge() = sessionManager.cancelPairingChallenge()
    fun approveIncomingPairing() = sessionManager.approveIncomingPairing()
    fun rejectIncomingPairing() = sessionManager.rejectIncomingPairing()
    fun connectToPairedViewer() = sessionManager.connectToPairedViewer()
    fun disconnectViewer() = sessionManager.disconnectViewer()
    fun revokePairing() = sessionManager.revokePairing()
    fun clearLocalHistoryAndPairing() = sessionManager.clearLocalHistoryAndPairing()
    fun approveSessionAndRequestPermission() = sessionManager.approveSessionAndRequestPermission()
    fun rejectSessionRequest() = sessionManager.rejectSessionRequest()
    fun onMediaProjectionResult(resultCode: Int, data: Intent?) =
        sessionManager.onMediaProjectionPermissionResult(resultCode, data)
    fun pauseSharing() = sessionManager.pauseSharing()
    fun resumeSharing() = sessionManager.resumeSharing()
    fun stopSharing() = sessionManager.stopSharing(StopReason.HOST_REQUESTED)
    fun updateSettings(settings: AppSettings) = sessionManager.updateSettings(settings)

    class Factory(private val sessionManager: SessionManager) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(sessionManager) as T
        }
    }
}
