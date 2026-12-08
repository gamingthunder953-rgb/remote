export interface NetworkHealthSample {
  packetLossFraction: number;
  roundTripTimeMs: number;
  availableOutboundKbps: number | null;
  frameDropRatio: number;
}

export interface AdaptiveTarget {
  bitrateKbps: number;
  targetFps: number;
  resolutionScaleFactor: number;
  healthyStreak: number;
}

export interface AdaptiveBounds {
  minBitrateKbps: number;
  maxBitrateKbps: number;
  maxFps: number;
}

export const RECOVERY_STREAK_THRESHOLD = 4;

export function createInitialAdaptiveTarget(
  bounds: AdaptiveBounds,
  initialBitrateKbps: number
): AdaptiveTarget {
  return {
    bitrateKbps: Math.min(bounds.maxBitrateKbps, Math.max(bounds.minBitrateKbps, initialBitrateKbps)),
    targetFps: bounds.maxFps,
    resolutionScaleFactor: 1.0,
    healthyStreak: 0,
  };
}

export function stepAdaptiveTarget(
  current: AdaptiveTarget,
  bounds: AdaptiveBounds,
  sample: NetworkHealthSample
): AdaptiveTarget {
  let bitrate = current.bitrateKbps;
  let fps = current.targetFps;
  let scale = current.resolutionScaleFactor;
  let streak = current.healthyStreak;

  const severe =
    sample.packetLossFraction >= 0.08 ||
    sample.roundTripTimeMs >= 450 ||
    sample.frameDropRatio >= 0.25;
  const mild =
    sample.packetLossFraction >= 0.03 ||
    sample.roundTripTimeMs >= 260 ||
    sample.frameDropRatio >= 0.12;

  if (severe) {
    streak = 0;
    bitrate = Math.max(bounds.minBitrateKbps, Math.floor(bitrate * 0.65));
    fps = Math.max(10, fps - 6);
    scale = Math.min(2.0, scale + 0.25);
  } else if (mild) {
    streak = 0;
    bitrate = Math.max(bounds.minBitrateKbps, Math.floor(bitrate * 0.82));
    if (bitrate <= Math.floor(bounds.minBitrateKbps * 1.25)) {
      fps = Math.max(12, fps - 3);
    }
  } else {
    streak += 1;
    if (streak >= RECOVERY_STREAK_THRESHOLD) {
      bitrate = Math.min(bounds.maxBitrateKbps, Math.floor(bitrate * 1.12));
      if (scale > 1.0) {
        scale = Math.max(1.0, scale - 0.25);
      } else if (fps < bounds.maxFps) {
        fps = Math.min(bounds.maxFps, fps + 3);
      }
      streak = 0;
    }
  }

  if (sample.availableOutboundKbps !== null && sample.availableOutboundKbps > 0) {
    const cap = Math.floor(sample.availableOutboundKbps * 0.85);
    bitrate = Math.max(bounds.minBitrateKbps, Math.min(bitrate, cap));
  }

  return {
    bitrateKbps: bitrate,
    targetFps: fps,
    resolutionScaleFactor: scale,
    healthyStreak: streak,
  };
}
