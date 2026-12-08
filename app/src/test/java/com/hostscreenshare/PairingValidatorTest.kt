package com.hostscreenshare

import com.hostscreenshare.security.CryptoProvider
import com.hostscreenshare.security.PairingFailureReason
import com.hostscreenshare.security.PairingValidationResult
import com.hostscreenshare.security.PairingValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

class PairingValidatorTest {

    private class JvmCryptoProvider : CryptoProvider {
        private val kp = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        private val rng = SecureRandom()

        override fun getOrCreateIdentityPublicKeyBase64(): String =
            Base64.getEncoder().encodeToString(kp.public.encoded)

        override fun computeFingerprint(publicKeyBase64: String): String {
            val bytes = Base64.getDecoder().decode(publicKeyBase64)
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.take(12).joinToString("") { "%02X".format(it) }.chunked(4).joinToString("-")
        }

        override fun signPayload(payload: ByteArray): String {
            val sig = Signature.getInstance("SHA256withECDSA").apply {
                initSign(kp.private)
                update(payload)
            }.sign()
            return Base64.getEncoder().encodeToString(sig)
        }

        override fun verifySignature(publicKeyBase64: String, payload: ByteArray, signatureBase64: String): Boolean {
            return runCatching {
                val pub = KeyFactory.getInstance("EC")
                    .generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(publicKeyBase64)))
                Signature.getInstance("SHA256withECDSA").run {
                    initVerify(pub)
                    update(payload)
                    verify(Base64.getDecoder().decode(signatureBase64))
                }
            }.getOrDefault(false)
        }

        override fun encrypt(plaintext: ByteArray): ByteArray = plaintext
        override fun decrypt(ciphertextWithIv: ByteArray): ByteArray = ciphertextWithIv
        override fun generatePairingCode(): String = "K9M4-W7QP"
        override fun generateRandomToken(byteLength: Int): String {
            val b = ByteArray(byteLength)
            rng.nextBytes(b)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(b)
        }
    }

    private fun generateViewerKeyPair(): Pair<String, PrivateKey> {
        val kp = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        return Base64.getEncoder().encodeToString(kp.public.encoded) to kp.private
    }

    private fun signWithKey(priv: PrivateKey, payload: ByteArray): String {
        val sig = Signature.getInstance("SHA256withECDSA").apply {
            initSign(priv)
            update(payload)
        }.sign()
        return Base64.getEncoder().encodeToString(sig)
    }

    @Test
    fun validChallengeAndSignatureSucceedsAndConsumesChallenge() {
        var now = 1_000_000L
        val crypto = JvmCryptoProvider()
        val validator = PairingValidator(crypto = crypto, clock = { now })
        val challenge = validator.createChallenge("wss://signal.example.com/ws").getOrThrow()

        val (viewerPub, viewerPriv) = generateViewerKeyPair()
        val transcript = PairingValidator.pairingTranscript(
            challengeId = challenge.challengeId,
            normalizedCode = PairingValidator.normalizeCode(challenge.pairingCode),
            hostPublicKeyBase64 = challenge.hostIdentityPublicKeyBase64,
            viewerPublicKeyBase64 = viewerPub
        )
        val sig = signWithKey(viewerPriv, transcript)

        val first = validator.validateIncomingRequest(
            requestId = "req-1",
            challengeId = challenge.challengeId,
            submittedCode = "k9m4w7qp",
            viewerDisplayName = "Workstation Viewer",
            viewerPublicKeyBase64 = viewerPub,
            viewerSignatureBase64 = sig
        )
        assertTrue(first is PairingValidationResult.Valid)

        // Replay attempt must fail because challenge was consumed
        val replay = validator.validateIncomingRequest(
            requestId = "req-2",
            challengeId = challenge.challengeId,
            submittedCode = challenge.pairingCode,
            viewerDisplayName = "Workstation Viewer",
            viewerPublicKeyBase64 = viewerPub,
            viewerSignatureBase64 = sig
        )
        assertTrue(replay is PairingValidationResult.Rejected)
        assertEquals(PairingFailureReason.NO_ACTIVE_CHALLENGE, (replay as PairingValidationResult.Rejected).reason)
    }

    @Test
    fun expiredChallengeIsRejected() {
        var now = 1_000_000L
        val crypto = JvmCryptoProvider()
        val validator = PairingValidator(crypto = crypto, challengeTtlMs = 60_000L, clock = { now })
        val challenge = validator.createChallenge("wss://signal.example.com/ws").getOrThrow()

        now += 61_000L
        val (viewerPub, viewerPriv) = generateViewerKeyPair()
        val sig = signWithKey(viewerPriv, ByteArray(10))

        val res = validator.validateIncomingRequest(
            requestId = "req-exp",
            challengeId = challenge.challengeId,
            submittedCode = challenge.pairingCode,
            viewerDisplayName = "Viewer",
            viewerPublicKeyBase64 = viewerPub,
            viewerSignatureBase64 = sig
        )
        assertTrue(res is PairingValidationResult.Rejected)
        assertEquals(PairingFailureReason.CHALLENGE_EXPIRED, (res as PairingValidationResult.Rejected).reason)
    }

    @Test
    fun threeInvalidAttemptsTriggerRateLimitLockout() {
        var now = 1_000_000L
        val crypto = JvmCryptoProvider()
        val validator = PairingValidator(crypto = crypto, maxFailedAttempts = 3, lockoutDurationMs = 300_000L, clock = { now })
        val challenge = validator.createChallenge("wss://signal.example.com/ws").getOrThrow()
        val (viewerPub, _) = generateViewerKeyPair()

        repeat(2) { idx ->
            val r = validator.validateIncomingRequest(
                requestId = "bad-$idx",
                challengeId = challenge.challengeId,
                submittedCode = "0000-0000",
                viewerDisplayName = "Attacker",
                viewerPublicKeyBase64 = viewerPub,
                viewerSignatureBase64 = "bad"
            ) as PairingValidationResult.Rejected
            assertEquals(PairingFailureReason.INVALID_CODE, r.reason)
            assertEquals(2 - idx, r.remainingAttempts)
        }

        val third = validator.validateIncomingRequest(
            requestId = "bad-3",
            challengeId = challenge.challengeId,
            submittedCode = "0000-0000",
            viewerDisplayName = "Attacker",
            viewerPublicKeyBase64 = viewerPub,
            viewerSignatureBase64 = "bad"
        ) as PairingValidationResult.Rejected
        assertEquals(PairingFailureReason.RATE_LIMITED, third.reason)
        assertEquals(0, third.remainingAttempts)
        assertTrue(validator.createChallenge("wss://signal.example.com/ws").isFailure)

        now += 300_001L
        assertTrue(validator.createChallenge("wss://signal.example.com/ws").isSuccess)
    }
}
