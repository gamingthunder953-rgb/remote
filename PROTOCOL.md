# Host ↔ Viewer Interoperability Protocol Contract (v1)

This document defines the exact wire protocol implemented by **Host Screen Share (APK 1)** so **Companion Viewer (APK 2)** can pair, authenticate, negotiate WebRTC streams, and receive accurate lifecycle status.

---

## 1. Transport & Envelope

- **Transport**: Encrypted WebSocket (`wss://`), UTF-8 JSON frames.
- **Envelope (`WireEnvelope`)**:
  ```json
  {
    "protocolVersion": 1,
    "type": "AUTH_HELLO",
    "messageId": "random-id-12bytes-b64url",
    "sessionId": "optional-session-id",
    "senderFingerprint": "A4B9-21F0-991C-...",
    "timestampEpochMs": 1733638800000,
    "payloadJson": "{...}"
  }
  ```

---

## 2. Pairing Flow (`PAIR_REQUEST` / `PAIR_RESPONSE`)

1. Host displays QR code & 8-char Crockford Base32 pairing code (`XXXX-XXXX`, 120s TTL, max 3 failed attempts):
   ```json
   {
     "v": 1,
     "challengeId": "base64url-16bytes",
     "code": "K9M4-W7QP",
     "hostPubKey": "<X.509 ECDSA P-256 Base64>",
     "signalingUrl": "wss://signal.example.com/ws",
     "expiresAt": 1733638920000
   }
   ```
2. Viewer generates its own durable ECDSA P-256 keypair, computes canonical transcript:
   ```text
   HSS-PAIR-V1|<challengeId>|<UPPERCASE_CODE_NO_HYPHEN>|<hostPubKey>|<viewerPubKey>
   ```
   and sends `PAIR_REQUEST` signed with `SHA256withECDSA`.
3. Host validates TTL, constant-time code match, rate limit, and signature, then prompts the Host user to **Approve** or **Reject**.
4. On approval, Host persists `(viewerDisplayName, viewerPublicKeyBase64, viewerFingerprint)` in Keystore-encrypted storage and returns `PAIR_RESPONSE` with Host's signature over:
   ```text
   HSS-PAIR-ACK|<challengeId>|<viewerFingerprint>|<hostFingerprint>
   ```

---

## 3. Mutual Reconnection Authentication (`AUTH_HELLO` → `AUTH_RESULT`)

Whenever Viewer reconnects without re-pairing:
1. Viewer sends `AUTH_HELLO`: `{ viewerFingerprint, viewerDisplayName, clientNonce }`.
2. Host checks `viewerFingerprint` against stored active `PairedViewer` (rejects immediately if unknown or revoked) and sends `AUTH_CHALLENGE`: `{ serverNonce, clientNonce, hostFingerprint, expiresAtEpochMs }` (30s TTL).
3. Viewer signs:
   ```text
   HSS-AUTH-V1|<serverNonce>|<clientNonce>|<hostFingerprint>|<viewerFingerprint>
   ```
   and sends `AUTH_VERIFY`.
4. Host verifies signature and responds `AUTH_RESULT` containing `{ authenticated: true, sessionToken, hostState }`. Unauthenticated peers cannot send `SESSION_REQUEST` or WebRTC signaling messages.

---

## 4. Session Approval, Stream Metadata & WebRTC

1. Viewer sends `SESSION_REQUEST` `{ sessionId, requestedAtEpochMs, viewerSupportsH264: true }`.
2. Host transitions to `AWAITING_HOST_APPROVAL` and emits `HOST_STATUS` `{ status: "AWAITING_APPROVAL" }`.
3. If Host owner approves and grants Android `MediaProjection` consent:
   - Host sends `SESSION_DECISION` `{ sessionId, approved: true }`.
   - Host sends `STREAM_METADATA` `{ sessionId, width, height, rotationDegrees, targetFps, maxBitrateKbps, codec: "H264", audioIncluded: false }`.
   - Host creates a **video-only** WebRTC offer (`WEBRTC_OFFER`, H.264 prioritized, `OfferToReceiveAudio=false`).
   - Viewer responds with `WEBRTC_ANSWER` and bidirectional `WEBRTC_ICE_CANDIDATE` messages.

---

## 5. Status, Pause/Resume, Heartbeats, Termination & Grace Period

| Wire `HostWireStatus` | Meaning on Viewer |
| :--- | :--- |
| `OFFLINE` | Host unreachable or unpaired |
| `ONLINE_IDLE` | Host online and authenticated; screen capture NOT active |
| `CONNECTING` | Signaling handshake in progress |
| `AWAITING_APPROVAL` | Waiting for Host owner to approve view request |
| `PERMISSION_PENDING` | Host owner approved; OS MediaProjection dialog open |
| `SHARING` | Live visual screen frames transmitting (no audio) |
| `PAUSED` | Host paused sharing; zero frames transmitted (do not show stale frame as live) |
| `RECONNECTING` | Temporary interruption within Host grace period |
| `UNAVAILABLE` | Device locked, screen off, or capture blocked |
| `TERMINATED` | Session ended; fresh approval & OS permission required |

- **Pause / Resume**: Host emits `SESSION_PAUSE` + `HOST_STATUS(PAUSED)` and gates frames off. Resuming emits `SESSION_RESUME` + `HOST_STATUS(SHARING)`.
- **Rotation / Resize**: Host emits updated `STREAM_METADATA` with new `width`, `height`, and `rotationDegrees`.
- **Termination**: Either side may send `SESSION_STOP`; Android system projection termination immediately sends `HOST_STATUS(TERMINATED)`.
- **Heartbeats**: Both peers send `HEARTBEAT` every 15s and reply with `HEARTBEAT_ACK`. If Host stops responding beyond Viewer timeout, Viewer must display `Host Unavailable` rather than a frozen frame.
