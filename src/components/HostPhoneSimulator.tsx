import React, { useMemo, useState } from 'react';
import {
  ArrowLeft,
  Bell,
  Check,
  Info,
  Lock,
  Monitor,
  Pause,
  Play,
  Settings,
  ShieldCheck,
  Smartphone,
  Square,
  VolumeX,
} from 'lucide-react';
import type { SessionState } from '../engine/sessionStateMachine';
import type { PairingChallenge } from '../engine/pairingValidator';
import type { AdaptiveTarget } from '../engine/adaptiveBitrate';

export type HostScreenRoute =
  | 'onboarding'
  | 'main'
  | 'pairing'
  | 'devices'
  | 'settings'
  | 'diagnostics';

export interface PairedViewerRecord {
  displayName: string;
  keyFingerprint: string;
  pairedAtLabel: string;
  lastConnectedLabel: string;
}

export interface HostSettingsState {
  signalingUrl: string;
  stunUrl: string;
  turnUrl: string;
  qualityPreset: '1080p' | '720p' | '540p';
  targetFps: 15 | 24 | 30;
  adaptiveBitrate: boolean;
  connectionTimeoutSec: number;
  gracePeriodSec: number;
}

export interface SessionHistoryItem {
  id: string;
  startedAt: string;
  durationSec: number;
  outcome: string;
  viewerFingerprintShort: string;
}

export interface HostPhoneSimulatorProps {
  route: HostScreenRoute;
  onRouteChange: (route: HostScreenRoute) => void;
  sessionState: SessionState;
  hostFingerprint: string;
  pairedViewer: PairedViewerRecord | null;
  activeChallenge: PairingChallenge | null;
  challengeSecondsLeft: number;
  pendingPairingRequest: { viewerDisplayName: string; viewerFingerprint: string } | null;
  pairingError: string | null;
  statusMessage: string | null;
  settings: HostSettingsState;
  adaptiveTarget: AdaptiveTarget;
  isLandscape: boolean;
  isDeviceLocked: boolean;
  isSecureWindowActive: boolean;
  history: SessionHistoryItem[];
  redactedLogs: string[];
  onCompleteOnboarding: () => void;
  onGenerateChallenge: () => void;
  onCancelChallenge: () => void;
  onApprovePairing: () => void;
  onRejectPairing: () => void;
  onConnectViewer: () => void;
  onDisconnectViewer: () => void;
  onApproveSession: () => void;
  onRejectSession: () => void;
  onStartSharing: () => void;
  onProjectionConsentAllow: () => void;
  onProjectionConsentDeny: () => void;
  onPauseSharing: () => void;
  onResumeSharing: () => void;
  onStopSharing: () => void;
  onRevokePairing: () => void;
  onClearHistoryAndPairing: () => void;
  onSaveSettings: (next: HostSettingsState) => void;
}

function DeterministicQrSvg({ payload }: { payload: string }) {
  const cells = useMemo(() => {
    const size = 21;
    const grid: boolean[][] = Array.from({ length: size }, () => Array(size).fill(false));
    const drawFinder = (r0: number, c0: number) => {
      for (let r = 0; r < 7; r += 1) {
        for (let c = 0; c < 7; c += 1) {
          const border = r === 0 || r === 6 || c === 0 || c === 6;
          const center = r >= 2 && r <= 4 && c >= 2 && c <= 4;
          grid[r0 + r][c0 + c] = border || center;
        }
      }
    };
    drawFinder(0, 0);
    drawFinder(0, size - 7);
    drawFinder(size - 7, 0);

    let hash = 2166136261;
    for (let i = 0; i < payload.length; i += 1) {
      hash ^= payload.charCodeAt(i);
      hash = Math.imul(hash, 16777619);
    }

    for (let r = 0; r < size; r += 1) {
      for (let c = 0; c < size; c += 1) {
        const inTopLeft = r < 8 && c < 8;
        const inTopRight = r < 8 && c >= size - 8;
        const inBottomLeft = r >= size - 8 && c < 8;
        if (inTopLeft || inTopRight || inBottomLeft) continue;
        hash ^= (r * 31 + c * 17) & 0xff;
        hash = Math.imul(hash, 16777619);
        grid[r][c] = (hash >>> 31) === 1;
      }
    }
    return grid;
  }, [payload]);

  return (
    <svg
      viewBox="0 0 21 21"
      className="w-36 h-36 bg-white p-2 rounded-lg border border-slate-200"
      role="img"
      aria-label="Short-lived pairing QR code"
    >
      {cells.map((row, r) =>
        row.map((on, c) =>
          on ? <rect key={`${r}-${c}`} x={c} y={r} width={1} height={1} fill="#0f172a" /> : null
        )
      )}
    </svg>
  );
}

export const HostPhoneSimulator: React.FC<HostPhoneSimulatorProps> = ({
  route,
  onRouteChange,
  sessionState,
  hostFingerprint,
  pairedViewer,
  activeChallenge,
  challengeSecondsLeft,
  pendingPairingRequest,
  pairingError,
  statusMessage,
  settings,
  adaptiveTarget,
  isLandscape,
  isDeviceLocked,
  isSecureWindowActive,
  history,
  redactedLogs,
  onCompleteOnboarding,
  onGenerateChallenge,
  onCancelChallenge,
  onApprovePairing,
  onRejectPairing,
  onConnectViewer,
  onDisconnectViewer,
  onApproveSession,
  onRejectSession,
  onStartSharing,
  onProjectionConsentAllow,
  onProjectionConsentDeny,
  onPauseSharing,
  onResumeSharing,
  onStopSharing,
  onRevokePairing,
  onClearHistoryAndPairing,
  onSaveSettings,
}) => {
  const [confirmRevoke, setConfirmRevoke] = useState(false);
  const [draftSettings, setDraftSettings] = useState<HostSettingsState>(settings);

  const isForegroundServiceVisible = sessionState === 'SHARING' || sessionState === 'PAUSED';

  const pairingLabel = pairedViewer ? 'Paired' : 'Unpaired';
  const connectionLabel = (() => {
    switch (sessionState) {
      case 'CONNECTING':
        return 'Connecting';
      case 'CONNECTED':
      case 'AWAITING_HOST_APPROVAL':
      case 'PERMISSION_PENDING':
      case 'INITIALIZING_CAPTURE':
      case 'SHARING':
      case 'PAUSED':
        return 'Connected';
      case 'RECONNECTING':
        return 'Reconnecting';
      case 'UNAVAILABLE':
        return 'Unavailable';
      default:
        return 'Disconnected';
    }
  })();

  const sharingLabel = (() => {
    switch (sessionState) {
      case 'SHARING':
        return 'Active (Visual Only)';
      case 'PAUSED':
        return 'Paused';
      case 'AWAITING_HOST_APPROVAL':
        return 'Waiting for Host Approval';
      case 'PERMISSION_PENDING':
        return 'OS Consent Dialog Open';
      case 'INITIALIZING_CAPTURE':
        return 'Initializing Capture';
      case 'RECONNECTING':
        return 'Interrupted (Grace Period)';
      case 'UNAVAILABLE':
        return 'Capture Unavailable';
      default:
        return 'Not Sharing';
    }
  })();

  return (
    <div className="flex flex-col items-center">
      <div className="w-full max-w-[390px] rounded-[32px] border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-900 shadow-sm overflow-hidden relative">
        {/* Android Status Bar */}
        <div className="px-5 py-2.5 bg-slate-900 text-slate-100 flex items-center justify-between text-xs font-mono tabular-nums">
          <span>22:18</span>
          <span className="text-slate-300">
            {isLandscape ? 'Landscape' : 'Portrait'} · {isDeviceLocked ? 'Locked' : 'Unlocked'}
          </span>
        </div>

        {/* Ongoing Foreground Notification Shade Banner */}
        {isForegroundServiceVisible && (
          <div
            data-testid="ongoing-notification"
            className="px-4 py-3 bg-sky-950 text-sky-50 border-b border-sky-800 flex items-center justify-between gap-3"
          >
            <div className="min-w-0">
              <div className="flex items-center gap-1.5 text-xs font-semibold">
                <Bell className="w-3.5 h-3.5 shrink-0" />
                <span className="truncate">
                  {sessionState === 'PAUSED'
                    ? `Screen sharing paused (${pairedViewer?.displayName ?? 'Viewer'})`
                    : `Sharing screen with ${pairedViewer?.displayName ?? 'Viewer'}`}
                </span>
              </div>
              <p className="text-[11px] text-sky-200 mt-0.5">
                {sessionState === 'PAUSED'
                  ? 'No frames transmitted · Visual only'
                  : 'Visual screen only (no audio)'}
              </p>
            </div>
            <button
              type="button"
              onClick={onStopSharing}
              className="px-3 py-1.5 min-h-[40px] rounded-lg bg-red-600 hover:bg-red-500 text-white text-xs font-semibold whitespace-nowrap shrink-0 transition-colors"
            >
              Stop Sharing
            </button>
          </div>
        )}

        {/* Host Screen Content */}
        <div className="min-h-[580px] max-h-[640px] overflow-y-auto flex flex-col justify-between bg-slate-50 dark:bg-slate-900 text-slate-900 dark:text-slate-100">
          {route === 'onboarding' && (
            <div className="p-5 flex flex-col gap-4 justify-between flex-1">
              <div className="space-y-3">
                <h2 className="text-xl font-bold tracking-tight">Welcome to Host Screen Share</h2>
                <p className="text-sm text-slate-600 dark:text-slate-300 leading-relaxed">
                  Share your phone display transparently with a paired Viewer device under your explicit control.
                </p>

                <div className="space-y-2.5 pt-1">
                  <div className="p-3.5 rounded-xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 flex gap-3">
                    <Monitor className="w-5 h-5 text-sky-700 dark:text-sky-400 shrink-0 mt-0.5" />
                    <div>
                      <h3 className="text-sm font-semibold">Visual Screen Only</h3>
                      <p className="text-xs text-slate-600 dark:text-slate-300 mt-0.5">
                        Transmits visual frames only. Microphone, system audio, phone-call audio, and ambient sound are never captured.
                      </p>
                    </div>
                  </div>

                  <div className="p-3.5 rounded-xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 flex gap-3">
                    <VolumeX className="w-5 h-5 text-sky-700 dark:text-sky-400 shrink-0 mt-0.5" />
                    <div>
                      <h3 className="text-sm font-semibold">No Remote Control</h3>
                      <p className="text-xs text-slate-600 dark:text-slate-300 mt-0.5">
                        The Viewer cannot tap, type, launch apps, or administer this device.
                      </p>
                    </div>
                  </div>

                  <div className="p-3.5 rounded-xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 flex gap-3">
                    <Lock className="w-5 h-5 text-sky-700 dark:text-sky-400 shrink-0 mt-0.5" />
                    <div>
                      <h3 className="text-sm font-semibold">Consent Per Session</h3>
                      <p className="text-xs text-slate-600 dark:text-slate-300 mt-0.5">
                        Persistent pairing never grants permanent capture. Each session requires your approval and Android MediaProjection consent.
                      </p>
                    </div>
                  </div>
                </div>
              </div>

              <button
                type="button"
                onClick={onCompleteOnboarding}
                className="w-full min-h-[48px] px-4 py-3 rounded-xl bg-sky-800 hover:bg-sky-700 text-white text-sm font-semibold transition-colors"
              >
                I Understand, Continue
              </button>
            </div>
          )}

          {route === 'main' && (
            <div className="flex flex-col flex-1">
              {/* Compose TopAppBar */}
              <div className="px-4 py-3 border-b border-slate-200 dark:border-slate-800 flex items-center justify-between bg-white dark:bg-slate-900">
                <span className="text-base font-semibold">Host Screen Share</span>
                <div className="flex items-center gap-1">
                  <button
                    type="button"
                    aria-label="Manage Paired Devices"
                    onClick={() => onRouteChange('devices')}
                    className="min-w-[44px] min-h-[44px] flex items-center justify-center rounded-lg hover:bg-slate-100 dark:hover:bg-slate-800 text-slate-700 dark:text-slate-300"
                  >
                    <Smartphone className="w-5 h-5" />
                  </button>
                  <button
                    type="button"
                    aria-label="Diagnostics"
                    onClick={() => onRouteChange('diagnostics')}
                    className="min-w-[44px] min-h-[44px] flex items-center justify-center rounded-lg hover:bg-slate-100 dark:hover:bg-slate-800 text-slate-700 dark:text-slate-300"
                  >
                    <Info className="w-5 h-5" />
                  </button>
                  <button
                    type="button"
                    aria-label="Settings"
                    onClick={() => {
                      setDraftSettings(settings);
                      onRouteChange('settings');
                    }}
                    className="min-w-[44px] min-h-[44px] flex items-center justify-center rounded-lg hover:bg-slate-100 dark:hover:bg-slate-800 text-slate-700 dark:text-slate-300"
                  >
                    <Settings className="w-5 h-5" />
                  </button>
                </div>
              </div>

              <div className="p-4 space-y-4 flex-1">
                {/* Active or Paused Banner */}
                {(sessionState === 'SHARING' || sessionState === 'PAUSED') && (
                  <div
                    className={`p-4 rounded-2xl border ${
                      sessionState === 'PAUSED'
                        ? 'bg-amber-50 dark:bg-amber-950/40 border-amber-200 dark:border-amber-800'
                        : 'bg-red-50 dark:bg-red-950/40 border-red-200 dark:border-red-800'
                    } space-y-3`}
                  >
                    <div className="text-sm font-semibold">
                      {sessionState === 'PAUSED'
                        ? `Screen Sharing Paused (${pairedViewer?.displayName ?? 'Viewer'})`
                        : `Screen Sharing Active — ${pairedViewer?.displayName ?? 'Viewer'}`}
                    </div>
                    <p className="text-xs text-slate-700 dark:text-slate-300">
                      {sessionState === 'PAUSED'
                        ? 'Zero frames are being transmitted. Resume deliberately or stop sharing.'
                        : 'Visual screen only is streaming. Microphone and device audio are disabled.'}
                    </p>
                    <div className="grid grid-cols-2 gap-2.5">
                      <button
                        type="button"
                        onClick={sessionState === 'PAUSED' ? onResumeSharing : onPauseSharing}
                        className="min-h-[44px] px-3 py-2 rounded-xl border border-slate-300 dark:border-slate-600 bg-white dark:bg-slate-800 text-xs font-semibold flex items-center justify-center gap-1.5"
                      >
                        {sessionState === 'PAUSED' ? (
                          <>
                            <Play className="w-3.5 h-3.5" />
                            <span>Resume Sharing</span>
                          </>
                        ) : (
                          <>
                            <Pause className="w-3.5 h-3.5" />
                            <span>Pause Sharing</span>
                          </>
                        )}
                      </button>
                      <button
                        type="button"
                        onClick={onStopSharing}
                        className="min-h-[44px] px-3 py-2 rounded-xl bg-red-600 hover:bg-red-700 text-white text-xs font-semibold flex items-center justify-center gap-1.5"
                      >
                        <Square className="w-3.5 h-3.5" />
                        <span>Stop Sharing</span>
                      </button>
                    </div>
                  </div>
                )}

                {/* Incoming Session Approval Request */}
                {sessionState === 'AWAITING_HOST_APPROVAL' && (
                  <div className="p-4 rounded-2xl bg-sky-50 dark:bg-sky-950/50 border border-sky-200 dark:border-sky-800 space-y-3">
                    <div className="text-sm font-semibold">Incoming Screen View Request</div>
                    <p className="text-xs text-slate-700 dark:text-slate-300">
                      {pairedViewer?.displayName ?? 'Paired Viewer'} is authenticated and requesting to view your screen. Approving invokes Android MediaProjection consent.
                    </p>
                    <div className="grid grid-cols-2 gap-2.5">
                      <button
                        type="button"
                        onClick={onRejectSession}
                        className="min-h-[44px] px-3 py-2 rounded-xl border border-slate-300 dark:border-slate-600 bg-white dark:bg-slate-800 text-xs font-semibold"
                      >
                        Decline
                      </button>
                      <button
                        type="button"
                        onClick={onApproveSession}
                        className="min-h-[44px] px-3 py-2 rounded-xl bg-sky-800 hover:bg-sky-700 text-white text-xs font-semibold"
                      >
                        Approve
                      </button>
                    </div>
                  </div>
                )}

                {/* Status Summary Card */}
                <div className="p-4 rounded-2xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 space-y-2.5">
                  <div className="text-sm font-semibold">Host Status</div>
                  <div className="flex justify-between text-xs py-1 border-b border-slate-100 dark:border-slate-700">
                    <span className="text-slate-500 dark:text-slate-400">Pairing Status</span>
                    <span className="font-medium" data-testid="host-pairing-status">
                      {pairingLabel}
                    </span>
                  </div>
                  <div className="flex justify-between text-xs py-1 border-b border-slate-100 dark:border-slate-700">
                    <span className="text-slate-500 dark:text-slate-400">Connection Status</span>
                    <span className="font-medium" data-testid="host-connection-status">
                      {connectionLabel}
                    </span>
                  </div>
                  <div className="flex justify-between text-xs py-1 border-b border-slate-100 dark:border-slate-700">
                    <span className="text-slate-500 dark:text-slate-400">Sharing Status</span>
                    <span className="font-medium" data-testid="host-sharing-status">
                      {sharingLabel}
                    </span>
                  </div>
                  <div className="flex justify-between text-xs py-1 border-b border-slate-100 dark:border-slate-700">
                    <span className="text-slate-500 dark:text-slate-400">Authorized Viewer</span>
                    <span className="font-medium">{pairedViewer?.displayName ?? 'None'}</span>
                  </div>
                  {pairedViewer && (
                    <div className="flex justify-between text-xs py-1 border-b border-slate-100 dark:border-slate-700">
                      <span className="text-slate-500 dark:text-slate-400">Viewer Key ID</span>
                      <span className="font-mono text-[11px]">{pairedViewer.keyFingerprint}</span>
                    </div>
                  )}
                  <div className="flex justify-between text-xs py-1">
                    <span className="text-slate-500 dark:text-slate-400">Host Key ID</span>
                    <span className="font-mono text-[11px]">{hostFingerprint}</span>
                  </div>
                </div>

                {isSecureWindowActive && sessionState === 'SHARING' && (
                  <div className="p-3 rounded-xl bg-slate-100 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 text-xs text-slate-700 dark:text-slate-300">
                    Protected window active (`FLAG_SECURE`): Viewer receives black protected frames without bypass.
                  </div>
                )}

                {statusMessage && (
                  <div className="p-3 rounded-xl bg-slate-100 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 text-xs text-slate-700 dark:text-slate-300">
                    {statusMessage}
                  </div>
                )}

                {/* Contextual Primary Action */}
                <div className="space-y-2.5 pt-1">
                  {sessionState === 'UNPAIRED' && (
                    <button
                      type="button"
                      onClick={() => onRouteChange('pairing')}
                      className="w-full min-h-[48px] px-4 py-2.5 rounded-xl bg-sky-800 hover:bg-sky-700 text-white text-sm font-semibold transition-colors"
                    >
                      Pair Device
                    </button>
                  )}

                  {(sessionState === 'PAIRED' || sessionState === 'TERMINATED') && (
                    <>
                      <button
                        type="button"
                        onClick={onConnectViewer}
                        className="w-full min-h-[48px] px-4 py-2.5 rounded-xl bg-sky-800 hover:bg-sky-700 text-white text-sm font-semibold transition-colors"
                      >
                        Connect to Viewer
                      </button>
                      <button
                        type="button"
                        onClick={() => onRouteChange('devices')}
                        className="w-full min-h-[44px] px-4 py-2 rounded-xl border border-slate-300 dark:border-slate-600 text-sm font-medium"
                      >
                        Manage Paired Devices
                      </button>
                    </>
                  )}

                  {sessionState === 'CONNECTING' && (
                    <button
                      type="button"
                      onClick={onDisconnectViewer}
                      className="w-full min-h-[48px] px-4 py-2.5 rounded-xl border border-slate-300 dark:border-slate-600 text-sm font-semibold"
                    >
                      Cancel Connection
                    </button>
                  )}

                  {sessionState === 'CONNECTED' && (
                    <>
                      <button
                        type="button"
                        onClick={onStartSharing}
                        className="w-full min-h-[48px] px-4 py-2.5 rounded-xl bg-sky-800 hover:bg-sky-700 text-white text-sm font-semibold transition-colors"
                      >
                        Start Screen Sharing
                      </button>
                      <button
                        type="button"
                        onClick={onDisconnectViewer}
                        className="w-full min-h-[44px] px-4 py-2 rounded-xl border border-slate-300 dark:border-slate-600 text-sm font-medium"
                      >
                        Disconnect Viewer
                      </button>
                    </>
                  )}

                  {(sessionState === 'RECONNECTING' ||
                    sessionState === 'UNAVAILABLE' ||
                    sessionState === 'PERMISSION_PENDING' ||
                    sessionState === 'INITIALIZING_CAPTURE') && (
                    <>
                      <button
                        type="button"
                        onClick={onStopSharing}
                        className="w-full min-h-[48px] px-4 py-2.5 rounded-xl bg-red-600 hover:bg-red-700 text-white text-sm font-semibold transition-colors"
                      >
                        Stop Sharing
                      </button>
                      <button
                        type="button"
                        onClick={onDisconnectViewer}
                        className="w-full min-h-[44px] px-4 py-2 rounded-xl border border-slate-300 dark:border-slate-600 text-sm font-medium"
                      >
                        Disconnect Viewer
                      </button>
                    </>
                  )}

                  {(sessionState === 'SHARING' || sessionState === 'PAUSED') && (
                    <button
                      type="button"
                      onClick={onDisconnectViewer}
                      className="w-full min-h-[44px] px-4 py-2 rounded-xl border border-slate-300 dark:border-slate-600 text-sm font-medium"
                    >
                      Disconnect Viewer
                    </button>
                  )}
                </div>
              </div>
            </div>
          )}

          {route === 'pairing' && (
            <div className="flex flex-col flex-1">
              <div className="px-3 py-3 border-b border-slate-200 dark:border-slate-800 flex items-center gap-2 bg-white dark:bg-slate-900">
                <button
                  type="button"
                  aria-label="Back to Main"
                  onClick={() => onRouteChange('main')}
                  className="min-w-[44px] min-h-[44px] flex items-center justify-center rounded-lg hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <ArrowLeft className="w-5 h-5" />
                </button>
                <span className="text-base font-semibold">Pair Companion Viewer</span>
              </div>

              <div className="p-4 space-y-4">
                <p className="text-xs text-slate-600 dark:text-slate-300 leading-relaxed">
                  Generate a short-lived QR code and Crockford Base32 verification code. The Viewer signs the pairing transcript with its ECDSA P-256 key.
                </p>

                {pairingError && (
                  <div className="p-3 rounded-xl bg-red-50 dark:bg-red-950/50 border border-red-200 dark:border-red-800 text-xs text-red-800 dark:text-red-200">
                    {pairingError}
                  </div>
                )}

                {pendingPairingRequest ? (
                  <div className="p-4 rounded-2xl bg-sky-50 dark:bg-sky-950/50 border border-sky-200 dark:border-sky-800 space-y-3">
                    <div className="text-sm font-semibold">Approve Pairing Request?</div>
                    <div className="text-xs space-y-1">
                      <div>Viewer Name: {pendingPairingRequest.viewerDisplayName}</div>
                      <div className="font-mono text-[11px]">
                        Key ID: {pendingPairingRequest.viewerFingerprint}
                      </div>
                    </div>
                    <div className="grid grid-cols-2 gap-2.5">
                      <button
                        type="button"
                        onClick={onRejectPairing}
                        className="min-h-[44px] px-3 py-2 rounded-xl border border-slate-300 dark:border-slate-600 bg-white dark:bg-slate-800 text-xs font-semibold"
                      >
                        Reject
                      </button>
                      <button
                        type="button"
                        onClick={onApprovePairing}
                        className="min-h-[44px] px-3 py-2 rounded-xl bg-sky-800 hover:bg-sky-700 text-white text-xs font-semibold flex items-center justify-center gap-1"
                      >
                        <Check className="w-4 h-4" />
                        <span>Approve Pairing</span>
                      </button>
                    </div>
                  </div>
                ) : activeChallenge ? (
                  <div className="p-4 rounded-2xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 flex flex-col items-center gap-3 text-center">
                    <DeterministicQrSvg
                      payload={`${activeChallenge.challengeId}|${activeChallenge.pairingCode}`}
                    />
                    <div
                      className="text-xl font-bold font-mono tracking-wider tabular-nums"
                      data-testid="pairing-code-value"
                    >
                      {activeChallenge.pairingCode}
                    </div>
                    <div className="text-xs text-slate-500 dark:text-slate-400 tabular-nums">
                      Expires in {challengeSecondsLeft}s · Single-use · Max 3 failed attempts
                    </div>
                    <div className="text-[11px] font-mono text-slate-500 dark:text-slate-400">
                      Host Key: {activeChallenge.hostFingerprint}
                    </div>
                    <button
                      type="button"
                      onClick={onCancelChallenge}
                      className="w-full min-h-[44px] px-4 py-2 rounded-xl border border-slate-300 dark:border-slate-600 text-xs font-semibold"
                    >
                      Cancel Challenge
                    </button>
                  </div>
                ) : (
                  <button
                    type="button"
                    onClick={onGenerateChallenge}
                    className="w-full min-h-[48px] px-4 py-2.5 rounded-xl bg-sky-800 hover:bg-sky-700 text-white text-sm font-semibold transition-colors"
                  >
                    Generate Pairing QR &amp; Code
                  </button>
                )}
              </div>
            </div>
          )}

          {route === 'devices' && (
            <div className="flex flex-col flex-1">
              <div className="px-3 py-3 border-b border-slate-200 dark:border-slate-800 flex items-center gap-2 bg-white dark:bg-slate-900">
                <button
                  type="button"
                  aria-label="Back to Main"
                  onClick={() => onRouteChange('main')}
                  className="min-w-[44px] min-h-[44px] flex items-center justify-center rounded-lg hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <ArrowLeft className="w-5 h-5" />
                </button>
                <span className="text-base font-semibold">Manage Paired Devices</span>
              </div>

              <div className="p-4 space-y-4">
                {pairedViewer ? (
                  <>
                    <div className="p-4 rounded-2xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 space-y-2">
                      <div className="text-sm font-semibold">{pairedViewer.displayName}</div>
                      <div className="text-xs text-slate-600 dark:text-slate-300">
                        Status: ACTIVE · Session: {sessionState}
                      </div>
                      <div className="text-[11px] font-mono text-slate-500 dark:text-slate-400">
                        Key ID: {pairedViewer.keyFingerprint}
                      </div>
                      <div className="text-[11px] text-slate-500 dark:text-slate-400">
                        Paired: {pairedViewer.pairedAtLabel}
                      </div>
                    </div>

                    <p className="text-xs text-slate-600 dark:text-slate-300">
                      Revoking pairing permanently invalidates this Viewer&apos;s cryptographic identity and stops any active stream. Temporary disconnection preserves pairing.
                    </p>

                    {!confirmRevoke ? (
                      <button
                        type="button"
                        onClick={() => setConfirmRevoke(true)}
                        className="w-full min-h-[48px] px-4 py-2.5 rounded-xl bg-red-600 hover:bg-red-700 text-white text-sm font-semibold"
                      >
                        Revoke Pairing
                      </button>
                    ) : (
                      <div className="p-4 rounded-2xl bg-red-50 dark:bg-red-950/40 border border-red-200 dark:border-red-800 space-y-3">
                        <div className="text-xs font-semibold text-red-900 dark:text-red-100">
                          Confirm Revoke Paired Viewer?
                        </div>
                        <div className="grid grid-cols-2 gap-2">
                          <button
                            type="button"
                            onClick={() => setConfirmRevoke(false)}
                            className="min-h-[44px] rounded-xl border border-slate-300 dark:border-slate-600 bg-white dark:bg-slate-800 text-xs font-semibold"
                          >
                            Cancel
                          </button>
                          <button
                            type="button"
                            onClick={() => {
                              setConfirmRevoke(false);
                              onRevokePairing();
                            }}
                            className="min-h-[44px] rounded-xl bg-red-600 hover:bg-red-700 text-white text-xs font-semibold"
                          >
                            Confirm Revoke
                          </button>
                        </div>
                      </div>
                    )}
                  </>
                ) : (
                  <div className="p-4 rounded-2xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 text-xs text-slate-600 dark:text-slate-300">
                    No paired Viewer device. Return to the main screen and select Pair Device to authorize a Viewer.
                  </div>
                )}

                {history.length > 0 && (
                  <button
                    type="button"
                    onClick={onClearHistoryAndPairing}
                    className="w-full min-h-[44px] px-4 py-2 rounded-xl border border-slate-300 dark:border-slate-600 text-xs font-semibold"
                  >
                    Clear Pairing &amp; Local History
                  </button>
                )}
              </div>
            </div>
          )}

          {route === 'settings' && (
            <div className="flex flex-col flex-1">
              <div className="px-3 py-3 border-b border-slate-200 dark:border-slate-800 flex items-center gap-2 bg-white dark:bg-slate-900">
                <button
                  type="button"
                  aria-label="Back to Main"
                  onClick={() => onRouteChange('main')}
                  className="min-w-[44px] min-h-[44px] flex items-center justify-center rounded-lg hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <ArrowLeft className="w-5 h-5" />
                </button>
                <span className="text-base font-semibold">Settings</span>
              </div>

              <div className="p-4 space-y-4">
                <div className="space-y-2">
                  <label className="block text-xs font-medium text-slate-600 dark:text-slate-300">
                    Signaling Server (wss://)
                    <input
                      type="text"
                      value={draftSettings.signalingUrl}
                      onChange={(e) =>
                        setDraftSettings({ ...draftSettings, signalingUrl: e.target.value })
                      }
                      className="mt-1 w-full px-3 py-2 rounded-lg border border-slate-300 dark:border-slate-600 bg-white dark:bg-slate-800 text-xs font-mono"
                    />
                  </label>
                  <label className="block text-xs font-medium text-slate-600 dark:text-slate-300">
                    STUN Server
                    <input
                      type="text"
                      value={draftSettings.stunUrl}
                      onChange={(e) =>
                        setDraftSettings({ ...draftSettings, stunUrl: e.target.value })
                      }
                      className="mt-1 w-full px-3 py-2 rounded-lg border border-slate-300 dark:border-slate-600 bg-white dark:bg-slate-800 text-xs font-mono"
                    />
                  </label>
                </div>

                <div className="space-y-2">
                  <div className="text-xs font-semibold">Quality Preset</div>
                  <div className="grid grid-cols-3 gap-2">
                    {(['1080p', '720p', '540p'] as const).map((preset) => (
                      <button
                        key={preset}
                        type="button"
                        onClick={() => setDraftSettings({ ...draftSettings, qualityPreset: preset })}
                        className={`min-h-[40px] rounded-lg text-xs font-semibold border ${
                          draftSettings.qualityPreset === preset
                            ? 'bg-sky-800 text-white border-sky-800'
                            : 'bg-white dark:bg-slate-800 border-slate-300 dark:border-slate-600'
                        }`}
                      >
                        {preset}
                      </button>
                    ))}
                  </div>
                </div>

                <div className="space-y-2">
                  <div className="text-xs font-semibold">Target FPS</div>
                  <div className="grid grid-cols-3 gap-2">
                    {([15, 24, 30] as const).map((fps) => (
                      <button
                        key={fps}
                        type="button"
                        onClick={() => setDraftSettings({ ...draftSettings, targetFps: fps })}
                        className={`min-h-[40px] rounded-lg text-xs font-semibold border tabular-nums ${
                          draftSettings.targetFps === fps
                            ? 'bg-sky-800 text-white border-sky-800'
                            : 'bg-white dark:bg-slate-800 border-slate-300 dark:border-slate-600'
                        }`}
                      >
                        {fps} FPS
                      </button>
                    ))}
                  </div>
                </div>

                <label className="flex items-center justify-between gap-3 py-1">
                  <span className="text-xs font-medium">Adaptive Bitrate &amp; FPS</span>
                  <input
                    type="checkbox"
                    checked={draftSettings.adaptiveBitrate}
                    onChange={(e) =>
                      setDraftSettings({ ...draftSettings, adaptiveBitrate: e.target.checked })
                    }
                    className="w-4 h-4 accent-sky-800"
                  />
                </label>

                <button
                  type="button"
                  onClick={() => {
                    onSaveSettings(draftSettings);
                    onRouteChange('main');
                  }}
                  className="w-full min-h-[48px] rounded-xl bg-sky-800 hover:bg-sky-700 text-white text-sm font-semibold"
                >
                  Save Settings
                </button>
              </div>
            </div>
          )}

          {route === 'diagnostics' && (
            <div className="flex flex-col flex-1">
              <div className="px-3 py-3 border-b border-slate-200 dark:border-slate-800 flex items-center gap-2 bg-white dark:bg-slate-900">
                <button
                  type="button"
                  aria-label="Back to Main"
                  onClick={() => onRouteChange('main')}
                  className="min-w-[44px] min-h-[44px] flex items-center justify-center rounded-lg hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <ArrowLeft className="w-5 h-5" />
                </button>
                <span className="text-base font-semibold">Diagnostics &amp; History</span>
              </div>

              <div className="p-4 space-y-4 text-xs">
                <div className="p-3.5 rounded-2xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 space-y-1.5 font-mono tabular-nums">
                  <div className="font-sans text-xs font-semibold mb-1">Stream &amp; Encoder Metrics</div>
                  <div className="flex justify-between">
                    <span className="text-slate-500">State</span>
                    <span>{sessionState}</span>
                  </div>
                  <div className="flex justify-between">
                    <span className="text-slate-500">Codec</span>
                    <span>H.264 (Hardware Surface)</span>
                  </div>
                  <div className="flex justify-between">
                    <span className="text-slate-500">Bitrate</span>
                    <span>{sessionState === 'SHARING' ? `${adaptiveTarget.bitrateKbps} kbps` : '0 kbps'}</span>
                  </div>
                  <div className="flex justify-between">
                    <span className="text-slate-500">Frame Rate</span>
                    <span>{sessionState === 'SHARING' ? `${adaptiveTarget.targetFps} fps` : '0 fps'}</span>
                  </div>
                  <div className="flex justify-between">
                    <span className="text-slate-500">Scale</span>
                    <span>{adaptiveTarget.resolutionScaleFactor.toFixed(2)}x</span>
                  </div>
                </div>

                <div className="space-y-1.5">
                  <div className="font-semibold">Session Metadata History</div>
                  {history.length === 0 ? (
                    <div className="text-slate-500">No completed sessions recorded yet.</div>
                  ) : (
                    history.slice(0, 5).map((item) => (
                      <div
                        key={item.id}
                        className="p-2.5 rounded-xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700"
                      >
                        <div className="font-medium">
                          {item.outcome} · {item.durationSec}s
                        </div>
                        <div className="text-[11px] text-slate-500 font-mono">
                          {item.startedAt} · {item.viewerFingerprintShort}
                        </div>
                      </div>
                    ))
                  )}
                </div>

                <div className="space-y-1">
                  <div className="font-semibold">Redacted Event Log</div>
                  <div className="p-2.5 rounded-xl bg-slate-900 text-slate-200 font-mono text-[10px] space-y-1 max-h-36 overflow-y-auto">
                    {redactedLogs.slice(0, 8).map((line, i) => (
                      <div key={i}>{line}</div>
                    ))}
                  </div>
                </div>
              </div>
            </div>
          )}
        </div>

        {/* Official Android MediaProjection OS System Consent Overlay */}
        {sessionState === 'PERMISSION_PENDING' && (
          <div
            role="dialog"
            aria-modal="true"
            aria-label="Android System Screen Capture Permission"
            className="absolute inset-0 bg-black/60 backdrop-blur-[2px] flex items-center justify-center p-5 z-20"
          >
            <div className="w-full rounded-2xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 p-5 space-y-4 shadow-lg">
              <div className="flex items-start gap-3">
                <ShieldCheck className="w-6 h-6 text-sky-700 dark:text-sky-400 shrink-0 mt-0.5" />
                <div>
                  <h3 className="text-sm font-bold text-slate-900 dark:text-slate-100">
                    Share your screen with Host Screen Share?
                  </h3>
                  <p className="text-xs text-slate-600 dark:text-slate-300 mt-1.5 leading-relaxed">
                    Android System Prompt: Host Screen Share will have access to visual information visible on your screen. Audio is not captured.
                  </p>
                </div>
              </div>
              <div className="flex justify-end gap-2.5 pt-1">
                <button
                  type="button"
                  onClick={onProjectionConsentDeny}
                  className="min-h-[44px] px-4 py-2 rounded-xl border border-slate-300 dark:border-slate-600 text-xs font-semibold text-slate-700 dark:text-slate-200"
                >
                  Cancel
                </button>
                <button
                  type="button"
                  onClick={onProjectionConsentAllow}
                  className="min-h-[44px] px-4 py-2 rounded-xl bg-sky-800 hover:bg-sky-700 text-white text-xs font-semibold"
                >
                  Start now
                </button>
              </div>
            </div>
          </div>
        )}
      </div>
    </div>
  );
};
