package com.hostscreenshare.viewer

import android.app.Application
import com.hostscreenshare.viewer.data.EncryptedViewerStorage
import com.hostscreenshare.viewer.network.ViewerSignalingClient
import com.hostscreenshare.viewer.network.ViewerWebRtcReceiver
import com.hostscreenshare.viewer.security.ViewerKeystoreCryptoManager
import com.hostscreenshare.viewer.session.ViewerSessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class ViewerApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var sessionManager: ViewerSessionManager
        private set

    override fun onCreate() {
        super.onCreate()
        val crypto = ViewerKeystoreCryptoManager()
        val storage = EncryptedViewerStorage(applicationContext, crypto)
        val signaling = ViewerSignalingClient(appScope, crypto)
        val receiver = ViewerWebRtcReceiver(applicationContext)
        sessionManager = ViewerSessionManager(appScope, crypto, storage, signaling, receiver)
    }
}
