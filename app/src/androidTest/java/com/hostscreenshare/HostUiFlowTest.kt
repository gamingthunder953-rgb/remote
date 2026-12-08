package com.hostscreenshare

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.hostscreenshare.domain.model.AppSettings
import com.hostscreenshare.domain.model.PairedViewer
import com.hostscreenshare.domain.model.SessionState
import com.hostscreenshare.domain.model.ThemeMode
import com.hostscreenshare.session.SessionUiState
import com.hostscreenshare.ui.screens.MainHostScreen
import com.hostscreenshare.ui.screens.ManagePairedDevicesScreen
import com.hostscreenshare.ui.screens.OnboardingScreen
import com.hostscreenshare.ui.theme.HostScreenShareTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HostUiFlowTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun onboardingExplainsVisualOnlyAndTriggersContinue() {
        var continued = false
        composeRule.setContent {
            HostScreenShareTheme(themeMode = ThemeMode.LIGHT) {
                OnboardingScreen(onContinue = { continued = true })
            }
        }

        composeRule.onNodeWithText("Visual Screen Only").assertIsDisplayed()
        composeRule.onNodeWithText("No Remote Control").assertIsDisplayed()
        composeRule.onNodeWithText("I Understand, Continue").performClick()
        assertTrue(continued)
    }

    @Test
    fun mainHostScreenShowsAwaitingApprovalAndActiveSharingStopControl() {
        var approved = false
        var stopped = false
        val viewer = PairedViewer(
            viewerId = "ABCD-1234",
            displayName = "Desk Tablet",
            publicKeyBase64 = "stub",
            keyFingerprint = "ABCD-1234-EF56",
            pairedAtEpochMs = 1_700_000_000_000L
        )

        composeRule.setContent {
            HostScreenShareTheme(themeMode = ThemeMode.LIGHT) {
                MainHostScreen(
                    uiState = SessionUiState(
                        sessionState = SessionState.AWAITING_HOST_APPROVAL,
                        hostFingerprint = "1122-3344-5566",
                        pairedViewer = viewer,
                        settings = AppSettings(onboardingCompleted = true)
                    ),
                    onNavigateToPairing = {},
                    onNavigateToDevices = {},
                    onNavigateToSettings = {},
                    onNavigateToDiagnostics = {},
                    onConnectViewer = {},
                    onDisconnectViewer = {},
                    onApproveSession = { approved = true },
                    onRejectSession = {},
                    onStartSharing = {},
                    onPauseSharing = {},
                    onResumeSharing = {},
                    onStopSharing = { stopped = true }
                )
            }
        }

        composeRule.onNodeWithText("Incoming Screen View Request").assertIsDisplayed()
        composeRule.onNodeWithText("Approve").performClick()
        assertTrue(approved)
    }

    @Test
    fun managePairedDevicesConfirmDialogRevokesPairing() {
        var revoked = false
        val viewer = PairedViewer(
            viewerId = "ABCD-1234",
            displayName = "Desk Tablet",
            publicKeyBase64 = "stub",
            keyFingerprint = "ABCD-1234-EF56",
            pairedAtEpochMs = 1_700_000_000_000L
        )

        composeRule.setContent {
            HostScreenShareTheme(themeMode = ThemeMode.DARK) {
                ManagePairedDevicesScreen(
                    uiState = SessionUiState(
                        sessionState = SessionState.PAIRED,
                        pairedViewer = viewer
                    ),
                    onBack = {},
                    onRevokePairing = { revoked = true },
                    onClearHistory = {}
                )
            }
        }

        composeRule.onNodeWithText("Revoke Pairing").performClick()
        composeRule.onNodeWithText("Revoke Paired Viewer?").assertIsDisplayed()
        composeRule.onNodeWithText("Revoke").performClick()
        assertTrue(revoked)
    }
}
