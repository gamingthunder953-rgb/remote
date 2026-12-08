export type SessionState =
  | 'UNPAIRED'
  | 'PAIRED'
  | 'CONNECTING'
  | 'CONNECTED'
  | 'AWAITING_HOST_APPROVAL'
  | 'PERMISSION_PENDING'
  | 'INITIALIZING_CAPTURE'
  | 'SHARING'
  | 'PAUSED'
  | 'RECONNECTING'
  | 'UNAVAILABLE'
  | 'STOPPING'
  | 'TERMINATED';

export type SessionEvent =
  | 'PAIRING_COMPLETED'
  | 'PAIRING_REVOKED'
  | 'CONNECT_REQUESTED'
  | 'PEER_AUTHENTICATED'
  | 'PEER_AUTH_FAILED'
  | 'VIEWER_REQUESTED_SESSION'
  | 'HOST_APPROVED_SESSION'
  | 'HOST_REJECTED_SESSION'
  | 'PROJECTION_PERMISSION_GRANTED'
  | 'PROJECTION_PERMISSION_DENIED'
  | 'CAPTURE_INITIALIZED'
  | 'CAPTURE_INIT_FAILED'
  | 'HOST_PAUSED_SHARING'
  | 'HOST_RESUMED_SHARING'
  | 'NETWORK_INTERRUPTED'
  | 'RECONNECT_SUCCEEDED'
  | 'GRACE_PERIOD_EXPIRED'
  | 'SCREEN_OR_DISPLAY_UNAVAILABLE'
  | 'SCREEN_RESTORED_AVAILABLE'
  | 'STOP_REQUESTED'
  | 'PROJECTION_TERMINATED_BY_SYSTEM'
  | 'VIEWER_DISCONNECTED'
  | 'CLEANUP_COMPLETED';

export type HostWireStatus =
  | 'OFFLINE'
  | 'ONLINE_IDLE'
  | 'CONNECTING'
  | 'AWAITING_APPROVAL'
  | 'PERMISSION_PENDING'
  | 'SHARING'
  | 'PAUSED'
  | 'RECONNECTING'
  | 'UNAVAILABLE'
  | 'TERMINATED';

export interface MachineSnapshot {
  state: SessionState;
  generationId: number;
}

export interface TransitionOutcome {
  accepted: boolean;
  previousState: SessionState;
  nextState: SessionState;
  generationId: number;
  rejectionReason?: string;
}

const CAPTURE_ACTIVE_STATES = new Set<SessionState>([
  'PERMISSION_PENDING',
  'INITIALIZING_CAPTURE',
  'SHARING',
  'PAUSED',
  'RECONNECTING',
]);

export function isCaptureActiveOrPending(state: SessionState): boolean {
  return CAPTURE_ACTIVE_STATES.has(state);
}

export function toHostWireStatus(state: SessionState): HostWireStatus {
  switch (state) {
    case 'UNPAIRED':
      return 'OFFLINE';
    case 'PAIRED':
    case 'CONNECTED':
      return 'ONLINE_IDLE';
    case 'CONNECTING':
      return 'CONNECTING';
    case 'AWAITING_HOST_APPROVAL':
      return 'AWAITING_APPROVAL';
    case 'PERMISSION_PENDING':
    case 'INITIALIZING_CAPTURE':
      return 'PERMISSION_PENDING';
    case 'SHARING':
      return 'SHARING';
    case 'PAUSED':
      return 'PAUSED';
    case 'RECONNECTING':
      return 'RECONNECTING';
    case 'UNAVAILABLE':
      return 'UNAVAILABLE';
    case 'STOPPING':
    case 'TERMINATED':
      return 'TERMINATED';
  }
}

export function computeNextState(
  from: SessionState,
  event: SessionEvent,
  isPaired: boolean
): SessionState | null {
  if (event === 'PAIRING_REVOKED') {
    if (
      from === 'INITIALIZING_CAPTURE' ||
      from === 'SHARING' ||
      from === 'PAUSED' ||
      from === 'RECONNECTING'
    ) {
      return 'STOPPING';
    }
    return 'UNPAIRED';
  }

  switch (from) {
    case 'UNPAIRED':
      return event === 'PAIRING_COMPLETED' ? 'PAIRED' : null;

    case 'PAIRED':
      if (event === 'CONNECT_REQUESTED') return 'CONNECTING';
      if (event === 'PEER_AUTHENTICATED') return 'CONNECTED';
      if (event === 'SCREEN_OR_DISPLAY_UNAVAILABLE') return 'UNAVAILABLE';
      return null;

    case 'CONNECTING':
      if (event === 'PEER_AUTHENTICATED') return 'CONNECTED';
      if (
        event === 'PEER_AUTH_FAILED' ||
        event === 'VIEWER_DISCONNECTED' ||
        event === 'STOP_REQUESTED'
      ) {
        return 'PAIRED';
      }
      if (event === 'NETWORK_INTERRUPTED') return 'UNAVAILABLE';
      return null;

    case 'CONNECTED':
      if (event === 'VIEWER_REQUESTED_SESSION') return 'AWAITING_HOST_APPROVAL';
      if (event === 'HOST_APPROVED_SESSION') return 'PERMISSION_PENDING';
      if (event === 'VIEWER_DISCONNECTED' || event === 'STOP_REQUESTED') return 'PAIRED';
      if (event === 'NETWORK_INTERRUPTED') return 'RECONNECTING';
      if (event === 'SCREEN_OR_DISPLAY_UNAVAILABLE') return 'UNAVAILABLE';
      return null;

    case 'AWAITING_HOST_APPROVAL':
      if (event === 'HOST_APPROVED_SESSION') return 'PERMISSION_PENDING';
      if (event === 'HOST_REJECTED_SESSION') return 'CONNECTED';
      if (event === 'VIEWER_DISCONNECTED') return 'PAIRED';
      if (event === 'NETWORK_INTERRUPTED') return 'RECONNECTING';
      if (event === 'STOP_REQUESTED') return 'STOPPING';
      return null;

    case 'PERMISSION_PENDING':
      if (event === 'PROJECTION_PERMISSION_GRANTED') return 'INITIALIZING_CAPTURE';
      if (event === 'PROJECTION_PERMISSION_DENIED') return 'CONNECTED';
      if (event === 'VIEWER_DISCONNECTED' || event === 'STOP_REQUESTED') return 'STOPPING';
      return null;

    case 'INITIALIZING_CAPTURE':
      if (event === 'CAPTURE_INITIALIZED') return 'SHARING';
      if (
        event === 'CAPTURE_INIT_FAILED' ||
        event === 'PROJECTION_TERMINATED_BY_SYSTEM' ||
        event === 'STOP_REQUESTED'
      ) {
        return 'STOPPING';
      }
      return null;

    case 'SHARING':
      if (event === 'HOST_PAUSED_SHARING') return 'PAUSED';
      if (event === 'NETWORK_INTERRUPTED' || event === 'VIEWER_DISCONNECTED') return 'RECONNECTING';
      if (event === 'SCREEN_OR_DISPLAY_UNAVAILABLE') return 'UNAVAILABLE';
      if (event === 'STOP_REQUESTED' || event === 'PROJECTION_TERMINATED_BY_SYSTEM') {
        return 'STOPPING';
      }
      return null;

    case 'PAUSED':
      if (event === 'HOST_RESUMED_SHARING') return 'SHARING';
      if (event === 'NETWORK_INTERRUPTED' || event === 'VIEWER_DISCONNECTED') return 'RECONNECTING';
      if (event === 'SCREEN_OR_DISPLAY_UNAVAILABLE') return 'UNAVAILABLE';
      if (event === 'STOP_REQUESTED' || event === 'PROJECTION_TERMINATED_BY_SYSTEM') {
        return 'STOPPING';
      }
      return null;

    case 'RECONNECTING':
      if (event === 'RECONNECT_SUCCEEDED') return 'SHARING';
      if (
        event === 'GRACE_PERIOD_EXPIRED' ||
        event === 'STOP_REQUESTED' ||
        event === 'PROJECTION_TERMINATED_BY_SYSTEM'
      ) {
        return 'STOPPING';
      }
      return null;

    case 'UNAVAILABLE':
      if (event === 'SCREEN_RESTORED_AVAILABLE') return isPaired ? 'PAUSED' : 'UNPAIRED';
      if (
        event === 'STOP_REQUESTED' ||
        event === 'PROJECTION_TERMINATED_BY_SYSTEM' ||
        event === 'GRACE_PERIOD_EXPIRED'
      ) {
        return 'STOPPING';
      }
      if (event === 'VIEWER_DISCONNECTED' || event === 'CLEANUP_COMPLETED') {
        return isPaired ? 'PAIRED' : 'UNPAIRED';
      }
      return null;

    case 'STOPPING':
      return event === 'CLEANUP_COMPLETED' ? 'TERMINATED' : null;

    case 'TERMINATED':
      if (event === 'CLEANUP_COMPLETED') return isPaired ? 'PAIRED' : 'UNPAIRED';
      if (event === 'CONNECT_REQUESTED') return isPaired ? 'CONNECTING' : null;
      if (event === 'PEER_AUTHENTICATED') return isPaired ? 'CONNECTED' : null;
      return null;
  }
}

export function transitionMachine(
  snapshot: MachineSnapshot,
  event: SessionEvent,
  isPaired: boolean
): { snapshot: MachineSnapshot; outcome: TransitionOutcome } {
  const next = computeNextState(snapshot.state, event, isPaired);
  if (!next) {
    return {
      snapshot,
      outcome: {
        accepted: false,
        previousState: snapshot.state,
        nextState: snapshot.state,
        generationId: snapshot.generationId,
        rejectionReason: `Illegal transition from ${snapshot.state} on ${event}`,
      },
    };
  }

  const shouldBumpGen =
    next !== snapshot.state &&
    (next === 'STOPPING' || next === 'TERMINATED' || next === 'UNPAIRED');
  const nextGen = shouldBumpGen ? snapshot.generationId + 1 : snapshot.generationId;

  return {
    snapshot: { state: next, generationId: nextGen },
    outcome: {
      accepted: true,
      previousState: snapshot.state,
      nextState: next,
      generationId: nextGen,
    },
  };
}
