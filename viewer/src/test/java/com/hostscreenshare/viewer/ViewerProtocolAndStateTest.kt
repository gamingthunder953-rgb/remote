package com.hostscreenshare.viewer

import com.hostscreenshare.viewer.network.QrPairingPayload
import com.hostscreenshare.viewer.network.ViewerSignalingClient
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerProtocolAndStateTest {

    @Test
    fun qrPayloadParsesAccurately() {
        val raw = """
            {"v":1,"challengeId":"abc123","code":"K9M4-W7QP","hostPubKey":"MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE","signalingUrl":"wss://signal.example.com/ws","expiresAt":1800000000000}
        """.trimIndent()
        val parsed = Json { ignoreUnknownKeys = true }.decodeFromString<QrPairingPayload>(raw)
        assertEquals("abc123", parsed.challengeId)
        assertEquals("K9M4-W7QP", parsed.code)
        assertEquals("wss://signal.example.com/ws", parsed.signalingUrl)
    }

    @Test
    fun signalingUrlEnforcesWssForRemoteHosts() {
        assertTrue(ViewerSignalingClient.validateUrl("wss://signal.example.com/ws").isSuccess)
        assertTrue(ViewerSignalingClient.validateUrl("ws://10.0.2.2:8080/ws").isSuccess)
        assertTrue(ViewerSignalingClient.validateUrl("ws://signal.example.com/ws").isFailure)
    }
}
