package com.hostscreenshare.viewer

import android.os.Bundle
import androidx.activity.ComponentActivity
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
