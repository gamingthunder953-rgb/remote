package com.hostscreenshare.network

import com.hostscreenshare.security.AppLogger
import com.hostscreenshare.security.CryptoProvider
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
import okhttp3.CertificatePinner
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.random.Random

sealed class SignalingEvent {
    data object Connected : SignalingEvent()
    data class Disconnected(val code: Int, val reason: String) : SignalingEvent()
    data class EnvelopeReceived(val envelope: WireEnvelope) : SignalingEvent()
    data class Failure(val message: String, val willRetry: Boolean) : SignalingEvent()
    data object RetriesExhausted : SignalingEvent()
}

/**
 * TLS-enforced WebSocket signaling client with bounded exponential backoff + jitter
 * and periodic heartbeats. Never embeds production server credentials or pins unless
 * explicitly configured by deployment settings.
 */
class SignalingClient(
    private val scope: CoroutineScope,
    private val crypto: CryptoProvider,
    private val logger: AppLogger,
    certificatePins: Map<String, List<String>> = emptyMap()
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .apply {
            if (certificatePins.isNotEmpty()) {
                val builder = CertificatePinner.Builder()
                certificatePins.forEach { (host, pins) ->
                    pins.forEach { pin -> builder.add(host, pin) }
                }
                certificatePinner(builder.build())
            }
        }
        .build()

    private val _events = MutableSharedFlow<SignalingEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<SignalingEvent> = _events.asSharedFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private var activeWebSocket: WebSocket? = null
    private var currentUrl: String = ""
    private var manualClose = false
    private var reconnectAttempt = 0
    private var reconnectJob: Job? = null
    private var heartbeatJob: Job? = null

    fun connect(rawUrl: String, roomId: String? = null, role: String = "host"): Result<Unit> {
        val validation = validateSignalingUrl(rawUrl)
        if (validation.isFailure) {
            return validation
        }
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
        activeWebSocket?.close(1000, if (graceful) "Host disconnected" else "Resetting socket")
        activeWebSocket = null
        _isConnected.value = false
    }

    fun sendEnvelope(
        type: WireMessageType,
        payloadJson: String,
        sessionId: String? = null
    ): Boolean {
        val socket = activeWebSocket ?: return false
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
        val encoded = json.encodeToString(envelope)
        return socket.send(encoded)
    }

    inline fun <reified T> sendTyped(
        type: WireMessageType,
        payload: T,
        sessionId: String? = null
    ): Boolean {
        val payloadStr = Json.encodeToString(payload)
        return sendEnvelope(type = type, payloadJson = payloadStr, sessionId = sessionId)
    }

    private fun openSocket() {
        val request = Request.Builder()
            .url(currentUrl)
            .build()

        logger.info("Signaling", "Opening signaling channel to host=${runCatching { URI(currentUrl).host }.getOrNull() ?: "unknown"}")

        activeWebSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                reconnectAttempt = 0
                _isConnected.value = true
                logger.info("Signaling", "Signaling WebSocket connected")
                startHeartbeatLoop()
                _events.tryEmit(SignalingEvent.Connected)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    json.decodeFromString<WireEnvelope>(text)
                }.onSuccess { envelope ->
                    _events.tryEmit(SignalingEvent.EnvelopeReceived(envelope))
                }.onFailure { ex ->
                    logger.warn("Signaling", "Ignored malformed wire envelope: ${ex.message}")
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _isConnected.value = false
                heartbeatJob?.cancel()
                logger.info("Signaling", "Signaling closed code=$code")
                _events.tryEmit(SignalingEvent.Disconnected(code, reason))
                if (!manualClose) {
                    scheduleBoundedReconnect()
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _isConnected.value = false
                heartbeatJob?.cancel()
                val errMsg = t.message ?: "Signaling connection failed"
                logger.warn("Signaling", "Signaling failure: $errMsg")
                if (manualClose) return
                val willRetry = reconnectAttempt < MAX_RECONNECT_ATTEMPTS
                _events.tryEmit(SignalingEvent.Failure(errMsg, willRetry))
                scheduleBoundedReconnect()
            }
        })
    }

    private fun startHeartbeatLoop() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive && _isConnected.value) {
                delay(HEARTBEAT_INTERVAL_MS)
                if (_isConnected.value) {
                    sendTyped(
                        type = WireMessageType.HEARTBEAT,
                        payload = HeartbeatPayload(sentAtEpochMs = System.currentTimeMillis())
                    )
                }
            }
        }
    }

    private fun scheduleBoundedReconnect() {
        if (manualClose || currentUrl.isBlank()) return
        if (reconnectAttempt >= MAX_RECONNECT_ATTEMPTS) {
            logger.warn("Signaling", "Signaling reconnect attempts exhausted ($MAX_RECONNECT_ATTEMPTS)")
            _events.tryEmit(SignalingEvent.RetriesExhausted)
            return
        }
        reconnectAttempt += 1
        val attempt = reconnectAttempt
        val exponentialMs = min(MAX_BACKOFF_MS, BASE_BACKOFF_MS * (1L shl (attempt - 1)))
        val jitterMs = Random.nextLong(150L, 650L)
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            logger.info("Signaling", "Scheduling signaling reconnect attempt $attempt/$MAX_RECONNECT_ATTEMPTS")
            delay(exponentialMs + jitterMs)
            if (!manualClose && isActive) {
                openSocket()
            }
        }
    }

    companion object {
        const val MAX_RECONNECT_ATTEMPTS = 6
        private const val BASE_BACKOFF_MS = 1_000L
        private const val MAX_BACKOFF_MS = 30_000L
        private const val HEARTBEAT_INTERVAL_MS = 15_000L

        fun validateSignalingUrl(rawUrl: String): Result<Unit> {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) {
                return Result.failure(IllegalArgumentException("Signaling server URL is not configured."))
            }
            val uri = runCatching { URI(trimmed) }.getOrNull()
                ?: return Result.failure(IllegalArgumentException("Invalid signaling URL format."))
            val scheme = uri.scheme?.lowercase()
            val host = uri.host?.lowercase() ?: ""
            val isLocalDev = host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2"
            if (scheme != "wss" && !(scheme == "ws" && isLocalDev)) {
                return Result.failure(
                    IllegalArgumentException("Signaling URL must use encrypted wss:// transport (ws:// allowed only for local loopback).")
                )
            }
            return Result.success(Unit)
        }
    }
}
