import React, { useState } from 'react';
import {
  Activity,
  AlertTriangle,
  Lock,
  Monitor,
  PauseCircle,
  Radio,
  RefreshCw,
  ShieldAlert,
  WifiOff,
} from 'lucide-react';
import type { HostWireStatus, SessionState } from '../engine/sessionStateMachine';
import type { AdaptiveTarget } from '../engine/adaptiveBitrate';
import type { PairingChallenge } from '../engine/pairingValidator';

export interface WireLogEntry {
  id: string;
  direction: 'HOST -> VIEWER' | 'VIEWER -> HOST' | 'SYSTEM';
  type: string;
  timestamp: string;
  payloadSummary: string;
}

export interface ViewerProtocolPanelProps {
  sessionState: SessionState;
  wireStatus: HostWireStatus;
  isPaired: boolean;
  activeChallenge: PairingChallenge | null;
  adaptiveTarget: AdaptiveTarget;
  resolutionLabel: string;
  isLandscape: boolean;
  isDeviceLocked: boolean;
  isSecureWindowActive: boolean;
  wireLogs: WireLogEntry[];
  onSubmitViewerPairRequest: (submittedCode: string, viewerName: string) => void;
  onViewerConnectAndAuth: () => void;
  onViewerRequestSession: () => void;
  onViewerStopSession: () => void;
  onSimulateCongestion: () => void;
  onSimulateHealthySample: () => void;
  onSimulateNetworkSwitch: () => void;
  onSimulateGraceTimeout: () => void;
  onToggleDeviceLock: () => void;
  onToggleSecureWindow: () => void;
  onToggleOrientation: () => void;
  onSimulateOsProjectionStop: () => void;
}

export const ViewerProtocolPanel: React.FC<ViewerProtocolPanelProps> = ({
  sessionState,
  wireStatus,
  isPaired,
  activeChallenge,
  adaptiveTarget,
  resolutionLabel,
  isLandscape,
  isDeviceLocked,
  isSecureWindowActive,
  wireLogs,
  onSubmitViewerPairRequest,
  onViewerConnectAndAuth,
  onViewerRequestSession,
  onViewerStopSession,
  onSimulateCongestion,
  onSimulateHealthySample,
  onSimulateNetworkSwitch,
  onSimulateGraceTimeout,
  onToggleDeviceLock,
  onToggleSecureWindow,
  onToggleOrientation,
  onSimulateOsProjectionStop,
}) => {
  const [viewerName, setViewerName] = useState('Workstation Viewer');
  const [codeInput, setCodeInput] = useState('');

  const effectiveCode = codeInput || activeChallenge?.pairingCode || '';

  return (
    <div className="space-y-5">
      {/* Companion Viewer (APK 2) Live Monitor */}
      <div className="rounded-2xl bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-800 p-5 space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
              Companion Viewer Receiver (APK 2 Simulator)
            </h2>
            <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
              Wire Status: <span className="font-mono font-semibold text-slate-800 dark:text-slate-200" data-testid="viewer-wire-status">{wireStatus}</span> · Video Only (No Audio)
            </p>
          </div>
          <div className="flex items-center gap-2 text-xs font-mono tabular-nums text-slate-600 dark:text-slate-300">
            <span>{resolutionLabel}</span>
            <span aria-hidden="true">·</span>
            <span>{sessionState === 'SHARING' ? `${adaptiveTarget.targetFps} fps` : '0 fps'}</span>
            <span aria-hidden="true">·</span>
            <span>{sessionState === 'SHARING' ? `${adaptiveTarget.bitrateKbps} kbps` : '0 kbps'}</span>
          </div>
        </div>

        {/* Viewer Viewport Area: Never shows stale screenshot when paused or unavailable */}
        <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-950 text-slate-100 min-h-[210px] flex items-center justify-center p-5">
          {sessionState === 'SHARING' && isSecureWindowActive ? (
            <div className="text-center space-y-2 max-w-sm">
              <ShieldAlert className="w-8 h-8 text-slate-400 mx-auto" />
              <div className="text-sm font-semibold">Protected Window (`FLAG_SECURE`)</div>
              <p className="text-xs text-slate-400">
                Android blanks protected content on VirtualDisplay. Host Screen Share never bypasses OS window protections.
              </p>
            </div>
          ) : sessionState === 'SHARING' ? (
            <div
              className={`border border-sky-500/40 bg-slate-900 rounded-xl p-4 flex flex-col justify-between transition-all ${
                isLandscape ? 'w-full max-w-[340px] h-[165px]' : 'w-[204px] h-[220px]'
              }`}
            >
              <div className="flex items-center justify-between gap-2 text-[11px] font-mono text-sky-300">
                <span className="flex items-center gap-1.5 whitespace-nowrap">
                  <Radio className="w-3.5 h-3.5" />
                  LIVE H.264
                </span>
                <span className="whitespace-nowrap">{isLandscape ? 'LANDSCAPE' : 'PORTRAIT'}</span>
              </div>
              <div className="space-y-1.5">
                <div className="text-xs font-semibold text-white">Host Screen Mirror Active</div>
                <div className="text-[11px] text-slate-400">
                  Visual stream only · Audio track omitted · View-only mode
                </div>
              </div>
              <div className="text-[10px] font-mono text-slate-400 tabular-nums">
                {adaptiveTarget.bitrateKbps} kbps · {adaptiveTarget.targetFps} fps · {adaptiveTarget.resolutionScaleFactor.toFixed(2)}x
              </div>
            </div>
          ) : sessionState === 'PAUSED' ? (
            <div className="text-center space-y-2 max-w-sm">
              <PauseCircle className="w-8 h-8 text-amber-400 mx-auto" />
              <div className="text-sm font-semibold">Sharing Paused by Host</div>
              <p className="text-xs text-slate-400">
                Zero frames transmitted. Stale screenshots are never displayed as live content.
              </p>
            </div>
          ) : sessionState === 'RECONNECTING' ? (
            <div className="text-center space-y-2 max-w-sm">
              <RefreshCw className="w-8 h-8 text-sky-400 mx-auto" />
              <div className="text-sm font-semibold">Network Interrupted — Reconnecting</div>
              <p className="text-xs text-slate-400">
                Holding session within configurable grace period. Capture stops automatically on timeout.
              </p>
            </div>
          ) : sessionState === 'UNAVAILABLE' ? (
            <div className="text-center space-y-2 max-w-sm">
              {isDeviceLocked ? (
                <Lock className="w-8 h-8 text-amber-400 mx-auto" />
              ) : (
                <WifiOff className="w-8 h-8 text-red-400 mx-auto" />
              )}
              <div className="text-sm font-semibold">Host Screen Unavailable</div>
              <p className="text-xs text-slate-400">
                {isDeviceLocked
                  ? 'Host device is locked. Unlocking moves Host to PAUSED and requires manual resume.'
                  : 'Host is unreachable or capture stopped.'}
              </p>
            </div>
          ) : (
            <div className="text-center space-y-2 max-w-sm">
              <Monitor className="w-8 h-8 text-slate-500 mx-auto" />
              <div className="text-sm font-semibold text-slate-200">
                {wireStatus === 'AWAITING_APPROVAL'
                  ? 'Waiting for Host Owner Approval'
                  : wireStatus === 'PERMISSION_PENDING'
                  ? 'Waiting for Android MediaProjection Consent'
                  : wireStatus === 'ONLINE_IDLE'
                  ? 'Host Online — Not Sharing'
                  : 'Host Offline / Unpaired'}
              </div>
              <p className="text-xs text-slate-400">
                Screen pixels remain private until the Host approves and grants OS capture consent.
              </p>
            </div>
          )}
        </div>

        {/* Viewer Action Controls */}
        <div className="grid grid-cols-1 md:grid-cols-2 gap-3 pt-1">
          {!isPaired ? (
            <div className="md:col-span-2 p-3.5 rounded-xl bg-slate-50 dark:bg-slate-800/70 border border-slate-200 dark:border-slate-700 space-y-3">
              <div className="text-xs font-semibold">Simulate Viewer Pairing Submission</div>
              <div className="grid grid-cols-1 sm:grid-cols-3 gap-2">
                <input
                  type="text"
                  aria-label="Viewer Display Name"
                  value={viewerName}
                  onChange={(e) => setViewerName(e.target.value)}
                  placeholder="Viewer name"
                  className="px-3 py-2 rounded-lg border border-slate-300 dark:border-slate-600 bg-white dark:bg-slate-900 text-xs"
                />
                <input
                  type="text"
                  aria-label="Pairing Code Input"
                  value={codeInput}
                  onChange={(e) => setCodeInput(e.target.value)}
                  placeholder={activeChallenge ? activeChallenge.pairingCode : 'Generate code first'}
                  className="px-3 py-2 rounded-lg border border-slate-300 dark:border-slate-600 bg-white dark:bg-slate-900 text-xs font-mono"
                />
                <button
                  type="button"
                  onClick={() => onSubmitViewerPairRequest(effectiveCode, viewerName)}
                  className="min-h-[40px] px-3 py-2 rounded-lg bg-slate-900 dark:bg-sky-700 hover:bg-slate-800 text-white text-xs font-semibold whitespace-nowrap shrink-0"
                >
                  Send Pair Request
                </button>
              </div>
              <p className="text-[11px] text-slate-500 dark:text-slate-400">
                Leave the code input blank to auto-fill the active code, or enter a wrong code 3 times to test rate-limit lockout.
              </p>
            </div>
          ) : (
            <>
              <button
                type="button"
                onClick={onViewerConnectAndAuth}
                disabled={sessionState !== 'PAIRED' && sessionState !== 'TERMINATED'}
                className="min-h-[44px] px-4 py-2 rounded-xl border border-slate-300 dark:border-slate-600 disabled:opacity-45 text-xs font-semibold text-left flex items-center justify-between"
              >
                <span>Viewer: Connect &amp; Authenticate</span>
                <span className="font-mono text-[11px] text-slate-500">AUTH_HELLO</span>
              </button>
              <button
                type="button"
                onClick={onViewerRequestSession}
                disabled={sessionState !== 'CONNECTED'}
                className="min-h-[44px] px-4 py-2 rounded-xl bg-sky-800 hover:bg-sky-700 disabled:opacity-45 text-white text-xs font-semibold text-left flex items-center justify-between"
              >
                <span>Viewer: Request Screen View</span>
                <span className="font-mono text-[11px] text-sky-200">SESSION_REQUEST</span>
              </button>
            </>
          )}
        </div>

        {/* Network, OS & Security Scenario Triggers */}
        <div className="pt-2 border-t border-slate-200 dark:border-slate-800 space-y-2.5">
          <div className="text-xs font-semibold text-slate-700 dark:text-slate-300">
            OS Lifecycle, Network &amp; Security Simulations
          </div>
          <div className="flex flex-wrap gap-2">
            <button
              type="button"
              onClick={onSimulateCongestion}
              disabled={sessionState !== 'SHARING'}
              className="min-h-[40px] px-3 py-1.5 rounded-lg border border-slate-300 dark:border-slate-700 disabled:opacity-40 text-xs font-medium flex items-center gap-1.5"
            >
              <Activity className="w-3.5 h-3.5" />
              <span>Simulate Congestion</span>
            </button>
            <button
              type="button"
              onClick={onSimulateHealthySample}
              disabled={sessionState !== 'SHARING'}
              className="min-h-[40px] px-3 py-1.5 rounded-lg border border-slate-300 dark:border-slate-700 disabled:opacity-40 text-xs font-medium"
            >
              Recover Bandwidth
            </button>
            <button
              type="button"
              onClick={onSimulateNetworkSwitch}
              disabled={sessionState !== 'SHARING' && sessionState !== 'PAUSED'}
              className="min-h-[40px] px-3 py-1.5 rounded-lg border border-slate-300 dark:border-slate-700 disabled:opacity-40 text-xs font-medium"
            >
              Wi-Fi → Cellular Switch
            </button>
            <button
              type="button"
              onClick={onSimulateGraceTimeout}
              disabled={sessionState !== 'RECONNECTING'}
              className="min-h-[40px] px-3 py-1.5 rounded-lg border border-slate-300 dark:border-slate-700 disabled:opacity-40 text-xs font-medium"
            >
              Expire Grace Period
            </button>
            <button
              type="button"
              onClick={onToggleOrientation}
              className="min-h-[40px] px-3 py-1.5 rounded-lg border border-slate-300 dark:border-slate-700 text-xs font-medium"
            >
              Rotate ({isLandscape ? 'Portrait' : 'Landscape'})
            </button>
            <button
              type="button"
              onClick={onToggleDeviceLock}
              className="min-h-[40px] px-3 py-1.5 rounded-lg border border-slate-300 dark:border-slate-700 text-xs font-medium"
            >
              {isDeviceLocked ? 'Unlock Host' : 'Lock Host'}
            </button>
            <button
              type="button"
              onClick={onToggleSecureWindow}
              disabled={sessionState !== 'SHARING'}
              className="min-h-[40px] px-3 py-1.5 rounded-lg border border-slate-300 dark:border-slate-700 disabled:opacity-40 text-xs font-medium"
            >
              {isSecureWindowActive ? 'Leave FLAG_SECURE App' : 'Open FLAG_SECURE App'}
            </button>
            <button
              type="button"
              onClick={onSimulateOsProjectionStop}
              disabled={
                sessionState !== 'SHARING' &&
                sessionState !== 'PAUSED' &&
                sessionState !== 'RECONNECTING'
              }
              className="min-h-[40px] px-3 py-1.5 rounded-lg border border-red-300 dark:border-red-800 text-red-700 dark:text-red-300 disabled:opacity-40 text-xs font-medium flex items-center gap-1.5"
            >
              <AlertTriangle className="w-3.5 h-3.5" />
              <span>OS Stops Projection</span>
            </button>
            <button
              type="button"
              onClick={onViewerStopSession}
              disabled={sessionState !== 'SHARING' && sessionState !== 'PAUSED'}
              className="min-h-[40px] px-3 py-1.5 rounded-lg border border-slate-300 dark:border-slate-700 disabled:opacity-40 text-xs font-medium"
            >
              Viewer Stops Viewing
            </button>
          </div>
        </div>
      </div>

      {/* Live Redacted Wire Protocol Inspector */}
      <div className="rounded-2xl bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-800 p-5 space-y-3">
        <div className="flex items-center justify-between">
          <h3 className="text-sm font-semibold text-slate-900 dark:text-slate-100">
            Redacted Signaling &amp; State Wire Log
          </h3>
          <span className="text-xs text-slate-500 font-mono tabular-nums">
            {wireLogs.length} events
          </span>
        </div>

        <div className="rounded-xl bg-slate-950 text-slate-200 p-3.5 font-mono text-xs space-y-2 max-h-[260px] overflow-y-auto">
          {wireLogs.length === 0 ? (
            <div className="text-slate-500">No protocol messages exchanged yet.</div>
          ) : (
            wireLogs.map((entry) => (
              <div
                key={entry.id}
                className="border-b border-slate-800/80 pb-2 last:border-b-0 last:pb-0"
              >
                <div className="flex items-center justify-between text-[11px] text-slate-400">
                  <span>
                    {entry.direction} · <span className="text-sky-400">{entry.type}</span>
                  </span>
                  <span className="tabular-nums">{entry.timestamp}</span>
                </div>
                <div className="text-[11px] text-slate-200 mt-0.5 break-all">
                  {entry.payloadSummary}
                </div>
              </div>
            ))
          )}
        </div>
      </div>
    </div>
  );
};
