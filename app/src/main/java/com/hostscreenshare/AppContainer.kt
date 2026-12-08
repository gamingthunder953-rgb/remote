package com.hostscreenshare

import android.content.Context
import com.hostscreenshare.capture.AdaptiveBitrateController
import com.hostscreenshare.capture.ScreenCaptureEngine
import com.hostscreenshare.data.persistence.EncryptedFileStorage
import com.hostscreenshare.network.SignalingClient
import com.hostscreenshare.network.WebRtcTransport
import com.hostscreenshare.security.AndroidKeystoreCryptoManager
import com.hostscreenshare.security.PairingValidator
import com.hostscreenshare.security.RedactingLogger
import com.hostscreenshare.session.SessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class AppContainer(context: Context) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val logger = RedactingLogger()
    val crypto = AndroidKeystoreCryptoManager()
    val storage = EncryptedFileStorage(context, crypto, logger)
    val pairingValidator = PairingValidator(crypto)
    val signalingClient = SignalingClient(appScope, crypto, logger)
    val adaptiveController = AdaptiveBitrateController(
        minBitrateKbps = 500,
        maxBitrateKbps = 3200,
        maxFps = 24,
        initialBitrateKbps = 2000
    )
    val webRtcTransport = WebRtcTransport(context, appScope, logger, adaptiveController)
    val captureEngine = ScreenCaptureEngine(context, webRtcTransport.eglBase.eglBaseContext, logger)

    val sessionManager = SessionManager(
        context = context,
        scope = appScope,
        crypto = crypto,
        storage = storage,
        pairingValidator = pairingValidator,
        signalingClient = signalingClient,
        captureEngine = captureEngine,
        webRtcTransport = webRtcTransport,
        adaptiveController = adaptiveController,
        logger = logger
    )
}
