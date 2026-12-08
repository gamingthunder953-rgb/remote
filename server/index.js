import http from "node:http";
import { WebSocketServer, WebSocket } from "ws";

const PORT = Number(process.env.PORT || 8080);
const MAX_PAYLOAD = 1024 * 1024;
const ROOM_PATTERN = /^(?:[A-F0-9]{4}-){5}[A-F0-9]{4}$/;

const server = http.createServer((req, res) => {
  if (req.url === "/" || req.url === "/health") {
    res.writeHead(200, { "content-type": "application/json", "cache-control": "no-store" });
    res.end(JSON.stringify({ ok: true, service: "host-screen-share-signaling" }));
    return;
  }
  res.writeHead(404);
  res.end("Not found");
});

const wss = new WebSocketServer({ noServer: true, maxPayload: MAX_PAYLOAD, perMessageDeflate: false });
const rooms = new Map();

function sendError(socket, code, message) {
  if (socket.readyState === WebSocket.OPEN) socket.send(JSON.stringify({ error: code, message }));
}

function validEnvelope(raw) {
  let message;
  try { message = JSON.parse(raw); } catch { return null; }
  if (!message || typeof message !== "object" || Array.isArray(message)) return null;
  if (message.protocolVersion !== 1) return null;
  if (typeof message.type !== "string" || message.type.length > 48) return null;
  if (typeof message.messageId !== "string" || message.messageId.length > 128) return null;
  if (typeof message.senderFingerprint !== "string" || message.senderFingerprint.length > 64) return null;
  if (!Number.isSafeInteger(message.timestampEpochMs)) return null;
  if (typeof message.payloadJson !== "string" || message.payloadJson.length > MAX_PAYLOAD - 2048) return null;
  return message;
}

server.on("upgrade", (req, socket, head) => {
  let url;
  try { url = new URL(req.url || "/", "http://localhost"); } catch { socket.destroy(); return; }
  if (url.pathname !== "/ws") {
    socket.write("HTTP/1.1 404 Not Found\r\n\r\n");
    socket.destroy();
    return;
  }
  const roomId = url.searchParams.get("room") || "";
  const role = url.searchParams.get("role") || "";
  if (!ROOM_PATTERN.test(roomId) || !["host", "viewer"].includes(role)) {
    socket.write("HTTP/1.1 400 Bad Request\r\n\r\n");
    socket.destroy();
    return;
  }
  wss.handleUpgrade(req, socket, head, (ws) => {
    ws.roomId = roomId;
    ws.role = role;
    wss.emit("connection", ws);
  });
});

wss.on("connection", (ws) => {
  const roomId = ws.roomId;
  const role = ws.role;
  let room = rooms.get(roomId);
  if (!room) { room = { host: null, viewer: null }; rooms.set(roomId, room); }

  if (room[role] && room[role].readyState === WebSocket.OPEN) {
    sendError(ws, "ROLE_ALREADY_CONNECTED", "A connection for this role already exists.");
    ws.close(1013, "Role already connected");
    return;
  }

  room[role] = ws;
  ws.isAlive = true;
  ws.on("pong", () => { ws.isAlive = true; });

  ws.on("message", (data, isBinary) => {
    if (isBinary) { ws.close(1003, "Text JSON frames only"); return; }
    if (!validEnvelope(data.toString())) {
      sendError(ws, "INVALID_ENVELOPE", "Expected a valid protocol v1 JSON envelope.");
      return;
    }
    const peer = room[role === "host" ? "viewer" : "host"];
    if (!peer || peer.readyState !== WebSocket.OPEN) {
      sendError(ws, "PEER_OFFLINE", "The other device is not connected yet.");
      return;
    }
    if (peer.bufferedAmount > 2 * MAX_PAYLOAD) { ws.close(1013, "Peer is too slow"); return; }
    peer.send(data, { binary: false });
  });

  const remove = () => {
    if (room[role] === ws) room[role] = null;
    if (!room.host && !room.viewer) rooms.delete(roomId);
  };
  ws.on("close", remove);
  ws.on("error", remove);
});

const heartbeat = setInterval(() => {
  for (const ws of wss.clients) {
    if (ws.isAlive === false) { ws.terminate(); continue; }
    ws.isAlive = false;
    ws.ping();
  }
}, 30000);

server.listen(PORT, "0.0.0.0", () => console.log(`Signaling server listening on ${PORT}`));

function shutdown() {
  clearInterval(heartbeat);
  for (const ws of wss.clients) ws.close(1001, "Server shutting down");
  server.close(() => process.exit(0));
  setTimeout(() => process.exit(1), 5000).unref();
}
process.on("SIGTERM", shutdown);
process.on("SIGINT", shutdown);
