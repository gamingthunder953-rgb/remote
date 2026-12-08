# Host Screen Share (APK 1)

**Host Screen Share** is a transparent, consent-based Android remote screen-viewing Host application built in **Kotlin**, **Jetpack Compose**, **MediaProjection**, and **WebRTC** (video-only). It serves as **APK 1** in a two-application system where a companion **Viewer (APK 2)** receives real-time visual screen frames only while the Host owner explicitly authorizes sharing.

---

## 1. Core Privacy & Security Model

- **Visual Screen Only**: Captures and transmits visual display frames exclusively. Never captures or transmits microphone audio, system audio, phone-call audio, or ambient sound (`OfferToReceiveAudio=false`, zero `AudioTrack`).
- **No Remote Control**: Strictly view-only. No touch injection, keyboard injection, app launching, accessibility services, shell execution, or device administration.
- **Consent Per Session**: Persistent pairing remembers the Viewer's ECDSA P-256 public identity across app closures and device reboots, **never** permanent screen-capture permission. Every session requires explicit Host approval and Android's official `MediaProjection` consent dialog.
- **Hardware-Backed Credentials**: Host ECDSA P-256 identity keys and AES-256-GCM storage keys are generated inside **Android Keystore**. `allowBackup="false"` and backup exclusion rules prevent credential extraction.
- **Zero Disk Recording**: Screen frames pass directly from `VirtualDisplay` -> `SurfaceTextureHelper` -> `MediaCodec` (H.264) -> WebRTC SRTP. No screenshots, frame histories, or recordings are written to disk or sent to analytics.
- **Visible Ongoing Notification**: Sharing and paused states run inside `ScreenShareForegroundService` (`foregroundServiceType="mediaProjection"`) with a non-dismissible notification and an immediate **Stop Sharing** button.

---

## 2. Supported Versions & Permissions

- **Minimum SDK**: Android 8.0 (`API 26`)
- **Target / Compile SDK**: Android 15 (`API 35`)

Declared permissions in `app/src/main/AndroidManifest.xml`:
- `INTERNET` and `ACCESS_NETWORK_STATE`: TLS WebSocket signaling, WebRTC ICE/STUN/TURN transport, and Wi-Fi-to-cellular transition detection.
- `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_MEDIA_PROJECTION`: Mandatory foreground service binding for `MediaProjection` on Android 14+.
- `POST_NOTIFICATIONS`: Runtime permission (Android 13+) to display the ongoing sharing notification.

Explicitly omitted permissions: `RECORD_AUDIO`, `CAMERA`, `READ_CONTACTS`, `READ_SMS`, `ACCESS_FINE_LOCATION`, `BIND_ACCESSIBILITY_SERVICE`, `BIND_NOTIFICATION_LISTENER_SERVICE`, `RECEIVE_BOOT_COMPLETED`, and battery-optimization exemptions.

---

## 3. Architecture

```text
com.hostscreenshare
├── AppContainer.kt                    # Manual constructor DI container
├── HostScreenShareApp.kt              # Application entry point
├── MainActivity.kt                    # Compose NavHost + MediaProjection launcher
├── domain/model/SessionModels.kt      # States, PairedViewer, Settings, Diagnostics
├── security/
│   ├── KeystoreCryptoManager.kt       # AndroidKeyStore ECDSA P-256 + AES-256-GCM
│   ├── PairingValidator.kt            # Challenge TTL, constant-time code, 3-try lockout
│   └── RedactingLogger.kt             # Redacts tokens, codes, keys, ICE secrets
├── data/persistence/SecureStorage.kt  # AES-GCM encrypted local state (no capture flags)
├── capture/
│   ├── MediaCodecCapabilityInspector.kt # Runtime H.264 capability & alignment probing
│   ├── ScreenCaptureEngine.kt         # MediaProjection, VirtualDisplay, rotation, lock state
│   └── AdaptiveBitrateController.kt   # Congestion step-down & hysteresis recovery
├── network/
│   ├── ProtocolMessages.kt            # Versioned JSON wire envelope & payloads
│   ├── SignalingClient.kt             # wss:// OkHttp WebSocket + bounded backoff
│   └── WebRtcTransport.kt             # Video-only WebRTC PeerConnection + ICE restart
├── service/
│   └── ScreenShareForegroundService.kt # Visible ongoing notification + Stop action
├── session/
│   ├── SessionStateMachine.kt         # Pure deterministic 13-state lifecycle machine
│   └── SessionManager.kt              # Mutex-serialized coordinator & grace timers
└── ui/
    ├── MainViewModel.kt
    ├── components/QrCodeGenerator.kt  # Offline ZXing QR generator
    ├── theme/Theme.kt                 # Accessible Light/Dark Material 3 themes
    └── screens/                       # Onboarding, Main, Pairing, Devices, Settings, Diagnostics
```

---

## 4. Signaling & NAT Traversal Configuration

Host Screen Share requires a **TLS WebSocket (`wss://`) signaling relay** and optionally a **TURN server** (with ephemeral credentials) for symmetric NAT traversal. No production server URLs, API keys, or TURN secrets are embedded in the APK.

Configure in **Settings**:
1. **Signaling WebSocket URL**: `wss://<your-signaling-host>/ws` (`ws://` is rejected for non-loopback hosts).
2. **STUN Server URL**: e.g., `stun:stun.l.google.com:19302` or your own STUN endpoint.
3. **TURN Relay URL & Ephemeral Username**: Optional; pass short-lived TURN REST credentials via signaling or deployment settings.

See [`PROTOCOL.md`](PROTOCOL.md) for the complete Viewer (APK 2) wire protocol contract.

---

## 5. Build, Test, and Release Signing Commands

### Prerequisites
- JDK 17
- Android Studio Ladybug / Meerkat or Android SDK Command-line Tools (`platforms;android-35`, `build-tools;35.0.0`)
- Gradle 8.9 (or Android Studio bundled Gradle wrapper)

### Unit Tests & Instrumentation Tests
```bash
# Run JVM unit tests (pairing validation, state machine, adaptive bitrate, redactor)
./gradlew testDebugUnitTest

# Run Compose UI instrumentation tests on a connected device or emulator
./gradlew connectedDebugAndroidTest
```

### Debug APK Build
```bash
./gradlew assembleDebug
# Output APK: app/build/outputs/apk/debug/app-debug.apk
```

### Release-Capable Signed APK Build
1. Generate a release keystore (keep outside version control):
   ```bash
   keytool -genkeypair -v -keystore release-upload.jks \
     -alias host-screen-share -keyalg RSA -keysize 2048 -validity 10000
   ```
2. Create `keystore.properties` in the project root (gitignored) or export environment variables (`RELEASE_KEYSTORE_PATH`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`):
   ```properties
   storeFile=/absolute/path/to/release-upload.jks
   storePassword=YOUR_STORE_PASSWORD
   keyAlias=host-screen-share
   keyPassword=YOUR_KEY_PASSWORD
   ```
3. Build minified & signed release APK:
   ```bash
   ./gradlew assembleRelease
   # Output APK: app/build/outputs/apk/release/app-release.apk
   ```

---

## 6. Platform Limitations & Troubleshooting

- **`FLAG_SECURE` Content**: Banking apps, password managers, and DRM media render black frames on `VirtualDisplay`. Host Screen Share never attempts to bypass `FLAG_SECURE`.
- **Device Lock / Screen Off**: When the screen locks or turns off, `ScreenCaptureEngine` reports `UNAVAILABLE` to the Viewer. After unlocking, sharing enters `PAUSED` and requires deliberate Host action to resume.
- **Background Restrictions**: Android Doze / OEM battery savers may close idle WebSockets when the app is backgrounded without an active foreground sharing session. In that case, the Viewer accurately sees `UNAVAILABLE` after timeout—no hidden wake-locks or boot relaunchers are used.
- **MediaProjection Revocation**: Calling `MediaProjection.Callback.onStop()` (e.g., from Quick Settings / system tile / casting elsewhere) immediately releases resources and requires fresh OS consent for a new session.
