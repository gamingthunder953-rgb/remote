import test from 'node:test';
import assert from 'node:assert/strict';
import {
  transitionMachine,
  toHostWireStatus,
  isCaptureActiveOrPending,
  type MachineSnapshot,
} from './sessionStateMachine';
import {
  createInitialPairingState,
  generateChallenge,
  validatePairingAttempt,
} from './pairingValidator';
import {
  createInitialAdaptiveTarget,
  stepAdaptiveTarget,
} from './adaptiveBitrate';
import { redactSensitiveText } from './redactor';

test('state machine enforces consent-based sharing lifecycle and bumps generation on stop', () => {
  let snap: MachineSnapshot = { state: 'UNPAIRED', generationId: 1 };

  const step = (event: Parameters<typeof transitionMachine>[1], isPaired: boolean) => {
    const res = transitionMachine(snap, event, isPaired);
    assert.equal(res.outcome.accepted, true, `Expected ${event} to succeed from ${snap.state}`);
    snap = res.snapshot;
  };

  step('PAIRING_COMPLETED', true);
  assert.equal(snap.state, 'PAIRED');
  assert.equal(toHostWireStatus(snap.state), 'ONLINE_IDLE');

  step('CONNECT_REQUESTED', true);
  step('PEER_AUTHENTICATED', true);
  step('VIEWER_REQUESTED_SESSION', true);
  assert.equal(snap.state, 'AWAITING_HOST_APPROVAL');
  assert.equal(toHostWireStatus(snap.state), 'AWAITING_APPROVAL');

  step('HOST_APPROVED_SESSION', true);
  assert.equal(snap.state, 'PERMISSION_PENDING');

  step('PROJECTION_PERMISSION_GRANTED', true);
  step('CAPTURE_INITIALIZED', true);
  assert.equal(snap.state, 'SHARING');
  assert.equal(isCaptureActiveOrPending(snap.state), true);

  step('HOST_PAUSED_SHARING', true);
  assert.equal(snap.state, 'PAUSED');
  assert.equal(toHostWireStatus(snap.state), 'PAUSED');

  step('HOST_RESUMED_SHARING', true);
  assert.equal(snap.state, 'SHARING');

  const genWhileSharing = snap.generationId;
  step('PROJECTION_TERMINATED_BY_SYSTEM', true);
  assert.equal(snap.state, 'STOPPING');
  assert.ok(snap.generationId > genWhileSharing);

  // Cannot silently resume after system projection termination
  const illegalResume = transitionMachine(snap, 'HOST_RESUMED_SHARING', true);
  assert.equal(illegalResume.outcome.accepted, false);

  step('CLEANUP_COMPLETED', true);
  step('CLEANUP_COMPLETED', true);
  assert.equal(snap.state, 'PAIRED');
});

test('permission denial returns safely to CONNECTED without active capture', () => {
  let snap: MachineSnapshot = { state: 'PERMISSION_PENDING', generationId: 1 };
  const denied = transitionMachine(snap, 'PROJECTION_PERMISSION_DENIED', true);
  assert.equal(denied.outcome.accepted, true);
  assert.equal(denied.snapshot.state, 'CONNECTED');
  assert.equal(isCaptureActiveOrPending(denied.snapshot.state), false);
});

test('pairing validator expires codes, prevents replay, and locks after 3 bad attempts', () => {
  let pState = createInitialPairingState();
  const created = generateChallenge(pState, {
    signalingUrl: 'wss://signal.example.com/ws',
    hostFingerprint: 'A4B9-21F0-88CC',
    nowMs: 1_000_000,
    ttlMs: 120_000,
    codeOverride: 'K9M4-W7QP',
  });
  assert.ok(created.challenge);
  pState = created.state;

  // Two failed attempts decrement remainingAttempts
  for (let i = 0; i < 2; i += 1) {
    const bad = validatePairingAttempt(pState, {
      challengeId: created.challenge.challengeId,
      submittedCode: '0000-0000',
      viewerDisplayName: 'Desk Viewer',
      viewerFingerprint: '1111-2222',
      nowMs: 1_005_000 + i * 1000,
    });
    pState = bad.state;
    assert.equal(bad.result.valid, false);
    if (!bad.result.valid) {
      assert.equal(bad.result.reason, 'INVALID_CODE');
      assert.equal(bad.result.remainingAttempts, 1 - i + 1);
    }
  }

  // Third failed attempt triggers lockout
  const third = validatePairingAttempt(pState, {
    challengeId: created.challenge.challengeId,
    submittedCode: '0000-0000',
    viewerDisplayName: 'Desk Viewer',
    viewerFingerprint: '1111-2222',
    nowMs: 1_010_000,
  });
  pState = third.state;
  assert.equal(third.result.valid, false);
  if (!third.result.valid) {
    assert.equal(third.result.reason, 'RATE_LIMITED');
  }

  // Locked challenge generation fails until cooldown elapses
  const lockedGen = generateChallenge(pState, {
    signalingUrl: 'wss://signal.example.com/ws',
    hostFingerprint: 'A4B9-21F0-88CC',
    nowMs: 1_020_000,
  });
  assert.equal(lockedGen.challenge, null);

  // After lockout expires, new challenge succeeds and validates single-use
  const unlockedGen = generateChallenge(pState, {
    signalingUrl: 'wss://signal.example.com/ws',
    hostFingerprint: 'A4B9-21F0-88CC',
    nowMs: 1_400_000,
    codeOverride: 'M7P2-Q4RX',
  });
  assert.ok(unlockedGen.challenge);

  const validRes = validatePairingAttempt(unlockedGen.state, {
    challengeId: unlockedGen.challenge.challengeId,
    submittedCode: 'm7p2 q4rx',
    viewerDisplayName: 'Desk Viewer',
    viewerFingerprint: '1111-2222',
    nowMs: 1_410_000,
  });
  assert.equal(validRes.result.valid, true);

  // Replay fails
  const replay = validatePairingAttempt(validRes.state, {
    challengeId: unlockedGen.challenge.challengeId,
    submittedCode: 'M7P2-Q4RX',
    viewerDisplayName: 'Desk Viewer',
    viewerFingerprint: '1111-2222',
    nowMs: 1_411_000,
  });
  assert.equal(replay.result.valid, false);
  if (!replay.result.valid) {
    assert.equal(replay.result.reason, 'NO_ACTIVE_CHALLENGE');
  }
});

test('adaptive bitrate steps down immediately on congestion and recovers after hysteresis', () => {
  const bounds = { minBitrateKbps: 500, maxBitrateKbps: 3200, maxFps: 24 };
  let target = createInitialAdaptiveTarget(bounds, 2000);

  target = stepAdaptiveTarget(target, bounds, {
    packetLossFraction: 0.1,
    roundTripTimeMs: 480,
    availableOutboundKbps: 1000,
    frameDropRatio: 0.3,
  });
  assert.ok(target.bitrateKbps <= 850);
  assert.ok(target.targetFps < 24);
  assert.ok(target.resolutionScaleFactor > 1.0);

  const degradedBitrate = target.bitrateKbps;
  // Single healthy sample does not jump back up
  target = stepAdaptiveTarget(target, bounds, {
    packetLossFraction: 0,
    roundTripTimeMs: 30,
    availableOutboundKbps: 5000,
    frameDropRatio: 0,
  });
  assert.equal(target.bitrateKbps, degradedBitrate);

  // 4 consecutive healthy samples trigger gradual recovery
  for (let i = 0; i < 3; i += 1) {
    target = stepAdaptiveTarget(target, bounds, {
      packetLossFraction: 0,
      roundTripTimeMs: 30,
      availableOutboundKbps: 5000,
      frameDropRatio: 0,
    });
  }
  assert.ok(target.bitrateKbps > degradedBitrate);
});

test('secret redactor scrubs codes, tokens, ICE secrets, and long base64 strings', () => {
  const raw =
    'code=K9M4-W7QP token=secret_session_jwt ice-pwd:abcd1234efgh publicKey=MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA1234';
  const clean = redactSensitiveText(raw);
  assert.equal(clean.includes('K9M4-W7QP'), false);
  assert.equal(clean.includes('secret_session_jwt'), false);
  assert.equal(clean.includes('abcd1234efgh'), false);
  assert.equal(clean.includes('MIIBIjANBgkqhki'), false);
  assert.equal(clean.includes('[REDACTED'), true);
});
