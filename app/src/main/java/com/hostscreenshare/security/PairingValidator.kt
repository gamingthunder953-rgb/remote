package com.hostscreenshare.security

import com.hostscreenshare.domain.model.IncomingPairingRequest
import com.hostscreenshare.domain.model.PairingChallenge
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

sealed class PairingValidationResult {
    data class Valid(val request: IncomingPairingRequest) : PairingValidationResult()
    data class Rejected(val reason: PairingFailureReason, val remainingAttempts: Int) : PairingValidationResult()
}

enum class PairingFailureReason {
    NO_ACTIVE_CHALLENGE,
    CHALLENGE_EXPIRED,
    CHALLENGE_MISMATCH,
    RATE_LIMITED,
    INVALID_CODE,
    INVALID_SIGNATURE,
    INVALID_VIEWER_KEY
}

/**
 * Enforces short-lived pairing challenges, constant-time code matching,
 * ECDSA public-key proof-of-possession, and brute-force lockout protection.
 */
class PairingValidator(
    private val crypto: CryptoProvider,
    private val challengeTtlMs: Long = DEFAULT_CHALLENGE_TTL_MS,
    private val maxFailedAttempts: Int = DEFAULT_MAX_FAILED_ATTEMPTS,
    private val lockoutDurationMs: Long = DEFAULT_LOCKOUT_DURATION_MS,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private var activeChallenge: PairingChallenge? = null
    private var failedAttempts: Int = 0
    private var lockedUntilEpochMs: Long = 0L

    @Synchronized
    fun createChallenge(signalingUrl: String): Result<PairingChallenge> {
        val now = clock()
        if (now < lockedUntilEpochMs) {
            return Result.failure(IllegalStateException("Pairing temporarily locked due to failed attempts."))
        }
        val challengeId = crypto.generateRandomToken(16)
        val pairingCode = crypto.generatePairingCode()
        val hostPubKey = crypto.getOrCreateIdentityPublicKeyBase64()
        val hostFingerprint = crypto.computeFingerprint(hostPubKey)
        val expiresAt = now + challengeTtlMs
        val qrJson = buildString {
            append("{")
            append("\"v\":1,")
            append("\"challengeId\":\"").append(challengeId).append("\",")
            append("\"code\":\"").append(pairingCode).append("\",")
            append("\"hostPubKey\":\"").append(hostPubKey).append("\",")
            append("\"signalingUrl\":\"").append(signalingUrl.replace("\"", "")).append("\",")
            append("\"expiresAt\":").append(expiresAt)
            append("}")
        }
        val challenge = PairingChallenge(
            challengeId = challengeId,
            pairingCode = pairingCode,
            hostIdentityPublicKeyBase64 = hostPubKey,
            hostKeyFingerprint = hostFingerprint,
            signalingUrl = signalingUrl,
            createdAtEpochMs = now,
            expiresAtEpochMs = expiresAt,
            qrPayloadJson = qrJson
        )
        activeChallenge = challenge
        failedAttempts = 0
        return Result.success(challenge)
    }

    @Synchronized
    fun getActiveChallenge(): PairingChallenge? {
        val current = activeChallenge ?: return null
        if (clock() >= current.expiresAtEpochMs) {
            activeChallenge = null
            return null
        }
        return current
    }

    @Synchronized
    fun cancelChallenge() {
        activeChallenge = null
    }

    @Synchronized
    fun lockoutRemainingSeconds(): Long {
        val remaining = lockedUntilEpochMs - clock()
        return if (remaining > 0L) (remaining + 999L) / 1000L else 0L
    }

    @Synchronized
    fun validateIncomingRequest(
        requestId: String,
        challengeId: String,
        submittedCode: String,
        viewerDisplayName: String,
        viewerPublicKeyBase64: String,
        viewerSignatureBase64: String
    ): PairingValidationResult {
        val now = clock()
        if (now < lockedUntilEpochMs) {
            return PairingValidationResult.Rejected(PairingFailureReason.RATE_LIMITED, 0)
        }
        val challenge = activeChallenge
            ?: return PairingValidationResult.Rejected(PairingFailureReason.NO_ACTIVE_CHALLENGE, maxFailedAttempts - failedAttempts)

        if (now >= challenge.expiresAtEpochMs) {
            activeChallenge = null
            return PairingValidationResult.Rejected(PairingFailureReason.CHALLENGE_EXPIRED, maxFailedAttempts - failedAttempts)
        }

        if (challenge.challengeId != challengeId) {
            return recordFailure(PairingFailureReason.CHALLENGE_MISMATCH, now)
        }

        val normalizedExpected = normalizeCode(challenge.pairingCode)
        val normalizedSubmitted = normalizeCode(submittedCode)
        val codesMatch = MessageDigest.isEqual(
            normalizedExpected.toByteArray(StandardCharsets.UTF_8),
            normalizedSubmitted.toByteArray(StandardCharsets.UTF_8)
        )
        if (!codesMatch) {
            return recordFailure(PairingFailureReason.INVALID_CODE, now)
        }

        if (viewerPublicKeyBase64.isBlank()) {
            return recordFailure(PairingFailureReason.INVALID_VIEWER_KEY, now)
        }

        val transcript = pairingTranscript(
            challengeId = challenge.challengeId,
            normalizedCode = normalizedExpected,
            hostPublicKeyBase64 = challenge.hostIdentityPublicKeyBase64,
            viewerPublicKeyBase64 = viewerPublicKeyBase64
        )
        if (!crypto.verifySignature(viewerPublicKeyBase64, transcript, viewerSignatureBase64)) {
            return recordFailure(PairingFailureReason.INVALID_SIGNATURE, now)
        }

        val fingerprint = crypto.computeFingerprint(viewerPublicKeyBase64)
        // Consume challenge on valid request so it cannot be replayed
        activeChallenge = null
        failedAttempts = 0

        val sanitizedName = viewerDisplayName.trim().take(48).ifEmpty { "Companion Viewer" }
        return PairingValidationResult.Valid(
            IncomingPairingRequest(
                requestId = requestId,
                challengeId = challenge.challengeId,
                viewerDisplayName = sanitizedName,
                viewerPublicKeyBase64 = viewerPublicKeyBase64,
                viewerFingerprint = fingerprint,
                receivedAtEpochMs = now
            )
        )
    }

    private fun recordFailure(reason: PairingFailureReason, now: Long): PairingValidationResult.Rejected {
        failedAttempts += 1
        val remaining = (maxFailedAttempts - failedAttempts).coerceAtLeast(0)
        if (failedAttempts >= maxFailedAttempts) {
            lockedUntilEpochMs = now + lockoutDurationMs
            activeChallenge = null
            return PairingValidationResult.Rejected(PairingFailureReason.RATE_LIMITED, 0)
        }
        return PairingValidationResult.Rejected(reason, remaining)
    }

    companion object {
        const val DEFAULT_CHALLENGE_TTL_MS = 120_000L
        const val DEFAULT_MAX_FAILED_ATTEMPTS = 3
        const val DEFAULT_LOCKOUT_DURATION_MS = 300_000L

        fun normalizeCode(code: String): String =
            code.uppercase().replace("-", "").replace(" ", "").trim()

        fun pairingTranscript(
            challengeId: String,
            normalizedCode: String,
            hostPublicKeyBase64: String,
            viewerPublicKeyBase64: String
        ): ByteArray = "HSS-PAIR-V1|$challengeId|$normalizedCode|$hostPublicKeyBase64|$viewerPublicKeyBase64"
            .toByteArray(StandardCharsets.UTF_8)
    }
}
