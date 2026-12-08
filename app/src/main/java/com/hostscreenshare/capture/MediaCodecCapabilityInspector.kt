package com.hostscreenshare.capture

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build

data class H264EncoderCapabilities(
    val codecName: String,
    val hardwareAccelerated: Boolean,
    val maxWidth: Int,
    val maxHeight: Int,
    val widthAlignment: Int,
    val heightAlignment: Int,
    val maxBitrateBps: Int,
    val maxFrameRate: Int
)

/**
 * Inspects actual device MediaCodec capabilities at runtime for H.264 (video/avc)
 * so capture resolution, alignment, and bitrate match hardware support.
 */
object MediaCodecCapabilityInspector {

    fun findBestH264Encoder(): H264EncoderCapabilities? {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val candidates = mutableListOf<H264EncoderCapabilities>()

        for (info in list.codecInfos) {
            if (!info.isEncoder) continue
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info.isAlias) continue
            if (!info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }) {
                continue
            }

            val caps = runCatching {
                info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
            }.getOrNull() ?: continue

            val videoCaps = caps.videoCapabilities ?: continue
            val isHw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                info.isHardwareAccelerated
            } else {
                !info.name.startsWith("OMX.google.", ignoreCase = true) &&
                    !info.name.startsWith("c2.android.", ignoreCase = true)
            }

            candidates.add(
                H264EncoderCapabilities(
                    codecName = info.name,
                    hardwareAccelerated = isHw,
                    maxWidth = videoCaps.supportedWidths.upper,
                    maxHeight = videoCaps.supportedHeights.upper,
                    widthAlignment = videoCaps.widthAlignment.coerceAtLeast(2),
                    heightAlignment = videoCaps.heightAlignment.coerceAtLeast(2),
                    maxBitrateBps = videoCaps.bitrateRange.upper,
                    maxFrameRate = videoCaps.supportedFrameRates.upper
                )
            )
        }

        return candidates.sortedWith(
            compareByDescending<H264EncoderCapabilities> { it.hardwareAccelerated }
                .thenByDescending { it.maxWidth * it.maxHeight }
        ).firstOrNull()
    }

    /**
     * Scales desired dimensions to fit encoder limits while preserving aspect ratio
     * and respecting MediaCodec alignment requirements (typically even/16px multiples).
     */
    fun clampAlignedDimensions(
        sourceWidth: Int,
        sourceHeight: Int,
        targetMaxWidth: Int,
        targetMaxHeight: Int,
        capabilities: H264EncoderCapabilities?
    ): Pair<Int, Int> {
        val safeW = sourceWidth.coerceAtLeast(2)
        val safeH = sourceHeight.coerceAtLeast(2)

        val capMaxW = capabilities?.maxWidth ?: 1920
        val capMaxH = capabilities?.maxHeight ?: 1920

        val isLandscape = safeW > safeH
        val boundW = if (isLandscape) maxOf(targetMaxWidth, targetMaxHeight) else minOf(targetMaxWidth, targetMaxHeight)
        val boundH = if (isLandscape) minOf(targetMaxWidth, targetMaxHeight) else maxOf(targetMaxWidth, targetMaxHeight)

        val effectiveMaxW = minOf(boundW, capMaxW)
        val effectiveMaxH = minOf(boundH, capMaxH)

        val scale = minOf(
            1.0,
            effectiveMaxW.toDouble() / safeW.toDouble(),
            effectiveMaxH.toDouble() / safeH.toDouble()
        )

        val alignW = capabilities?.widthAlignment ?: 2
        val alignH = capabilities?.heightAlignment ?: 2

        val alignedW = (((safeW * scale).toInt() / alignW) * alignW).coerceAtLeast(alignW * 16)
        val alignedH = (((safeH * scale).toInt() / alignH) * alignH).coerceAtLeast(alignH * 16)
        return alignedW to alignedH
    }
}
