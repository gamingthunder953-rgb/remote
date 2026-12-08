package com.hostscreenshare.viewer.network

import com.hostscreenshare.viewer.security.ViewerCryptoProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.random.Random

sealed class ViewerSignalingEvent {
    data object Connected : ViewerSignalingEvent()
    data class Disconnected(val code: Int, val reason: String) : ViewerSignalingEvent()
    data class EnvelopeReceived(val envelope: WireEnvelope) : ViewerSignalingEvent()
    data class Failure(val message: String) : ViewerSignalingEvent()
    data object RetriesExhausted : ViewerSignalingEvent()
}

class ViewerSignalingClient(
    private val scope: CoroutineScope,
    private val crypto: ViewerCryptoProvider
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val _events = MutableSharedFlow<ViewerSignalingEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<ViewerSignalingEvent> = _events.asSharedFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private var activeSocket: WebSocket? = null
    private var currentUrl: String = ""
    private var manualClose = false
    private var reconnectAttempt = 0
    private var reconnectJob: Job? = null
    private var heartbeatJob: Job? = null

    fun connect(rawUrl: String, roomId: String? = null, role: String = "viewer"): Result<Unit> {
        val check = validateUrl(rawUrl)
        if (check.isFailure) return check
        disconnect(graceful = true)
        currentUrl = buildRoutedUrl(rawUrl, roomId, role)
        manualClose = false
        reconnectAttempt = 0
        openSocket()
        return Result.success(Unit)
    }

    private fun buildRoutedUrl(rawUrl: String, roomId: String?, role: String): String {
        val base = rawUrl.trim()
        if (roomId.isNullOrBlank()) return base
        require(role == "host" || role == "viewer") { "Invalid signaling role." }
        require(roomId.matches(Regex("(?:[A-F0-9]{4}-){5}[A-F0-9]{4}"))) { "Invalid Host routing identity." }
        val separator = if (base.contains('?')) '&' else '?'
        return "${base}${separator}room=${roomId}&role=${role}"
    }

    fun disconnect(graceful: Boolean = true) {
        manualClose = graceful
        reconnectJob?.cancel()
        reconnectJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        activeSocket?.close(1000, if (graceful) "Viewer disconnected" else "Reset")
        activeSocket = null
        _isConnected.value = false
    }

    inline fun <reified T> sendTyped(
        type: WireMessageType,
        payload: T,
        sessionId: String? = null
    ): Boolean {
        val payloadJson = Json.encodeToString(payload)
        return sendRawEnvelope(type, payloadJson, sessionId)
    }

    fun sendRawEnvelope(
        type: WireMessageType,
        payloadJson: String,
        sessionId: String? = null
    ): Boolean {
        val socket = activeSocket ?: return false
        val pubKey = crypto.getOrCreateIdentityPublicKeyBase64()
        val envelope = WireEnvelope(
            protocolVersion = 1,
            type = type,
            messageId = crypto.generateRandomToken(12),
            sessionId = sessionId,
            senderFingerprint = crypto.computeFingerprint(pubKey),
            timestampEpochMs = System.currentTimeMillis(),
            payloadJson = payloadJson
        )
        return socket.send(json.encodeToString(envelope))
    }

    private fun openSocket() {
        val req = Request.Builder().url(currentUrl).build()
        activeSocket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                reconnectAttempt = 0
                _isConnected.value = true
                startHeartbeat()
                _events.tryEmit(ViewerSignalingEvent.Connected)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { json.decodeFromString<WireEnvelope>(text) }
                    .onSuccess { _events.tryEmit(ViewerSignalingEvent.EnvelopeReceived(it)) }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _isConnected.value = false
                heartbeatJob?.cancel()
                _events.tryEmit(ViewerSignalingEvent.Disconnected(code, reason))
                if (!manualClose) scheduleReconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _isConnected.value = false
                heartbeatJob?.cancel()
                if (!manualClose) {
                    _events.tryEmit(ViewerSignalingEvent.Failure(t.message ?: "Signaling connection failed"))
                    scheduleReconnect()
                }
            }
        })
    }

    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive && _isConnected.value) {
                delay(15_000L)
                if (_isConnected.value) {
                    sendTyped(WireMessageType.HEARTBEAT, HeartbeatPayload(System.currentTimeMillis()))
                }
            }
        }
    }

    private fun scheduleReconnect() {
        if (manualClose || currentUrl.isBlank()) return
        if (reconnectAttempt >= MAX_RECONNECT_ATTEMPTS) {
            _events.tryEmit(ViewerSignalingEvent.RetriesExhausted)
            return
        }
        reconnectAttempt += 1
        val delayMs = min(30_000L, 1_000L * (1L shl (reconnectAttempt - 1))) + Random.nextLong(150L, 650L)
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(delayMs)
            if (!manualClose && isActive) openSocket()
        }
    }

    companion object {
        private const val MAX_RECONNECT_ATTEMPTS = 6

        fun validateUrl(rawUrl: String): Result<Unit> {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("Signaling URL is required."))
            val uri = runCatching { URI(trimmed) }.getOrNull()
                ?: return Result.failure(IllegalArgumentException("Invalid signaling URL."))
            val scheme = uri.scheme?.lowercase()
            val host = uri.host?.lowercase() ?: ""
            val isLocal = host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2"
            if (scheme != "wss" && !(scheme == "ws" && isLocal)) {
                return Result.failure(IllegalArgumentException("Signaling URL must use encrypted wss:// transport."))
            }
            return Result.success(Unit)
        }
    }
}
