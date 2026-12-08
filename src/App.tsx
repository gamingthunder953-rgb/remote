import React, { useEffect, useState } from 'react';
import { Moon, Sun } from 'lucide-react';
import {
  HostPhoneSimulator,
  type HostScreenRoute,
  type HostSettingsState,
  type PairedViewerRecord,
  type SessionHistoryItem,
} from './components/HostPhoneSimulator';
import {
  ViewerProtocolPanel,
  type WireLogEntry,
} from './components/ViewerProtocolPanel';
import { ProjectExplorerView } from './components/ProjectExplorerView';
import { ProtocolAndBuildView } from './components/ProtocolAndBuildView';
import {
  toHostWireStatus,
  transitionMachine,
  type MachineSnapshot,
  type SessionEvent,
} from './engine/sessionStateMachine';
import {
  createInitialPairingState,
  generateChallenge,
  validatePairingAttempt,
  type PairingValidatorState,
} from './engine/pairingValidator';
import {
  createInitialAdaptiveTarget,
  stepAdaptiveTarget,
  type AdaptiveBounds,
  type AdaptiveTarget,
} from './engine/adaptiveBitrate';
import { redactSensitiveText } from './engine/redactor';

type WorkbenchTab = 'simulator' | 'protocol' | 'files' | 'build';

const HOST_FINGERPRINT = '7F4A-91C2-E308';
const VIEWER_FINGERPRINT = 'B82D-44F9-10A7';

const PRESET_BOUNDS: Record<HostSettingsState['qualityPreset'], AdaptiveBounds & { initialKbps: number; res: string }> = {
  '1080p': { minBitrateKbps: 900, maxBitrateKbps: 5000, maxFps: 30, initialKbps: 3500, res: '1080x1920' },
  '720p': { minBitrateKbps: 500, maxBitrateKbps: 3200, maxFps: 24, initialKbps: 2000, res: '720x1280' },
  '540p': { minBitrateKbps: 300, maxBitrateKbps: 1500, maxFps: 15, initialKbps: 950, res: '540x960' },
};

export default function App() {
  const autostart =
    typeof window !== 'undefined' &&
    new URLSearchParams(window.location.search).get('autostart') === '1';

  const [darkMode, setDarkMode] = useState(false);
  const [activeTab, setActiveTab] = useState<WorkbenchTab>('simulator');
  const [phoneRoute, setPhoneRoute] = useState<HostScreenRoute>(autostart ? 'main' : 'onboarding');

  const [machine, setMachine] = useState<MachineSnapshot>({
    state: 'UNPAIRED',
    generationId: 1,
  });
  const [pairedViewer, setPairedViewer] = useState<PairedViewerRecord | null>(null);
  const [pairingState, setPairingState] = useState<PairingValidatorState>(() =>
    createInitialPairingState()
  );
  const [challengeSecondsLeft, setChallengeSecondsLeft] = useState(0);
  const [pendingPairingReq, setPendingPairingReq] = useState<{
    viewerDisplayName: string;
    viewerFingerprint: string;
  } | null>(null);
  const [pairingError, setPairingError] = useState<string | null>(null);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);

  const [settings, setSettings] = useState<HostSettingsState>({
    signalingUrl: 'wss://signal.example.com/ws',
    stunUrl: 'stun:stun.l.google.com:19302',
    turnUrl: '',
    qualityPreset: '720p',
    targetFps: 24,
    adaptiveBitrate: true,
    connectionTimeoutSec: 15,
    gracePeriodSec: 20,
  });

  const bounds: AdaptiveBounds = {
    minBitrateKbps: PRESET_BOUNDS[settings.qualityPreset].minBitrateKbps,
    maxBitrateKbps: PRESET_BOUNDS[settings.qualityPreset].maxBitrateKbps,
    maxFps: settings.targetFps,
  };
  const [adaptiveTarget, setAdaptiveTarget] = useState<AdaptiveTarget>(() =>
    createInitialAdaptiveTarget(bounds, PRESET_BOUNDS['720p'].initialKbps)
  );

  const [isLandscape, setIsLandscape] = useState(false);
  const [isDeviceLocked, setIsDeviceLocked] = useState(false);
  const [isSecureWindowActive, setIsSecureWindowActive] = useState(false);
  const [sessionStartMs, setSessionStartMs] = useState<number | null>(null);
  const [history, setHistory] = useState<SessionHistoryItem[]>([]);
  const [wireLogs, setWireLogs] = useState<WireLogEntry[]>([]);
  const [redactedLogs, setRedactedLogs] = useState<string[]>([
    '[INFO/Init] Host identity key initialized in AndroidKeyStore',
  ]);

  useEffect(() => {
    document.documentElement.classList.toggle('dark', darkMode);
  }, [darkMode]);

  useEffect(() => {
    const ch = pairingState.activeChallenge;
    if (!ch) {
      setChallengeSecondsLeft(0);
      return;
    }
    const tick = () => {
      const rem = Math.max(0, Math.ceil((ch.expiresAtMs - Date.now()) / 1000));
      setChallengeSecondsLeft(rem);
      if (rem === 0) {
        setPairingState((prev) => ({ ...prev, activeChallenge: null }));
        setPairingError('Pairing challenge expired. Generate a fresh code.');
      }
    };
    tick();
    const timer = window.setInterval(tick, 500);
    return () => window.clearInterval(timer);
  }, [pairingState.activeChallenge]);

  const appendLog = (
    direction: WireLogEntry['direction'],
    type: string,
    rawSummary: string
  ) => {
    const clean = redactSensitiveText(rawSummary);
    const ts = new Date().toLocaleTimeString([], { hour12: false });
    setWireLogs((prev) => [
      {
        id: `${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
        direction,
        type,
        timestamp: ts,
        payloadSummary: clean,
      },
      ...prev.slice(0, 49),
    ]);
    setRedactedLogs((prev) => [`[${type}] ${clean}`, ...prev.slice(0, 49)]);
  };

  const dispatchEvent = (
    event: SessionEvent,
    overridePaired?: boolean
  ): MachineSnapshot | null => {
    const isPairedNow = overridePaired ?? pairedViewer !== null;
    const { snapshot, outcome } = transitionMachine(machine, event, isPairedNow);
    if (!outcome.accepted) {
      appendLog('SYSTEM', 'STATE_REJECTED', outcome.rejectionReason ?? 'Transition rejected');
      return null;
    }
    setMachine(snapshot);
    return snapshot;
  };

  const recordOutcome = (outcomeLabel: string) => {
    if (!pairedViewer) return;
    const now = Date.now();
    const start = sessionStartMs ?? now;
    const durationSec = Math.max(0, Math.round((now - start) / 1000));
    setHistory((prev) => [
      {
        id: `${now}`,
        startedAt: new Date(start).toLocaleTimeString([], { hour12: false }),
        durationSec,
        outcome: outcomeLabel,
        viewerFingerprintShort: pairedViewer.keyFingerprint.slice(0, 9),
      },
      ...prev.slice(0, 19),
    ]);
    setSessionStartMs(null);
  };

  const handleGenerateChallenge = () => {
    const res = generateChallenge(pairingState, {
      signalingUrl: settings.signalingUrl,
      hostFingerprint: HOST_FINGERPRINT,
      nowMs: Date.now(),
      ttlMs: 120_000,
    });
    setPairingState(res.state);
    if (res.error || !res.challenge) {
      setPairingError(res.error ?? 'Unable to create pairing challenge.');
      appendLog('SYSTEM', 'PAIR_LOCKED', res.error ?? 'Locked');
      return;
    }
    setPairingError(null);
    setPendingPairingReq(null);
    appendLog(
      'HOST -> VIEWER',
      'PAIR_CHALLENGE',
      `challengeId=${res.challenge.challengeId} code=${res.challenge.pairingCode} ttl=120s`
    );
  };

  const handleCancelChallenge = () => {
    setPairingState((prev) => ({ ...prev, activeChallenge: null }));
    setPendingPairingReq(null);
    setPairingError(null);
    appendLog('SYSTEM', 'PAIR_CANCELLED', 'Host cancelled active pairing challenge');
  };

  const handleSubmitViewerPairRequest = (submittedCode: string, viewerName: string) => {
    const ch = pairingState.activeChallenge;
    const validation = validatePairingAttempt(pairingState, {
      challengeId: ch?.challengeId ?? 'none',
      submittedCode,
      viewerDisplayName: viewerName,
      viewerFingerprint: VIEWER_FINGERPRINT,
      nowMs: Date.now(),
    });
    setPairingState(validation.state);

    if (!validation.result.valid) {
      const reason = validation.result.reason;
      const msg =
        reason === 'RATE_LIMITED'
          ? 'Too many failed pairing attempts. Locked for 5 minutes.'
          : reason === 'CHALLENGE_EXPIRED'
          ? 'Pairing code expired. Generate a new code.'
          : reason === 'NO_ACTIVE_CHALLENGE'
          ? 'Generate a pairing code on the Host phone first.'
          : `Invalid pairing code (${validation.result.remainingAttempts} attempts remaining).`;
      setPairingError(msg);
      appendLog(
        'VIEWER -> HOST',
        'PAIR_REQUEST_REJECTED',
        `reason=${reason} code=${submittedCode} remaining=${validation.result.remainingAttempts}`
      );
      return;
    }

    setPairingError(null);
    setPendingPairingReq({
      viewerDisplayName: validation.result.viewerDisplayName,
      viewerFingerprint: validation.result.viewerFingerprint,
    });
    setPhoneRoute('pairing');
    appendLog(
      'VIEWER -> HOST',
      'PAIR_REQUEST',
      `viewer=${validation.result.viewerDisplayName} fingerprint=${validation.result.viewerFingerprint} signature=verified`
    );
  };

  const handleApprovePairing = () => {
    if (!pendingPairingReq) return;
    const nowLabel = new Date().toLocaleTimeString([], { hour12: false });
    const record: PairedViewerRecord = {
      displayName: pendingPairingReq.viewerDisplayName,
      keyFingerprint: pendingPairingReq.viewerFingerprint,
      pairedAtLabel: nowLabel,
      lastConnectedLabel: nowLabel,
    };
    setPairedViewer(record);
    setPendingPairingReq(null);
    dispatchEvent('PAIRING_COMPLETED', true);
    setPhoneRoute('main');
    setStatusMessage(`Paired with ${record.displayName}. Connect when ready to share.`);
    appendLog(
      'HOST -> VIEWER',
      'PAIR_RESPONSE',
      `approved=true hostFingerprint=${HOST_FINGERPRINT}`
    );
  };

  const handleRejectPairing = () => {
    setPendingPairingReq(null);
    setStatusMessage('Pairing request rejected.');
    appendLog('HOST -> VIEWER', 'PAIR_RESPONSE', 'approved=false reason=Rejected by Host');
  };

  const handleConnectViewer = () => {
    if (!pairedViewer) return;
    const s1 = dispatchEvent('CONNECT_REQUESTED', true);
    if (!s1) return;
    appendLog('HOST -> VIEWER', 'HOST_STATUS', 'status=CONNECTING');
    const s2 = transitionMachine(s1, 'PEER_AUTHENTICATED', true);
    if (s2.outcome.accepted) {
      setMachine(s2.snapshot);
      setStatusMessage(`${pairedViewer.displayName} authenticated and ready.`);
      appendLog(
        'VIEWER -> HOST',
        'AUTH_VERIFY',
        `authenticated=true token=ephemeral_session_token viewer=${pairedViewer.keyFingerprint}`
      );
      appendLog('HOST -> VIEWER', 'HOST_STATUS', 'status=ONLINE_IDLE');
    }
  };

  const handleViewerConnectAndAuth = () => {
    handleConnectViewer();
  };

  const handleViewerRequestSession = () => {
    const s1 = dispatchEvent('VIEWER_REQUESTED_SESSION', true);
    if (!s1) return;
    setStatusMessage('Viewer requested to view your screen. Approve or decline.');
    appendLog('VIEWER -> HOST', 'SESSION_REQUEST', 'viewerSupportsH264=true');
    appendLog('HOST -> VIEWER', 'HOST_STATUS', 'status=AWAITING_APPROVAL');
  };

  const handleApproveSession = () => {
    const s1 = dispatchEvent('HOST_APPROVED_SESSION', true);
    if (!s1) return;
    setStatusMessage('Review Android screen-capture consent dialog.');
    appendLog('HOST -> VIEWER', 'SESSION_DECISION', 'approved=true');
    appendLog('HOST -> VIEWER', 'HOST_STATUS', 'status=PERMISSION_PENDING');
  };

  const handleRejectSession = () => {
    const s1 = dispatchEvent('HOST_REJECTED_SESSION', true);
    if (!s1) return;
    recordOutcome('HOST_REJECTED');
    setStatusMessage('Session request declined.');
    appendLog('HOST -> VIEWER', 'SESSION_DECISION', 'approved=false');
    appendLog('HOST -> VIEWER', 'HOST_STATUS', 'status=ONLINE_IDLE');
  };

  const handleProjectionAllow = () => {
    const s1 = dispatchEvent('PROJECTION_PERMISSION_GRANTED', true);
    if (!s1) return;
    const s2 = transitionMachine(s1, 'CAPTURE_INITIALIZED', true);
    if (s2.outcome.accepted) {
      setMachine(s2.snapshot);
      setSessionStartMs(Date.now());
      setAdaptiveTarget(
        createInitialAdaptiveTarget(bounds, PRESET_BOUNDS[settings.qualityPreset].initialKbps)
      );
      setStatusMessage('Sharing visual screen only.');
      appendLog(
        'HOST -> VIEWER',
        'STREAM_METADATA',
        `codec=H264 res=${PRESET_BOUNDS[settings.qualityPreset].res} fps=${settings.targetFps} audioIncluded=false`
      );
      appendLog('HOST -> VIEWER', 'HOST_STATUS', 'status=SHARING');
    }
  };

  const handleProjectionDeny = () => {
    const s1 = dispatchEvent('PROJECTION_PERMISSION_DENIED', true);
    if (!s1) return;
    recordOutcome('PERMISSION_DENIED');
    setStatusMessage('Screen capture permission was not granted. You can retry anytime.');
    appendLog('SYSTEM', 'MEDIAPROJECTION_DENIED', 'Returned safely to CONNECTED state');
    appendLog('HOST -> VIEWER', 'HOST_STATUS', 'status=ONLINE_IDLE');
  };

  const handlePauseSharing = () => {
    const s1 = dispatchEvent('HOST_PAUSED_SHARING', true);
    if (!s1) return;
    setStatusMessage('Screen sharing paused. No frames are sent.');
    appendLog('HOST -> VIEWER', 'SESSION_PAUSE', 'Paused by Host');
    appendLog('HOST -> VIEWER', 'HOST_STATUS', 'status=PAUSED');
  };

  const handleResumeSharing = () => {
    const s1 = dispatchEvent('HOST_RESUMED_SHARING', true);
    if (!s1) return;
    setStatusMessage('Screen sharing resumed.');
    appendLog('HOST -> VIEWER', 'SESSION_RESUME', 'Resumed by Host');
    appendLog('HOST -> VIEWER', 'HOST_STATUS', 'status=SHARING');
  };

  const completeStopSequence = (
    event: SessionEvent,
    outcomeLabel: string,
    message: string,
    returnToConnected: boolean
  ) => {
    const s1 = dispatchEvent(event, pairedViewer !== null);
    if (!s1) return;
    let cur = s1;
    if (cur.state === 'STOPPING') {
      cur = transitionMachine(cur, 'CLEANUP_COMPLETED', pairedViewer !== null).snapshot;
    }
    if (cur.state === 'TERMINATED') {
      cur = transitionMachine(cur, 'CLEANUP_COMPLETED', pairedViewer !== null).snapshot;
    }
    if (returnToConnected && cur.state === 'PAIRED' && pairedViewer !== null) {
      cur = transitionMachine(cur, 'PEER_AUTHENTICATED', true).snapshot;
    }
    setMachine(cur);
    setIsSecureWindowActive(false);
    recordOutcome(outcomeLabel);
    setStatusMessage(message);
    appendLog('HOST -> VIEWER', 'HOST_STATUS', `status=${toHostWireStatus(cur.state)}`);
  };

  const handleStopSharing = () => {
    completeStopSequence(
      'STOP_REQUESTED',
      'COMPLETED_BY_HOST',
      'Screen sharing stopped. VirtualDisplay and MediaProjection released.',
      true
    );
  };

  const handleViewerStopSession = () => {
    completeStopSequence(
      'STOP_REQUESTED',
      'STOPPED_BY_VIEWER',
      'Viewer stopped viewing session.',
      true
    );
  };

  const handleOsProjectionStop = () => {
    completeStopSequence(
      'PROJECTION_TERMINATED_BY_SYSTEM',
      'PROJECTION_REVOKED_BY_OS',
      'Android stopped screen capture. Fresh consent is required to share again.',
      true
    );
  };

  const handleDisconnectViewer = () => {
    if (
      machine.state === 'SHARING' ||
      machine.state === 'PAUSED' ||
      machine.state === 'RECONNECTING' ||
      machine.state === 'UNAVAILABLE'
    ) {
      completeStopSequence(
        'STOP_REQUESTED',
        'COMPLETED_BY_HOST',
        'Viewer disconnected. Pairing preserved.',
        false
      );
      return;
    }
    const s1 = dispatchEvent('VIEWER_DISCONNECTED', true);
    if (s1) {
      setStatusMessage('Viewer disconnected. Pairing preserved.');
      appendLog('HOST -> VIEWER', 'HOST_STATUS', 'status=ONLINE_IDLE');
    }
  };

  const handleRevokePairing = () => {
    const active =
      machine.state === 'SHARING' ||
      machine.state === 'PAUSED' ||
      machine.state === 'RECONNECTING';
    let cur = transitionMachine(machine, 'PAIRING_REVOKED', false).snapshot;
    if (cur.state === 'STOPPING') {
      cur = transitionMachine(cur, 'CLEANUP_COMPLETED', false).snapshot;
    }
    if (cur.state === 'TERMINATED') {
      cur = transitionMachine(cur, 'CLEANUP_COMPLETED', false).snapshot;
    }
    setMachine(cur);
    if (active) recordOutcome('COMPLETED_BY_HOST');
    setPairedViewer(null);
    setPendingPairingReq(null);
    setIsSecureWindowActive(false);
    setStatusMessage('Pairing revoked and credentials invalidated.');
    appendLog('HOST -> VIEWER', 'SESSION_STOP', 'Pairing revoked by Host; future auth blocked');
  };

  const handleClearHistoryAndPairing = () => {
    handleRevokePairing();
    setHistory([]);
    setStatusMessage('Cleared pairing credentials and local operational history.');
  };

  const handleSimulateCongestion = () => {
    const next = stepAdaptiveTarget(adaptiveTarget, bounds, {
      packetLossFraction: 0.1,
      roundTripTimeMs: 490,
      availableOutboundKbps: 900,
      frameDropRatio: 0.28,
    });
    setAdaptiveTarget(next);
    appendLog(
      'SYSTEM',
      'ADAPTIVE_STEP_DOWN',
      `bitrate=${next.bitrateKbps}kbps fps=${next.targetFps} scale=${next.resolutionScaleFactor.toFixed(2)}x`
    );
  };

  const handleSimulateHealthySample = () => {
    let next = adaptiveTarget;
    for (let i = 0; i < 4; i += 1) {
      next = stepAdaptiveTarget(next, bounds, {
        packetLossFraction: 0.0,
        roundTripTimeMs: 28,
        availableOutboundKbps: bounds.maxBitrateKbps * 2,
        frameDropRatio: 0,
      });
    }
    setAdaptiveTarget(next);
    appendLog(
      'SYSTEM',
      'ADAPTIVE_RECOVER',
      `bitrate=${next.bitrateKbps}kbps fps=${next.targetFps} scale=${next.resolutionScaleFactor.toFixed(2)}x`
    );
  };

  const handleSimulateNetworkSwitch = () => {
    const s1 = dispatchEvent('NETWORK_INTERRUPTED', true);
    if (!s1) return;
    setStatusMessage('Wi-Fi -> Cellular switch: triggering ICE restart within grace period...');
    appendLog('SYSTEM', 'NETWORK_SWITCH', 'ConnectivityManager detected network change; ICE restart');
    window.setTimeout(() => {
      setMachine((curr) => {
        if (curr.state !== 'RECONNECTING') return curr;
        const restored = transitionMachine(curr, 'RECONNECT_SUCCEEDED', true);
        if (restored.outcome.accepted) {
          setStatusMessage('ICE restart succeeded. Sharing restored.');
          appendLog('HOST -> VIEWER', 'HOST_STATUS', 'status=SHARING (ICE restarted)');
          return restored.snapshot;
        }
        return curr;
      });
    }, 900);
  };

  const handleSimulateGraceTimeout = () => {
    completeStopSequence(
      'GRACE_PERIOD_EXPIRED',
      'CONNECTION_LOST_TIMEOUT',
      'Viewer did not reconnect within grace period. Capture stopped.',
      false
    );
  };

  const handleToggleDeviceLock = () => {
    const nextLocked = !isDeviceLocked;
    setIsDeviceLocked(nextLocked);
    if (nextLocked && (machine.state === 'SHARING' || machine.state === 'PAUSED')) {
      const s1 = dispatchEvent('SCREEN_OR_DISPLAY_UNAVAILABLE', true);
      if (s1) {
        setStatusMessage('Host device locked. Screen reported UNAVAILABLE to Viewer.');
        appendLog('HOST -> VIEWER', 'HOST_STATUS', 'status=UNAVAILABLE (Host device locked)');
      }
    } else if (!nextLocked && machine.state === 'UNAVAILABLE') {
      const s1 = dispatchEvent('SCREEN_RESTORED_AVAILABLE', true);
      if (s1) {
        setStatusMessage('Device unlocked. Tap Resume Sharing to continue.');
        appendLog('HOST -> VIEWER', 'HOST_STATUS', 'status=PAUSED (Host unlocked)');
      }
    }
  };

  const handleToggleOrientation = () => {
    const nextLand = !isLandscape;
    setIsLandscape(nextLand);
    if (machine.state === 'SHARING') {
      appendLog(
        'HOST -> VIEWER',
        'STREAM_METADATA',
        `rotation=${nextLand ? 90 : 0}deg res=${PRESET_BOUNDS[settings.qualityPreset].res}`
      );
    }
  };

  const handleSaveSettings = (next: HostSettingsState) => {
    setSettings(next);
    const nextBounds: AdaptiveBounds = {
      minBitrateKbps: PRESET_BOUNDS[next.qualityPreset].minBitrateKbps,
      maxBitrateKbps: PRESET_BOUNDS[next.qualityPreset].maxBitrateKbps,
      maxFps: next.targetFps,
    };
    setAdaptiveTarget(
      createInitialAdaptiveTarget(nextBounds, PRESET_BOUNDS[next.qualityPreset].initialKbps)
    );
    setStatusMessage('Settings saved.');
  };

  const resolutionParts = PRESET_BOUNDS[settings.qualityPreset].res.split('x');
  const resolutionLabel = isLandscape
    ? `${resolutionParts[1]}x${resolutionParts[0]}`
    : `${resolutionParts[0]}x${resolutionParts[1]}`;

  return (
    <div className="min-h-screen bg-slate-100 dark:bg-slate-950 text-slate-900 dark:text-slate-100">
      {/* Top Bar Contract: Zone 1 (Wordmark) - Zone 2 (4 single-line links) - Zone 3 (1 primary action) */}
      <header className="sticky top-0 z-30 bg-white/95 dark:bg-slate-900/95 backdrop-blur-sm border-b border-slate-200 dark:border-slate-800">
        <div className="max-w-7xl mx-auto px-4 md:px-6 h-14 md:h-16 flex items-center justify-between gap-4 md:gap-8">
          <a
            href="#simulator"
            onClick={(e) => {
              e.preventDefault();
              setActiveTab('simulator');
            }}
            className="text-base md:text-lg font-bold tracking-tight text-slate-900 dark:text-slate-100 whitespace-nowrap shrink-0"
          >
            Host Screen Share
          </a>

          <nav aria-label="Primary" className="hidden md:flex items-center gap-6">
            {(
              [
                ['simulator', 'Simulator'],
                ['protocol', 'Protocol'],
                ['files', 'Project Files'],
                ['build', 'Build & Signing'],
              ] as const
            ).map(([id, label]) => (
              <button
                key={id}
                type="button"
                onClick={() => setActiveTab(id)}
                className={`py-2 text-sm font-medium whitespace-nowrap shrink-0 border-b-2 transition-colors ${
                  activeTab === id
                    ? 'border-sky-800 dark:border-sky-400 text-slate-900 dark:text-slate-100'
                    : 'border-transparent text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-slate-100'
                }`}
              >
                {label}
              </button>
            ))}
          </nav>

          <button
            type="button"
            onClick={() => setDarkMode((d) => !d)}
            className="min-h-[40px] px-3.5 py-2 rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-800 text-xs font-semibold text-slate-800 dark:text-slate-100 flex items-center gap-2 whitespace-nowrap shrink-0 hover:bg-slate-50 dark:hover:bg-slate-700 transition-colors"
          >
            {darkMode ? <Sun className="w-4 h-4" /> : <Moon className="w-4 h-4" />}
            <span>{darkMode ? 'Light Theme' : 'Dark Theme'}</span>
          </button>
        </div>
      </header>

      {/* Mobile Navigation Bar (non-sticky so sticky header stays <= 15% viewport height) */}
      <nav
        aria-label="Mobile sections"
        className="md:hidden bg-white dark:bg-slate-900 border-b border-slate-200 dark:border-slate-800 px-4 py-2 flex items-center gap-2 overflow-x-auto"
      >
        {(
          [
            ['simulator', 'Simulator'],
            ['protocol', 'Protocol'],
            ['files', 'Project Files'],
            ['build', 'Build & Signing'],
          ] as const
        ).map(([id, label]) => (
          <button
            key={id}
            type="button"
            onClick={() => setActiveTab(id)}
            className={`min-h-[40px] px-3 py-1.5 rounded-lg text-xs font-semibold whitespace-nowrap shrink-0 ${
              activeTab === id
                ? 'bg-sky-800 text-white'
                : 'bg-slate-100 dark:bg-slate-800 text-slate-700 dark:text-slate-200'
            }`}
          >
            {label}
          </button>
        ))}
      </nav>

      <main className="max-w-7xl mx-auto px-4 md:px-6 py-6 md:py-8">
        {activeTab === 'simulator' && (
          <div className="space-y-6">
            <div className="flex flex-wrap items-end justify-between gap-4">
              <div>
                <h1 className="text-2xl font-bold tracking-tight text-slate-900 dark:text-slate-100">
                  Consent-Based Android Host &amp; Viewer Protocol Workbench
                </h1>
                <p className="text-sm text-slate-600 dark:text-slate-400 mt-1 max-w-2xl">
                  Test the complete APK 1 lifecycle state machine, short-lived pairing validation, MediaProjection authorization flow, foreground notification controls, and adaptive H.264 stream telemetry.
                </p>
              </div>
              <div className="text-xs text-slate-600 dark:text-slate-400 font-mono tabular-nums">
                APK 1: com.hostscreenshare · API 26–35 · State: {machine.state}
              </div>
            </div>

            <div className="grid grid-cols-1 lg:grid-cols-[400px_1fr] gap-8 items-start">
              <HostPhoneSimulator
                route={phoneRoute}
                onRouteChange={setPhoneRoute}
                sessionState={machine.state}
                hostFingerprint={HOST_FINGERPRINT}
                pairedViewer={pairedViewer}
                activeChallenge={pairingState.activeChallenge}
                challengeSecondsLeft={challengeSecondsLeft}
                pendingPairingRequest={pendingPairingReq}
                pairingError={pairingError}
                statusMessage={statusMessage}
                settings={settings}
                adaptiveTarget={adaptiveTarget}
                isLandscape={isLandscape}
                isDeviceLocked={isDeviceLocked}
                isSecureWindowActive={isSecureWindowActive}
                history={history}
                redactedLogs={redactedLogs}
                onCompleteOnboarding={() => setPhoneRoute('main')}
                onGenerateChallenge={handleGenerateChallenge}
                onCancelChallenge={handleCancelChallenge}
                onApprovePairing={handleApprovePairing}
                onRejectPairing={handleRejectPairing}
                onConnectViewer={handleConnectViewer}
                onDisconnectViewer={handleDisconnectViewer}
                onApproveSession={handleApproveSession}
                onRejectSession={handleRejectSession}
                onStartSharing={handleApproveSession}
                onProjectionConsentAllow={handleProjectionAllow}
                onProjectionConsentDeny={handleProjectionDeny}
                onPauseSharing={handlePauseSharing}
                onResumeSharing={handleResumeSharing}
                onStopSharing={handleStopSharing}
                onRevokePairing={handleRevokePairing}
                onClearHistoryAndPairing={handleClearHistoryAndPairing}
                onSaveSettings={handleSaveSettings}
              />

              <ViewerProtocolPanel
                sessionState={machine.state}
                wireStatus={toHostWireStatus(machine.state)}
                isPaired={pairedViewer !== null}
                activeChallenge={pairingState.activeChallenge}
                adaptiveTarget={adaptiveTarget}
                resolutionLabel={resolutionLabel}
                isLandscape={isLandscape}
                isDeviceLocked={isDeviceLocked}
                isSecureWindowActive={isSecureWindowActive}
                wireLogs={wireLogs}
                onSubmitViewerPairRequest={handleSubmitViewerPairRequest}
                onViewerConnectAndAuth={handleViewerConnectAndAuth}
                onViewerRequestSession={handleViewerRequestSession}
                onViewerStopSession={handleViewerStopSession}
                onSimulateCongestion={handleSimulateCongestion}
                onSimulateHealthySample={handleSimulateHealthySample}
                onSimulateNetworkSwitch={handleSimulateNetworkSwitch}
                onSimulateGraceTimeout={handleSimulateGraceTimeout}
                onToggleDeviceLock={handleToggleDeviceLock}
                onToggleSecureWindow={() => setIsSecureWindowActive((v) => !v)}
                onToggleOrientation={handleToggleOrientation}
                onSimulateOsProjectionStop={handleOsProjectionStop}
              />
            </div>
          </div>
        )}

        {activeTab === 'protocol' && <ProtocolAndBuildView mode="protocol" />}
        {activeTab === 'files' && <ProjectExplorerView />}
        {activeTab === 'build' && <ProtocolAndBuildView mode="build" />}
      </main>
    </div>
  );
}
