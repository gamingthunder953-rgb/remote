package com.hostscreenshare.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.hostscreenshare.capture.AdaptiveBitrateController
import com.hostscreenshare.capture.NetworkHealthSample
import com.hostscreenshare.domain.model.AppSettings
import com.hostscreenshare.security.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.webrtc.CapturerObserver
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RTCStatsReport
import org.webrtc.RtpParameters
import org.webrtc.RtpReceiver
import org.webrtc.RtpSender
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

interface WebRtcTransportCallbacks {
    fun onLocalOfferCreated(sdp: SessionDescription)
    fun onLocalIceCandidate(candidate: IceCandidate)
    fun onIceConnectionStateChanged(state: PeerConnection.IceConnectionState)
    fun onStatsUpdated(bitrateKbps: Int, fps: Int)
    fun onTransportError(message: String)
}

/**
 * Video-only WebRTC transport.
 *
 * Security & privacy invariants:
 * - Zero audio capture, zero AudioTrack, OfferToReceiveAudio = false.
 * - Hardware H.264 prioritized via DefaultVideoEncoderFactory.
 * - Monitors ConnectivityManager for Wi-Fi <-> cellular transitions and triggers ICE restart.
 * - Adapts sender bitrate/FPS dynamically without retaining video frames.
 */
class WebRtcTransport(
    private val context: Context,
    private val scope: CoroutineScope,
    private val logger: AppLogger,
    private val adaptiveController: AdaptiveBitrateController
) {
    val eglBase: EglBase = EglBase.create()

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var videoSender: RtpSender? = null
    private var callbacks: WebRtcTransportCallbacks? = null
    private var statsJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastBytesSent: Long = 0L
    private var lastStatsTimestampMs: Long = 0L

    @Synchronized
    fun initializeFactoryIfNeeded() {
        if (factory != null) return
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context)
                .setEnableInternalTracer(false)
                .createInitializationOptions()
        )
        val encoderFactory = DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true)
        val decoderFactory = DefaultVideoDecoderFactory(eglBase.eglBaseContext)
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()
        logger.info("WebRTC", "Initialized video-only PeerConnectionFactory")
    }

    @Synchronized
    fun createSession(
        settings: AppSettings,
        ephemeralTurnPassword: String?,
        transportCallbacks: WebRtcTransportCallbacks
    ): Result<CapturerObserver> {
        closeSession()
        initializeFactoryIfNeeded()
        val pcFactory = factory ?: return Result.failure(IllegalStateException("PeerConnectionFactory unavailable"))
        callbacks = transportCallbacks

        val iceServers = mutableListOf<PeerConnection.IceServer>()
        settings.stunServerUrls.filter { it.isNotBlank() }.forEach { stun ->
            iceServers.add(PeerConnection.IceServer.builder(stun.trim()).createIceServer())
        }
        if (settings.turnServerUrl.isNotBlank() && settings.turnUsername.isNotBlank() && !ephemeralTurnPassword.isNullOrBlank()) {
            iceServers.add(
                PeerConnection.IceServer.builder(settings.turnServerUrl.trim())
                    .setUsername(settings.turnUsername.trim())
                    .setPassword(ephemeralTurnPassword)
                    .createIceServer()
            )
        }

        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
        }

        val pc = pcFactory.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onSignalingChange(newState: PeerConnection.SignalingState?) = Unit
            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
                if (newState != null) {
                    logger.info("WebRTC", "ICE state -> $newState")
                    callbacks?.onIceConnectionStateChanged(newState)
                }
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) = Unit
            override fun onIceCandidate(candidate: IceCandidate?) {
                if (candidate != null) {
                    callbacks?.onLocalIceCandidate(candidate)
                }
            }
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
            override fun onAddStream(stream: MediaStream?) = Unit
            override fun onRemoveStream(stream: MediaStream?) = Unit
            override fun onDataChannel(channel: DataChannel?) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) = Unit
        }) ?: return Result.failure(IllegalStateException("Failed to create PeerConnection"))

        peerConnection = pc

        val source = pcFactory.createVideoSource(true)
        videoSource = source
        val track = pcFactory.createVideoTrack("HSS_SCREEN_VIDEO", source)
        track.setEnabled(true)
        videoTrack = track

        val sender = pc.addTrack(track, listOf("HSS_SCREEN_STREAM"))
        videoSender = sender
        applyEncodingTarget(
            bitrateKbps = adaptiveController.currentTarget().bitrateKbps,
            fps = adaptiveController.currentTarget().targetFps,
            scaleFactor = 1.0
        )

        registerNetworkObserver()
        startStatsPolling(settings.adaptiveBitrateEnabled)
        return Result.success(source.capturerObserver)
    }

    fun createAndSendOffer(iceRestart: Boolean = false) {
        val pc = peerConnection ?: return
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
            if (iceRestart) {
                mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
            }
        }
        pc.createOffer(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) {
                if (sdp == null) return
                val mungedSdp = preferH264Codec(sdp.description)
                val finalOffer = SessionDescription(sdp.type, mungedSdp)
                pc.setLocalDescription(object : SdpObserver {
                    override fun onSetSuccess() {
                        callbacks?.onLocalOfferCreated(finalOffer)
                    }
                    override fun onSetFailure(err: String?) {
                        callbacks?.onTransportError("Failed to set local SDP: $err")
                    }
                    override fun onCreateSuccess(p0: SessionDescription?) = Unit
                    override fun onCreateFailure(p0: String?) = Unit
                }, finalOffer)
            }
            override fun onCreateFailure(err: String?) {
                callbacks?.onTransportError("Failed to create WebRTC offer: $err")
            }
            override fun onSetSuccess() = Unit
            override fun onSetFailure(p0: String?) = Unit
        }, constraints)
    }

    fun setRemoteAnswer(sdp: String) {
        val pc = peerConnection ?: return
        val answer = SessionDescription(SessionDescription.Type.ANSWER, sdp)
        pc.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() {
                logger.info("WebRTC", "Remote SDP answer applied")
            }
            override fun onSetFailure(err: String?) {
                callbacks?.onTransportError("Failed to apply remote SDP answer: $err")
            }
            override fun onCreateSuccess(p0: SessionDescription?) = Unit
            override fun onCreateFailure(p0: String?) = Unit
        }, answer)
    }

    fun addRemoteIceCandidate(sdpMid: String, sdpMLineIndex: Int, candidate: String) {
        peerConnection?.addIceCandidate(IceCandidate(sdpMid, sdpMLineIndex, candidate))
    }

    fun setVideoTrackEnabled(enabled: Boolean) {
        videoTrack?.setEnabled(enabled)
    }

    @Synchronized
    fun closeSession() {
        statsJob?.cancel()
        statsJob = null
        unregisterNetworkObserver()
        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        peerConnection = null
        videoSender = null
        runCatching { videoTrack?.dispose() }
        videoTrack = null
        runCatching { videoSource?.dispose() }
        videoSource = null
        callbacks = null
        lastBytesSent = 0L
        lastStatsTimestampMs = 0L
    }

    @Synchronized
    fun releaseAll() {
        closeSession()
        runCatching { factory?.dispose() }
        factory = null
        runCatching { eglBase.release() }
    }

    private fun applyEncodingTarget(bitrateKbps: Int, fps: Int, scaleFactor: Double) {
        val sender = videoSender ?: return
        val params = sender.parameters ?: return
        params.degradationPreference = RtpParameters.DegradationPreference.BALANCED
        params.encodings.forEach { enc ->
            enc.maxBitrateBps = bitrateKbps * 1000
            enc.maxFramerate = fps
            enc.scaleResolutionDownBy = scaleFactor
        }
        sender.parameters = params
    }

    private fun startStatsPolling(adaptiveEnabled: Boolean) {
        statsJob?.cancel()
        statsJob = scope.launch {
            while (isActive) {
                delay(2_000L)
                val pc = peerConnection ?: break
                pc.getStats { report: RTCStatsReport ->
                    handleStatsReport(report, adaptiveEnabled)
                }
            }
        }
    }

    private fun handleStatsReport(report: RTCStatsReport, adaptiveEnabled: Boolean) {
        var bytesSent = 0L
        var framesEncoded = 0L
        var framesDropped = 0L
        var currentFps = adaptiveController.currentTarget().targetFps
        var rttMs = 40L
        var packetsLost = 0L
        var packetsSent = 0L
        var availableOutgoingKbps: Int? = null

        report.statsMap.values.forEach { stats ->
            when (stats.type) {
                "outbound-rtp" -> {
                    val kind = stats.members["kind"] as? String
                    if (kind == "video") {
                        bytesSent = (stats.members["bytesSent"] as? Number)?.toLong() ?: bytesSent
                        framesEncoded = (stats.members["framesEncoded"] as? Number)?.toLong() ?: framesEncoded
                        packetsSent = (stats.members["packetsSent"] as? Number)?.toLong() ?: packetsSent
                        val fpsVal = (stats.members["framesPerSecond"] as? Number)?.toInt()
                        if (fpsVal != null && fpsVal > 0) currentFps = fpsVal
                    }
                }
                "remote-inbound-rtp" -> {
                    packetsLost = (stats.members["packetsLost"] as? Number)?.toLong() ?: packetsLost
                    val rttSec = (stats.members["roundTripTime"] as? Number)?.toDouble()
                    if (rttSec != null) rttMs = (rttSec * 1000.0).toLong()
                }
                "candidate-pair" -> {
                    val nominated = stats.members["nominated"] as? Boolean ?: false
                    if (nominated) {
                        val bw = (stats.members["availableOutgoingBitrate"] as? Number)?.toDouble()
                        if (bw != null && bw > 0) availableOutgoingKbps = (bw / 1000.0).toInt()
                    }
                }
                "media-source" -> {
                    framesDropped = (stats.members["droppedFrames"] as? Number)?.toLong() ?: framesDropped
                }
            }
        }

        val now = System.currentTimeMillis()
        val measuredKbps = if (lastStatsTimestampMs > 0L && now > lastStatsTimestampMs && bytesSent >= lastBytesSent) {
            val deltaBytes = bytesSent - lastBytesSent
            val deltaMs = now - lastStatsTimestampMs
            ((deltaBytes * 8.0) / deltaMs).toInt()
        } else {
            adaptiveController.currentTarget().bitrateKbps
        }
        lastBytesSent = bytesSent
        lastStatsTimestampMs = now

        if (adaptiveEnabled) {
            val lossFrac = if (packetsSent > 0) packetsLost.toDouble() / (packetsSent + packetsLost) else 0.0
            val dropRatio = if (framesEncoded > 0) framesDropped.toDouble() / (framesEncoded + framesDropped) else 0.0
            val updated = adaptiveController.onSample(
                NetworkHealthSample(
                    packetLossFraction = lossFrac,
                    roundTripTimeMs = rttMs,
                    availableOutboundKbps = availableOutgoingKbps,
                    frameDropRatio = dropRatio
                )
            )
            applyEncodingTarget(updated.bitrateKbps, updated.targetFps, updated.resolutionScaleFactor)
        }

        callbacks?.onStatsUpdated(measuredKbps, currentFps)
    }

    private fun registerNetworkObserver() {
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        var firstEvent = true
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (firstEvent) {
                    firstEvent = false
                    return
                }
                logger.info("WebRTC", "Network interface changed; triggering ICE restart")
                createAndSendOffer(iceRestart = true)
            }
        }
        networkCallback = cb
        runCatching { connectivityManager.registerNetworkCallback(req, cb) }
    }

    private fun unregisterNetworkObserver() {
        networkCallback?.let { runCatching { connectivityManager.unregisterNetworkCallback(it) } }
        networkCallback = null
    }

    private fun preferH264Codec(sdp: String): String {
        val lines = sdp.split("\r\n").toMutableList()
        val h264Payloads = mutableListOf<String>()
        val rtpmapRegex = Regex("""^a=rtpmap:(\d+)\s+H264/90000""", RegexOption.IGNORE_CASE)
        lines.forEach { line ->
            rtpmapRegex.find(line)?.let { h264Payloads.add(it.groupValues[1]) }
        }
        if (h264Payloads.isEmpty()) return sdp
        val mVideoIndex = lines.indexOfFirst { it.startsWith("m=video ") }
        if (mVideoIndex == -1) return sdp
        val parts = lines[mVideoIndex].split(" ")
        if (parts.size <= 3) return sdp
        val header = parts.take(3)
        val payloads = parts.drop(3)
        val reordered = h264Payloads.filter { it in payloads } + payloads.filter { it !in h264Payloads }
        lines[mVideoIndex] = (header + reordered).joinToString(" ")
        return lines.joinToString("\r\n")
    }
}
