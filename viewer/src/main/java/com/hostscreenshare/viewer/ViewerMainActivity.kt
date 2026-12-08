package com.hostscreenshare.viewer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.hostscreenshare.viewer.ui.ViewerMainScreen
import com.hostscreenshare.viewer.ui.ViewerPairingScreen
import com.hostscreenshare.viewer.ui.ViewerSettingsScreen

class ViewerMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val manager = (application as ViewerApp).sessionManager
        val scanQrLauncher = registerForActivityResult(ScanContract()) { result ->
            result.contents?.let { manager.submitPairingFromQrJson(it) }
        }

        setContent {
            val uiState by manager.uiState.collectAsStateWithLifecycle()
            val navController = rememberNavController()

            MaterialTheme {
                NavHost(navController = navController, startDestination = "main") {
                    composable("main") {
                        ViewerMainScreen(
                            uiState = uiState,
                            webRtcReceiver = manager.webRtcReceiver,
                            onOpenPair = { navController.navigate("pair") },
                            onOpenSettings = { navController.navigate("settings") },
                            onConnectHost = { manager.connectToPairedHost() },
                            onRequestView = { manager.requestScreenView() },
                            onStopViewing = { manager.stopViewing() },
                            onDisconnectHost = { manager.disconnectHost() },
                            onUnpairHost = { manager.unpairHost() }
                        )
                    }
                    composable("pair") {
                        ViewerPairingScreen(
                            onBack = { navController.popBackStack() },
                            onScanQr = {
                                scanQrLauncher.launch(
                                    ScanOptions()
                                        .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                        .setPrompt("Scan the QR code shown on the Host phone")
                                        .setBeepEnabled(false)
                                        .setOrientationLocked(true)
                                )
                            },
                            onSubmitQrJson = { manager.submitPairingFromQrJson(it) },
                            onSubmitManual = { url, ch, code, pub ->
                                manager.submitPairingFields(url, ch, code, pub)
                            }
                        )
                    }
                    composable("settings") {
                        ViewerSettingsScreen(
                            current = uiState.settings,
                            onBack = { navController.popBackStack() },
                            onSave = { manager.updateSettings(it) }
                        )
                    }
                }
            }
        }
    }
}
