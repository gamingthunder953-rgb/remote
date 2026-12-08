const CROCKFORD_ALPHABET = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';

export interface PairingChallenge {
  challengeId: string;
  pairingCode: string;
  hostFingerprint: string;
  signalingUrl: string;
  createdAtMs: number;
  expiresAtMs: number;
}

export type PairingFailureReason =
  | 'NO_ACTIVE_CHALLENGE'
  | 'CHALLENGE_EXPIRED'
  | 'CHALLENGE_MISMATCH'
  | 'RATE_LIMITED'
  | 'INVALID_CODE'
  | 'INVALID_VIEWER_NAME';

export type PairingValidationResult =
  | {
      valid: true;
      viewerDisplayName: string;
      viewerFingerprint: string;
      challengeId: string;
    }
  | {
      valid: false;
      reason: PairingFailureReason;
      remainingAttempts: number;
    };

export interface PairingValidatorState {
  activeChallenge: PairingChallenge | null;
  failedAttempts: number;
  lockedUntilMs: number;
}

export function createInitialPairingState(): PairingValidatorState {
  return {
    activeChallenge: null,
    failedAttempts: 0,
    lockedUntilMs: 0,
  };
}

export function normalizePairingCode(code: string): string {
  return code.toUpperCase().replace(/[-\s]/g, '').trim();
}

function constantTimeEqual(a: string, b: string): boolean {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i += 1) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
}

export function generateCrockfordCode(randomByteFn?: (n: number) => Uint8Array): string {
  const bytes = randomByteFn
    ? randomByteFn(8)
    : crypto.getRandomValues(new Uint8Array(8));
  let chars = '';
  for (let i = 0; i < 8; i += 1) {
    chars += CROCKFORD_ALPHABET[bytes[i] % CROCKFORD_ALPHABET.length];
  }
  return `${chars.slice(0, 4)}-${chars.slice(4, 8)}`;
}

export function generateChallenge(
  state: PairingValidatorState,
  options: {
    signalingUrl: string;
    hostFingerprint: string;
    nowMs: number;
    ttlMs?: number;
    codeOverride?: string;
  }
): { state: PairingValidatorState; challenge: PairingChallenge | null; error?: string } {
  const ttlMs = options.ttlMs ?? 120_000;
  if (options.nowMs < state.lockedUntilMs) {
    const remSec = Math.ceil((state.lockedUntilMs - options.nowMs) / 1000);
    return {
      state,
      challenge: null,
      error: `Pairing temporarily locked (${remSec}s remaining after failed attempts).`,
    };
  }
  const randomBytes = crypto.getRandomValues(new Uint8Array(12));
  const challengeId = Array.from(randomBytes, (b) => b.toString(16).padStart(2, '0')).join('');
  const challenge: PairingChallenge = {
    challengeId,
    pairingCode: options.codeOverride ?? generateCrockfordCode(),
    hostFingerprint: options.hostFingerprint,
    signalingUrl: options.signalingUrl,
    createdAtMs: options.nowMs,
    expiresAtMs: options.nowMs + ttlMs,
  };

  return {
    state: {
      activeChallenge: challenge,
      failedAttempts: 0,
      lockedUntilMs: state.lockedUntilMs,
    },
    challenge,
  };
}

export function validatePairingAttempt(
  state: PairingValidatorState,
  attempt: {
    challengeId: string;
    submittedCode: string;
    viewerDisplayName: string;
    viewerFingerprint: string;
    nowMs: number;
    maxAttempts?: number;
    lockoutDurationMs?: number;
  }
): { state: PairingValidatorState; result: PairingValidationResult } {
  const maxAttempts = attempt.maxAttempts ?? 3;
  const lockoutDurationMs = attempt.lockoutDurationMs ?? 300_000;

  if (attempt.nowMs < state.lockedUntilMs) {
    return {
      state,
      result: { valid: false, reason: 'RATE_LIMITED', remainingAttempts: 0 },
    };
  }

  const challenge = state.activeChallenge;
  if (!challenge) {
    return {
      state,
      result: {
        valid: false,
        reason: 'NO_ACTIVE_CHALLENGE',
        remainingAttempts: Math.max(0, maxAttempts - state.failedAttempts),
      },
    };
  }

  if (attempt.nowMs >= challenge.expiresAtMs) {
    return {
      state: { ...state, activeChallenge: null },
      result: {
        valid: false,
        reason: 'CHALLENGE_EXPIRED',
        remainingAttempts: Math.max(0, maxAttempts - state.failedAttempts),
      },
    };
  }

  const recordFailure = (reason: PairingFailureReason) => {
    const nextFailed = state.failedAttempts + 1;
    if (nextFailed >= maxAttempts) {
      return {
        state: {
          activeChallenge: null,
          failedAttempts: nextFailed,
          lockedUntilMs: attempt.nowMs + lockoutDurationMs,
        },
        result: {
          valid: false as const,
          reason: 'RATE_LIMITED' as const,
          remainingAttempts: 0,
        },
      };
    }
    return {
      state: { ...state, failedAttempts: nextFailed },
      result: {
        valid: false as const,
        reason,
        remainingAttempts: maxAttempts - nextFailed,
      },
    };
  };

  if (challenge.challengeId !== attempt.challengeId) {
    return recordFailure('CHALLENGE_MISMATCH');
  }

  const expectedNorm = normalizePairingCode(challenge.pairingCode);
  const submittedNorm = normalizePairingCode(attempt.submittedCode);
  if (!constantTimeEqual(expectedNorm, submittedNorm)) {
    return recordFailure('INVALID_CODE');
  }

  const cleanName = attempt.viewerDisplayName.trim().slice(0, 48);
  if (!cleanName) {
    return {
      state,
      result: {
        valid: false,
        reason: 'INVALID_VIEWER_NAME',
        remainingAttempts: Math.max(0, maxAttempts - state.failedAttempts),
      },
    };
  }

  // Single-use challenge consumed on success
  return {
    state: {
      activeChallenge: null,
      failedAttempts: 0,
      lockedUntilMs: 0,
    },
    result: {
      valid: true,
      viewerDisplayName: cleanName,
      viewerFingerprint: attempt.viewerFingerprint,
      challengeId: challenge.challengeId,
    },
  };
}
