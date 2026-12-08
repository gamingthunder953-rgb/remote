# Host Screen Share signaling server

This Node 20+ service relays protocol-v1 JSON signaling envelopes between one Host and one Viewer. It does not carry screen video; WebRTC transports media directly when the network permits.

## Deploy

Deploy this directory as a Node.js web service:
- Root directory: `server`
- Build command: `npm install`
- Start command: `npm start`
- Health check: `/health`

The provider must support HTTPS and WebSocket upgrades. Use its secure WebSocket URL in both apps, ending in `/ws`, e.g. `wss://YOUR-SERVICE-DOMAIN/ws`.

## Routing

Host connects with its stable public-key fingerprint as room key and role `host`. Viewer uses the same fingerprint and role `viewer`. The relay allows one live socket per role and forwards JSON frames only to the opposite role.

## Security

Pairing signatures and mutual authentication remain enforced by the Android apps. The relay never receives screen video. This initial version is not hardened for public production: someone who learns a Host fingerprint can try to occupy its Viewer slot. A private per-install room credential, abuse controls, monitoring, and provider-side protections are needed before broad public use. A public fingerprint is not a secret. Free hosting quotas and availability depend on the provider.
