package com.hostscreenshare

import com.hostscreenshare.capture.AdaptiveBitrateController
import com.hostscreenshare.capture.NetworkHealthSample
import com.hostscreenshare.security.SecretRedactor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveBitrateAndRedactorTest {

    @Test
    fun adaptiveControllerReducesOnCongestionAndRecoversGradually() {
        val ctrl = AdaptiveBitrateController(
            minBitrateKbps = 500,
            maxBitrateKbps = 3200,
            maxFps = 24,
            initialBitrateKbps = 2000
        )

        val degraded = ctrl.onSample(
            NetworkHealthSample(
                packetLossFraction = 0.12,
                roundTripTimeMs = 520,
                availableOutboundKbps = 1100,
                frameDropRatio = 0.30
            )
        )
        assertTrue(degraded.bitrateKbps <= 1000)
        assertTrue(degraded.targetFps < 24)
        assertTrue(degraded.resolutionScaleFactor > 1.0)

        // Single clean sample must NOT immediately restore full bitrate (hysteresis)
        val afterOneClean = ctrl.onSample(
            NetworkHealthSample(
                packetLossFraction = 0.0,
                roundTripTimeMs = 35,
                availableOutboundKbps = 5000,
                frameDropRatio = 0.0
            )
        )
        assertTrue(afterOneClean.bitrateKbps == degraded.bitrateKbps)

        // Multiple consecutive clean samples gradually recover
        repeat(4) {
            ctrl.onSample(
                NetworkHealthSample(
                    packetLossFraction = 0.0,
                    roundTripTimeMs = 30,
                    availableOutboundKbps = 5000,
                    frameDropRatio = 0.0
                )
            )
        }
        val recovered = ctrl.currentTarget()
        assertTrue(recovered.bitrateKbps > degraded.bitrateKbps)
    }

    @Test
    fun redactorScrubsCodesTokensAndIceSecrets() {
        val raw = "code=K9M4-W7QP token=super_secret_token_value ice-pwd:abcd1234efgh5678 publicKey=MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA1234567890"
        val redacted = SecretRedactor.redact(raw)
        assertFalse(redacted.contains("K9M4-W7QP"))
        assertFalse(redacted.contains("super_secret_token_value"))
        assertFalse(redacted.contains("abcd1234efgh5678"))
        assertFalse(redacted.contains("MIIBIjANBgkqhkiG9w0"))
        assertTrue(redacted.contains("[REDACTED"))
    }
}
