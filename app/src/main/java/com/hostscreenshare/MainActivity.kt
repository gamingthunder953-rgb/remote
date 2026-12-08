package com.hostscreenshare

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.hostscreenshare.session.UiEffect
import com.hostscreenshare.ui.MainViewModel
import com.hostscreenshare.ui.screens.DiagnosticsScreen
import com.hostscreenshare.ui.screens.MainHostScreen
import com.hostscreenshare.ui.screens.ManagePairedDevicesScreen
import com.hostscreenshare.ui.screens.OnboardingScreen
import com.hostscreenshare.ui.screens.PairingScreen
import com.hostscreenshare.ui.screens.SettingsScreen
import com.hostscreenshare.ui.theme.HostScreenShareTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        val app = application as HostScreenShareApp
        MainViewModel.Factory(app.container.sessionManager)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val logs by viewModel.recentLogs.collectAsStateWithLifecycle()

            val projectionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.StartActivityForResult()
            ) { result ->
                viewModel.onMediaProjectionResult(result.resultCode, result.data)
            }

            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { _ ->
                // Even if denied, proceed with official MediaProjection consent dialog;
                // foreground service still runs transparently.
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                projectionLauncher.launch(mpm.createScreenCaptureIntent())
            }

            LaunchedEffect(Unit) {
                viewModel.effects.collect { effect ->
                    when (effect) {
                        UiEffect.RequestMediaProjectionConsent -> {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(
                                    this@MainActivity,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                projectionLauncher.launch(mpm.createScreenCaptureIntent())
                            }
                        }
                        is UiEffect.ShowMessage -> Unit
                    }
                }
            }

            HostScreenShareTheme(themeMode = uiState.settings.themeMode) {
                HostNavGraph(
                    uiState = uiState,
                    logs = logs,
                    viewModel = viewModel
                )
            }
        }
    }
}

private object Routes {
    const val ONBOARDING = "onboarding"
    const val MAIN = "main"
    const val PAIRING = "pairing"
    const val DEVICES = "devices"
    const val SETTINGS = "settings"
    const val DIAGNOSTICS = "diagnostics"
}

@Composable
private fun HostNavGraph(
    uiState: com.hostscreenshare.session.SessionUiState,
    logs: List<com.hostscreenshare.domain.model.RedactedLogEntry>,
    viewModel: MainViewModel
) {
    val navController = rememberNavController()
    val startDestination = if (uiState.settings.onboardingCompleted) Routes.MAIN else Routes.ONBOARDING

    NavHost(navController = navController, startDestination = startDestination) {
        composable(Routes.ONBOARDING) {
            OnboardingScreen(
                onContinue = {
                    viewModel.completeOnboarding()
                    navController.navigate(Routes.MAIN) {
                        popUpTo(Routes.ONBOARDING) { inclusive = true }
                    }
                }
            )
        }

        composable(Routes.MAIN) {
            MainHostScreen(
                uiState = uiState,
                onNavigateToPairing = { navController.navigate(Routes.PAIRING) },
                onNavigateToDevices = { navController.navigate(Routes.DEVICES) },
                onNavigateToSettings = { navController.navigate(Routes.SETTINGS) },
                onNavigateToDiagnostics = { navController.navigate(Routes.DIAGNOSTICS) },
                onConnectViewer = { viewModel.connectToPairedViewer() },
                onDisconnectViewer = { viewModel.disconnectViewer() },
                onApproveSession = { viewModel.approveSessionAndRequestPermission() },
                onRejectSession = { viewModel.rejectSessionRequest() },
                onStartSharing = { viewModel.approveSessionAndRequestPermission() },
                onPauseSharing = { viewModel.pauseSharing() },
                onResumeSharing = { viewModel.resumeSharing() },
                onStopSharing = { viewModel.stopSharing() }
            )
        }

        composable(Routes.PAIRING) {
            PairingScreen(
                uiState = uiState,
                onBack = { navController.popBackStack() },
                onGenerateChallenge = { viewModel.generatePairingChallenge() },
                onCancelChallenge = { viewModel.cancelPairingChallenge() },
                onApprovePairing = {
                    viewModel.approveIncomingPairing()
                    navController.popBackStack()
                },
                onRejectPairing = { viewModel.rejectIncomingPairing() },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) }
            )
        }

        composable(Routes.DEVICES) {
            ManagePairedDevicesScreen(
                uiState = uiState,
                onBack = { navController.popBackStack() },
                onRevokePairing = { viewModel.revokePairing() },
                onClearHistory = { viewModel.clearLocalHistoryAndPairing() }
            )
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(
                currentSettings = uiState.settings,
                onBack = { navController.popBackStack() },
                onSave = { viewModel.updateSettings(it) }
            )
        }

        composable(Routes.DIAGNOSTICS) {
            DiagnosticsScreen(
                uiState = uiState,
                logs = logs,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
