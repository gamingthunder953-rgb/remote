package com.hostscreenshare.viewer.network

import android.content.Context
import com.hostscreenshare.viewer.domain.ViewerSettings
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

interface ViewerWebRtcCallbacks {
    fun onLocalAnswerCreated(sdp: SessionDescription)
    fun onLocalIceCandidate(candidate: IceCandidate)
    fun onIceConnectionStateChanged(state: PeerConnection.IceConnectionState)
    fun onVideoTrackReady(track: VideoTrack)
    fun onReceiverError(message: String)
}

/**
 * Video-only WebRTC receiver for APK 2.
 * Never requests or plays audio (OfferToReceiveAudio = false).
 */
class ViewerWebRtcReceiver(
    private val context: Context
) {
    val eglBase: EglBase = EglBase.create()

    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var activeTrack: VideoTrack? = null
    private var attachedRenderer: SurfaceViewRenderer? = null
    private var callbacks: ViewerWebRtcCallbacks? = null

    @Synchronized
    fun ensureFactory() {
        if (factory != null) return
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context)
                .setEnableInternalTracer(false)
                .createInitializationOptions()
        )
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()
    }

    @Synchronized
    fun attachRenderer(renderer: SurfaceViewRenderer) {
        attachedRenderer = renderer
        activeTrack?.addSink(renderer)
    }

    @Synchronized
    fun detachRenderer(renderer: SurfaceViewRenderer) {
        activeTrack?.removeSink(renderer)
        if (attachedRenderer === renderer) {
            attachedRenderer = null
        }
    }

    @Synchronized
    fun startSession(
        settings: ViewerSettings,
        receiverCallbacks: ViewerWebRtcCallbacks
    ): Result<Unit> {
        closeSession()
        ensureFactory()
        val pcFactory = factory ?: return Result.failure(IllegalStateException("PeerConnectionFactory unavailable"))
        callbacks = receiverCallbacks

        val iceServers = mutableListOf<PeerConnection.IceServer>()
        if (settings.stunServerUrl.isNotBlank()) {
            iceServers.add(PeerConnection.IceServer.builder(settings.stunServerUrl.trim()).createIceServer())
        }
        if (settings.turnServerUrl.isNotBlank() && settings.turnUsername.isNotBlank()) {
            iceServers.add(
                PeerConnection.IceServer.builder(settings.turnServerUrl.trim())
                    .setUsername(settings.turnUsername.trim())
                    .createIceServer()
            )
        }

        val config = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
        }

        peerConnection = pcFactory.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onSignalingChange(p0: PeerConnection.SignalingState?) = Unit
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                if (state != null) callbacks?.onIceConnectionStateChanged(state)
            }
            override fun onIceConnectionReceivingChange(p0: Boolean) = Unit
            override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) = Unit
            override fun onIceCandidate(candidate: IceCandidate?) {
                if (candidate != null) callbacks?.onLocalIceCandidate(candidate)
            }
            override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) = Unit
            override fun onAddStream(p0: MediaStream?) = Unit
            override fun onRemoveStream(p0: MediaStream?) = Unit
            override fun onDataChannel(p0: DataChannel?) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                val track = receiver?.track() as? VideoTrack ?: return
                activeTrack = track
                attachedRenderer?.let { track.addSink(it) }
                callbacks?.onVideoTrackReady(track)
            }
        }) ?: return Result.failure(IllegalStateException("Failed to create PeerConnection"))

        return Result.success(Unit)
    }

    fun handleRemoteOffer(offerSdp: String) {
        val pc = peerConnection ?: return
        val remote = SessionDescription(SessionDescription.Type.OFFER, offerSdp)
        pc.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() {
                val constraints = MediaConstraints().apply {
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"))
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
                }
                pc.createAnswer(object : SdpObserver {
                    override fun onCreateSuccess(answer: SessionDescription?) {
                        if (answer == null) return
                        pc.setLocalDescription(object : SdpObserver {
                            override fun onSetSuccess() {
                                callbacks?.onLocalAnswerCreated(answer)
                            }
                            override fun onSetFailure(err: String?) {
                                callbacks?.onReceiverError("Set local answer failed: $err")
                            }
                            override fun onCreateSuccess(p0: SessionDescription?) = Unit
                            override fun onCreateFailure(p0: String?) = Unit
                        }, answer)
                    }
                    override fun onCreateFailure(err: String?) {
                        callbacks?.onReceiverError("Create answer failed: $err")
                    }
                    override fun onSetSuccess() = Unit
                    override fun onSetFailure(p0: String?) = Unit
                }, constraints)
            }
            override fun onSetFailure(err: String?) {
                callbacks?.onReceiverError("Set remote offer failed: $err")
            }
            override fun onCreateSuccess(p0: SessionDescription?) = Unit
            override fun onCreateFailure(p0: String?) = Unit
        }, remote)
    }

    fun addRemoteIceCandidate(sdpMid: String, sdpMLineIndex: Int, candidate: String) {
        peerConnection?.addIceCandidate(IceCandidate(sdpMid, sdpMLineIndex, candidate))
    }

    @Synchronized
    fun closeSession() {
        attachedRenderer?.let { renderer ->
            activeTrack?.removeSink(renderer)
            runCatching { renderer.clearImage() }
        }
        activeTrack = null
        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        peerConnection = null
        callbacks = null
    }
}
