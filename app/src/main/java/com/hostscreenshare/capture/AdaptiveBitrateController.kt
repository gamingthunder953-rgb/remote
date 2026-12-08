package com.hostscreenshare.capture

data class NetworkHealthSample(
    val packetLossFraction: Double,
    val roundTripTimeMs: Long,
    val availableOutboundKbps: Int?,
    val frameDropRatio: Double
)

data class AdaptiveEncodingTarget(
    val bitrateKbps: Int,
    val targetFps: Int,
    val resolutionScaleFactor: Double
)

/**
 * Adjusts bitrate, frame rate, and resolution scale based on congestion signals
 * with hysteresis so temporary spikes step down fast while recovery is gradual.
 */
class AdaptiveBitrateController(
    private var minBitrateKbps: Int,
    private var maxBitrateKbps: Int,
    private var maxFps: Int,
    initialBitrateKbps: Int
) {
    private var currentBitrateKbps: Int = initialBitrateKbps.coerceIn(minBitrateKbps, maxBitrateKbps)
    private var currentFps: Int = maxFps
    private var currentScaleFactor: Double = 1.0
    private var healthyStreak: Int = 0

    @Synchronized
    fun configureBounds(minKbps: Int, maxKbps: Int, targetFps: Int, initialKbps: Int) {
        minBitrateKbps = minKbps.coerceAtLeast(150)
        maxBitrateKbps = maxKbps.coerceAtLeast(minBitrateKbps)
        maxFps = targetFps.coerceIn(10, 60)
        currentBitrateKbps = initialKbps.coerceIn(minBitrateKbps, maxBitrateKbps)
        currentFps = maxFps
        currentScaleFactor = 1.0
        healthyStreak = 0
    }

    @Synchronized
    fun currentTarget(): AdaptiveEncodingTarget = AdaptiveEncodingTarget(
        bitrateKbps = currentBitrateKbps,
        targetFps = currentFps,
        resolutionScaleFactor = currentScaleFactor
    )

    @Synchronized
    fun onSample(sample: NetworkHealthSample): AdaptiveEncodingTarget {
        val severeCongestion = sample.packetLossFraction >= 0.08 ||
            sample.roundTripTimeMs >= 450 ||
            sample.frameDropRatio >= 0.25
        val mildCongestion = sample.packetLossFraction >= 0.03 ||
            sample.roundTripTimeMs >= 260 ||
            sample.frameDropRatio >= 0.12

        val bandwidthCap = sample.availableOutboundKbps?.let { (it * 0.85).toInt() }

        when {
            severeCongestion -> {
                healthyStreak = 0
                currentBitrateKbps = (currentBitrateKbps * 0.65).toInt().coerceAtLeast(minBitrateKbps)
                currentFps = (currentFps - 6).coerceAtLeast(10)
                currentScaleFactor = (currentScaleFactor + 0.25).coerceAtMost(2.0)
            }
            mildCongestion -> {
                healthyStreak = 0
                currentBitrateKbps = (currentBitrateKbps * 0.82).toInt().coerceAtLeast(minBitrateKbps)
                if (currentBitrateKbps <= (minBitrateKbps * 1.25).toInt()) {
                    currentFps = (currentFps - 3).coerceAtLeast(12)
                }
            }
            else -> {
                healthyStreak += 1
                if (healthyStreak >= RECOVERY_STREAK_THRESHOLD) {
                    currentBitrateKbps = (currentBitrateKbps * 1.12).toInt().coerceAtMost(maxBitrateKbps)
                    if (currentScaleFactor > 1.0) {
                        currentScaleFactor = (currentScaleFactor - 0.25).coerceAtLeast(1.0)
                    } else if (currentFps < maxFps) {
                        currentFps = (currentFps + 3).coerceAtMost(maxFps)
                    }
                    healthyStreak = 0
                }
            }
        }

        if (bandwidthCap != null && bandwidthCap > 0) {
            currentBitrateKbps = currentBitrateKbps.coerceAtMost(bandwidthCap).coerceAtLeast(minBitrateKbps)
        }

        return currentTarget()
    }

    companion object {
        const val RECOVERY_STREAK_THRESHOLD = 4
    }
}
