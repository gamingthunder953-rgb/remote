# Manual Verification & Hardware Test Plan

Run these physical-device tests on two Android devices (Android 8.0+ / API 26–35) with an active `wss://` signaling server before releasing APK 1.

## 1. Onboarding & Permission Audit
1. Fresh-install `app-debug.apk`.
2. Verify `OnboardingScreen` explicitly states: visual screen only, zero microphone/system/call audio, no remote control, consent per session.
3. Inspect `App Info -> Permissions`: confirm only `Notifications` (Android 13+) appears; Microphone, Camera, Location, Contacts, Accessibility, and Battery Exemption are absent.

## 2. Secure Pairing & Lockout
1. Open `Pair Device` -> generate QR + 8-char code.
2. Submit 3 incorrect codes from Viewer -> verify Host displays remaining attempts and locks pairing generation for 5 minutes after the 3rd failure.
3. Wait >120s on an unused challenge -> verify challenge expires and cannot be accepted.
4. Submit valid pairing request -> verify Host displays Viewer display name and SHA-256 fingerprint -> tap **Approve Pairing**.
5. Force-close Host app and reboot device -> reopen Host -> confirm paired Viewer persists in `PAIRED` state without auto-starting screen capture.

## 3. MediaProjection Consent & Denial
1. Connect paired Viewer and request a viewing session.
2. Verify Host enters `Awaiting Host Approval`. Tap **Approve**.
3. Verify the official Android `MediaProjection` system dialog opens. Tap **Cancel / Deny**.
4. Confirm Host returns cleanly to `CONNECTED`, Viewer sees `ONLINE_IDLE`, and no foreground service notification remains.
5. Repeat and tap **Start now** -> verify ongoing notification `"Sharing screen with <Viewer>"` appears with a **Stop Sharing** action.

## 4. Pause, Resume & Immediate Stop Controls
1. While sharing, tap **Pause Sharing** -> verify Viewer immediately switches to `PAUSED` status and stops receiving frames.
2. Tap **Resume Sharing** -> confirm frames resume and notification updates back to sharing.
3. Tap **Stop Sharing** from the notification shade -> verify `VirtualDisplay`, `MediaProjection`, and foreground service terminate immediately and Viewer transitions to `ONLINE_IDLE`/`TERMINATED`.

## 5. Rotation, Lock Screen, and `FLAG_SECURE`
1. Rotate Host device from portrait to landscape -> confirm `STREAM_METADATA` updates Viewer aspect ratio without crashing or leaking textures.
2. Open a `FLAG_SECURE` window (e.g., Settings Security / Banking / Password dialog) -> verify Viewer displays black/protected output without errors or bypasses.
3. Press power button to lock Host -> confirm Viewer displays `UNAVAILABLE`; unlock Host -> confirm Host stays `PAUSED` until owner taps **Resume Sharing**.

## 6. Network Switch, Grace Period, and Revocation
1. Switch Host from Wi-Fi to Cellular during active sharing -> verify `WebRtcTransport` triggers ICE restart and recovers within the grace period.
2. Disable Host network completely for longer than `reconnectionGracePeriodSec` -> confirm Host stops capture, releases resources, and records `CONNECTION_LOST_TIMEOUT`.
3. Open **Manage Paired Devices** -> tap **Revoke Pairing** -> verify subsequent Viewer `AUTH_HELLO` attempts fail with `"Unknown or revoked Viewer identity"`.
4. Repeat 10 consecutive start/stop cycles and inspect Android Studio Profiler memory/native graphics -> confirm zero `VirtualDisplay` or `SurfaceTextureHelper` leaks.
