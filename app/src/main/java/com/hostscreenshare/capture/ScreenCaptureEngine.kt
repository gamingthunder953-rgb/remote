package com.hostscreenshare.capture

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import com.hostscreenshare.security.AppLogger
import org.webrtc.CapturerObserver
import org.webrtc.EglBase
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoFrame
import org.webrtc.VideoSink

interface CaptureCallbacks {
    fun onCaptureStarted(width: Int, height: Int, rotationDegrees: Int, fps: Int, capabilities: H264EncoderCapabilities?)
    fun onDisplayConfigurationChanged(width: Int, height: Int, rotationDegrees: Int)
    fun onScreenAvailabilityChanged(available: Boolean, reason: String?)
    fun onProjectionTerminatedBySystem()
    fun onCaptureError(message: String)
}

/**
 * Manages Android MediaProjection + VirtualDisplay -> WebRTC SurfaceTextureHelper pipeline.
 *
 * Privacy & security guarantees:
 * - Visual screen frames only; zero audio capture.
 * - Zero disk recording, zero screenshot archives, zero bitmap copies.
 * - Honors FLAG_SECURE blacking and lock-screen unavailability without circumvention.
 * - Immediately tears down on MediaProjection.Callback.onStop() and never auto-restarts.
 */
class ScreenCaptureEngine(
    private val context: Context,
    private val eglBaseContext: EglBase.Context,
    private val logger: AppLogger
) {
    private val projectionManager =
        context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    private val displayManager =
        context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val keyguardManager =
        context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager

    private val mainHandler = Handler(Looper.getMainLooper())

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var capturerObserver: CapturerObserver? = null
    private var callbacks: CaptureCallbacks? = null

    private var maxTargetWidth = 720
    private var maxTargetHeight = 1280
    private var currentWidth = 720
    private var currentHeight = 1280
    private var currentDpi = DisplayMetrics.DENSITY_DEFAULT
    private var currentRotationDegrees = 0
    private var currentFps = 24
    private var encoderCaps: H264EncoderCapabilities? = null

    @Volatile
    private var isPaused = false

    @Volatile
    private var isStopped = true

    private var displayListener: DisplayManager.DisplayListener? = null
    private var screenStateReceiver: BroadcastReceiver? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            logger.warn("Capture", "MediaProjection stopped by Android OS or user")
            val cb = callbacks
            stopCaptureInternal(notifyProjectionStopped = false)
            cb?.onProjectionTerminatedBySystem()
        }
    }

    @Synchronized
    fun startCapture(
        resultCode: Int,
        resultData: Intent,
        targetMaxWidth: Int,
        targetMaxHeight: Int,
        targetFps: Int,
        observer: CapturerObserver,
        captureCallbacks: CaptureCallbacks
    ): Result<Unit> {
        if (!isStopped) {
            return Result.failure(IllegalStateException("Capture session is already active."))
        }
        val caps = MediaCodecCapabilityInspector.findBestH264Encoder()
        if (caps == null) {
            return Result.failure(IllegalStateException("No compatible H.264 video encoder found on this device."))
        }
        encoderCaps = caps
        maxTargetWidth = targetMaxWidth
        maxTargetHeight = targetMaxHeight
        currentFps = targetFps.coerceIn(10, caps.maxFrameRate.coerceAtLeast(15))
        capturerObserver = observer
        callbacks = captureCallbacks

        val projection = runCatching {
            projectionManager.getMediaProjection(resultCode, resultData)
        }.getOrNull() ?: return Result.failure(IllegalStateException("Unable to obtain MediaProjection token."))

        mediaProjection = projection
        projection.registerCallback(projectionCallback, mainHandler)

        val (rawW, rawH, dpi, rotDeg) = queryCurrentDisplayMetrics()
        currentDpi = dpi
        currentRotationDegrees = rotDeg
        val (alignedW, alignedH) = MediaCodecCapabilityInspector.clampAlignedDimensions(
            sourceWidth = rawW,
            sourceHeight = rawH,
            targetMaxWidth = maxTargetWidth,
            targetMaxHeight = maxTargetHeight,
            capabilities = caps
        )
        currentWidth = alignedW
        currentHeight = alignedH

        val helper = SurfaceTextureHelper.create("HssCaptureThread", eglBaseContext)
            ?: return Result.failure(IllegalStateException("Failed to initialize SurfaceTextureHelper."))
        surfaceTextureHelper = helper
        helper.setTextureSize(currentWidth, currentHeight)
        helper.setFrameRotation(0)

        isStopped = false
        isPaused = false

        observer.onCapturerStarted(true)
        helper.startListening(VideoSink { frame: VideoFrame ->
            if (!isStopped && !isPaused) {
                observer.onFrameCaptured(frame)
            }
        })

        val surface = Surface(helper.surfaceTexture)
        virtualDisplay = projection.createVirtualDisplay(
            "HostScreenShareDisplay",
            currentWidth,
            currentHeight,
            currentDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface,
            null,
            mainHandler
        )

        registerDisplayAndLockListeners()
        logger.info(
            "Capture",
            "Started capture ${currentWidth}x${currentHeight}@${currentFps}fps encoder=${caps.codecName} hw=${caps.hardwareAccelerated}"
        )
        captureCallbacks.onCaptureStarted(currentWidth, currentHeight, currentRotationDegrees, currentFps, caps)
        evaluateScreenAvailability()
        return Result.success(Unit)
    }

    @Synchronized
    fun pauseCapture() {
        if (isStopped) return
        isPaused = true
        logger.info("Capture", "Capture paused; frame forwarding gated off")
    }

    @Synchronized
    fun resumeCapture(): Boolean {
        if (isStopped || mediaProjection == null || virtualDisplay == null) {
            return false
        }
        isPaused = false
        logger.info("Capture", "Capture resumed")
        evaluateScreenAvailability()
        return true
    }

    @Synchronized
    fun updateResolutionAndFps(newMaxWidth: Int, newMaxHeight: Int, newFps: Int) {
        if (isStopped) return
        maxTargetWidth = newMaxWidth
        maxTargetHeight = newMaxHeight
        currentFps = newFps
        reconfigureVirtualDisplayIfNeeded()
    }

    @Synchronized
    fun stopCapture() {
        stopCaptureInternal(notifyProjectionStopped = false)
    }

    private fun stopCaptureInternal(notifyProjectionStopped: Boolean) {
        if (isStopped && mediaProjection == null && virtualDisplay == null) return
        isStopped = true
        isPaused = false

        unregisterDisplayAndLockListeners()

        runCatching { surfaceTextureHelper?.stopListening() }
        runCatching { capturerObserver?.onCapturerStopped() }
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null

        runCatching { surfaceTextureHelper?.dispose() }
        surfaceTextureHelper = null

        runCatching { mediaProjection?.unregisterCallback(projectionCallback) }
        runCatching { mediaProjection?.stop() }
        mediaProjection = null

        capturerObserver = null
        val cb = callbacks
        callbacks = null
        logger.info("Capture", "Released VirtualDisplay, SurfaceTextureHelper, and MediaProjection")
        if (notifyProjectionStopped) {
            cb?.onProjectionTerminatedBySystem()
        }
    }

    @Synchronized
    private fun reconfigureVirtualDisplayIfNeeded() {
        if (isStopped) return
        val (rawW, rawH, dpi, rotDeg) = queryCurrentDisplayMetrics()
        val (alignedW, alignedH) = MediaCodecCapabilityInspector.clampAlignedDimensions(
            sourceWidth = rawW,
            sourceHeight = rawH,
            targetMaxWidth = maxTargetWidth,
            targetMaxHeight = maxTargetHeight,
            capabilities = encoderCaps
        )
        if (alignedW == currentWidth && alignedH == currentHeight && rotDeg == currentRotationDegrees) {
            return
        }
        currentWidth = alignedW
        currentHeight = alignedH
        currentDpi = dpi
        currentRotationDegrees = rotDeg

        surfaceTextureHelper?.setTextureSize(currentWidth, currentHeight)
        virtualDisplay?.resize(currentWidth, currentHeight, currentDpi)
        logger.info("Capture", "Reconfigured virtual display ${currentWidth}x${currentHeight} rot=$currentRotationDegrees")
        callbacks?.onDisplayConfigurationChanged(currentWidth, currentHeight, currentRotationDegrees)
    }

    private fun registerDisplayAndLockListeners() {
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                if (displayId == Display.DEFAULT_DISPLAY) {
                    reconfigureVirtualDisplayIfNeeded()
                    evaluateScreenAvailability()
                }
            }
        }
        displayListener = listener
        displayManager.registerDisplayListener(listener, mainHandler)

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                evaluateScreenAvailability()
            }
        }
        screenStateReceiver = receiver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
    }

    private fun unregisterDisplayAndLockListeners() {
        displayListener?.let { runCatching { displayManager.unregisterDisplayListener(it) } }
        displayListener = null
        screenStateReceiver?.let { runCatching { context.unregisterReceiver(it) } }
        screenStateReceiver = null
    }

    private fun evaluateScreenAvailability() {
        if (isStopped) return
        val defaultDisplay = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val screenOff = defaultDisplay?.state == Display.STATE_OFF
        val locked = keyguardManager.isKeyguardLocked
        if (screenOff || locked) {
            val reason = if (screenOff) "Host display is off" else "Host device is locked"
            callbacks?.onScreenAvailabilityChanged(false, reason)
        } else {
            callbacks?.onScreenAvailabilityChanged(true, null)
        }
    }

    private data class DisplayInfoTuple(
        val width: Int,
        val height: Int,
        val densityDpi: Int,
        val rotationDegrees: Int
    )

    private fun queryCurrentDisplayMetrics(): DisplayInfoTuple {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            val dpi = context.resources.displayMetrics.densityDpi
            val rot = displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
            DisplayInfoTuple(bounds.width(), bounds.height(), dpi, rotationToDegrees(rot))
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            @Suppress("DEPRECATION")
            val rot = windowManager.defaultDisplay.rotation
            DisplayInfoTuple(dm.widthPixels, dm.heightPixels, dm.densityDpi, rotationToDegrees(rot))
        }
    }

    private fun rotationToDegrees(rotation: Int): Int = when (rotation) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }
}
