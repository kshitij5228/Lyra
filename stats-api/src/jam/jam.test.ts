import { env, evictDurableObject, runDurableObjectAlarm, SELF } from "cloudflare:test";
import { afterEach, describe, expect, it } from "vitest";
import type { Env } from "../env.ts";
import { clientIp, hashId } from "../index.ts";
import {
  generateRoomCode,
  issueWsTicket,
  redactSecret,
  resolveTokenSecret,
  verifyParticipantToken,
  verifyWsTicket,
} from "./security.ts";
import { ROOM_CODE_ALPHABET, ROOM_CODE_LENGTH, type S2CMessage } from "./types.ts";

const workerEnv = env as unknown as Env;

interface WsClient {
  ws: WebSocket;
  nextMessage: (predicate?: (msg: S2CMessage) => boolean, timeoutMs?: number) => Promise<S2CMessage>;
  sendJson: (payload: unknown) => void;
  close: () => void;
}

const openSockets: WebSocket[] = [];
let ipSeq = 1;

function nextTestIp(): string {
  const oct3 = Math.floor(ipSeq / 250) + 1;
  const oct4 = (ipSeq % 250) + 1;
  ipSeq += 1;
  return `198.51.${oct3}.${oct4}`;
}

afterEach(() => {
  while (openSockets.length > 0) {
    const ws = openSockets.pop()!;
    try {
      ws.close(1000, "test cleanup");
    } catch {
      // Ignore closed sockets during test teardown.
    }
  }
});

async function connectWs(
  roomCode: string,
  ticket: string | null,
  options?: { useQueryParam?: "ticket" | "token"; headerMode?: "bearer" | "x-lyra-ticket"; ip?: string },
): Promise<{ status: number; client?: WsClient; body?: Record<string, unknown> }> {
  const mode = options?.useQueryParam;
  let url = `https://lyra.test/api/jam/rooms/${roomCode}/ws`;
  const headers: Record<string, string> = {
    Upgrade: "websocket",
    "CF-Connecting-IP": options?.ip ?? nextTestIp(),
  };

  if (ticket !== null) {
    if (mode === "ticket") {
      url += `?ticket=${encodeURIComponent(ticket)}`;
    } else if (mode === "token") {
      url += `?token=${encodeURIComponent(ticket)}`;
    } else if (options?.headerMode === "x-lyra-ticket") {
      headers["X-Lyra-Ticket"] = ticket;
    } else {
      headers.Authorization = `Bearer ${ticket}`;
    }
  }

  const response = await SELF.fetch(url, { headers });
  if (response.status !== 101 || !response.webSocket) {
    const body = (await response.json().catch(() => ({}))) as Record<string, unknown>;
    return { status: response.status, body };
  }

  const ws = response.webSocket;
  const backlog: S2CMessage[] = [];
  const waiters: Array<{
    predicate?: (msg: S2CMessage) => boolean;
    resolve: (msg: S2CMessage) => void;
    reject: (err: Error) => void;
    timer: ReturnType<typeof setTimeout>;
  }> = [];

  ws.addEventListener("message", (event: { data: unknown }) => {
    const msg = JSON.parse(String(event.data)) as S2CMessage;
    for (let i = 0; i < waiters.length; i++) {
      const waiter = waiters[i];
      if (!waiter.predicate || waiter.predicate(msg)) {
        waiters.splice(i, 1);
        clearTimeout(waiter.timer);
        waiter.resolve(msg);
        return;
      }
    }
    backlog.push(msg);
  });

  ws.accept();
  openSockets.push(ws);

  const client: WsClient = {
    ws,
    nextMessage(predicate, timeoutMs = 4000) {
      for (let i = 0; i < backlog.length; i++) {
        if (!predicate || predicate(backlog[i])) {
          return Promise.resolve(backlog.splice(i, 1)[0]);
        }
      }
      return new Promise<S2CMessage>((resolve, reject) => {
        const timer = setTimeout(() => {
          const idx = waiters.findIndex((w) => w.resolve === resolve);
          if (idx >= 0) waiters.splice(idx, 1);
          reject(new Error(`Timed out waiting for WebSocket message after ${timeoutMs}ms`));
        }, timeoutMs);
        waiters.push({ predicate, resolve, reject, timer });
      });
    },
    sendJson(payload: unknown) {
      ws.send(JSON.stringify(payload));
    },
    close() {
      try {
        ws.close(1000, "client closed");
      } catch {}
    },
  };

  return { status: 101, client };
}

function waitForSocketClose(ws: WebSocket, timeoutMs = 4000): Promise<{ code: number; reason: string }> {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error("Timed out waiting for WebSocket close")), timeoutMs);
    ws.addEventListener(
      "close",
      (ev: { code: number; reason: string }) => {
        clearTimeout(timer);
        resolve({ code: ev.code, reason: ev.reason });
      },
      { once: true },
    );
  });
}

async function createRoomHttp(
  displayName = "Host User",
  deviceId = "android_device_host_001",
  options?: { maxParticipants?: number; ip?: string },
) {
  const resp = await SELF.fetch("https://lyra.test/api/jam/rooms", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "CF-Connecting-IP": options?.ip ?? nextTestIp(),
    },
    body: JSON.stringify({
      deviceId,
      displayName,
      ...(options?.maxParticipants !== undefined ? { maxParticipants: options.maxParticipants } : {}),
    }),
  });
  return { status: resp.status, json: (await resp.json()) as any };
}

async function joinRoomHttp(
  roomCode: string,
  displayName: string,
  deviceId: string,
  ip?: string,
  bearerToken?: string,
) {
  const headers: Record<string, string> = {
    "Content-Type": "application/json",
    "CF-Connecting-IP": ip ?? nextTestIp(),
  };
  if (bearerToken) {
    headers["Authorization"] = `Bearer ${bearerToken}`;
  }
  const resp = await SELF.fetch(`https://lyra.test/api/jam/rooms/${roomCode}/join`, {
    method: "POST",
    headers,
    body: JSON.stringify({ deviceId, displayName }),
  });
  return { status: resp.status, json: (await resp.json()) as any };
}

const SAMPLE_TRACK_1 = {
  id: "spotify:track:4uLU6hMCjMI75M1A2tKUQC",
  source: "spotify" as const,
  title: "Track One",
  artist: "Artist A",
  album: "Album Alpha",
  durationMs: 210_000,
  artworkUrl: "https://i.scdn.co/image/ab67616d0000b27312345678",
};

const SAMPLE_TRACK_2 = {
  id: "youtube_music:dQw4w9WgXcQ",
  source: "youtube_music" as const,
  title: "Track Two",
  artist: "Artist B",
  durationMs: 185_000,
};

const SAMPLE_TRACK_3 = {
  id: "addon:custom:track-003",
  source: "addon" as const,
  title: "Track Three",
  artist: "Artist C",
  durationMs: 240_000,
};

describe("LYRA Jam Security & Validation Helpers", () => {
  it("requires configured secret without hardcoded fallback and masks secrets", async () => {
    expect(() => resolveTokenSecret({})).toThrow(/JAM_TOKEN_SECRET/);
    expect(() => resolveTokenSecret({ JAM_TOKEN_SECRET: "too-short" })).toThrow(/minimum 32/);
    expect(resolveTokenSecret({ JAM_TOKEN_SECRET: "s".repeat(32) })).toBe("s".repeat(32));
    const ephemeral = resolveTokenSecret({ ALLOW_EPHEMERAL_DEV_SECRET: "true" });
    expect(ephemeral.length).toBeGreaterThanOrEqual(32);
    expect(redactSecret("super-secret-value-12345")).toBe("supe...2345");
    expect(redactSecret("short")).toBe("***");

    const code = generateRoomCode();
    expect(code).toHaveLength(ROOM_CODE_LENGTH);
    for (const ch of code) {
      expect(ROOM_CODE_ALPHABET).toContain(ch);
    }

    const secret = "test-secret-0123456789abcdef";
    const expiredTicket = await issueWsTicket(
      { roomCode: code, participantId: "p_1", deviceId: "dev_12345678", ttlSec: 10, nowMs: 1_000_000 },
      secret,
    );
    const verifiedExpired = await verifyWsTicket(expiredTicket.ticket, code, secret, 1_000_000 + 20_000);
    expect(verifiedExpired).toEqual({ ok: false, reason: "token_expired" });

    const invalidRoom = await verifyParticipantToken("forged.token", code, secret);
    expect(invalidRoom).toEqual({ ok: false, reason: "invalid_token" });
  });
});

describe("LYRA Jam Durable Object & Worker Integration", () => {
  it("ignores caller-controlled forwarding headers and requires HMAC configuration", async () => {
    const request = new Request("https://lyra.test/api/presence", {
      headers: {
        "x-forwarded-for": "203.0.113.200",
        "x-vercel-id": "caller-controlled-value",
        "cf-connecting-ip": "198.51.100.17",
      },
    });
    expect(clientIp(request)).toBe("198.51.100.17");
    expect(clientIp(new Request("https://lyra.test/api/presence", {
      headers: { "x-forwarded-for": "203.0.113.200" },
    }))).toBe("unknown");
    await expect(hashId("123e4567-e89b-12d3-a456-426614174000", {} as Env)).rejects.toThrow("HASH_SECRET");
    await expect(hashId("123e4567-e89b-12d3-a456-426614174000", { HASH_SECRET: "short" } as Env)).rejects.toThrow("HASH_SECRET");
    const first = await hashId("123e4567-e89b-12d3-a456-426614174000", { HASH_SECRET: "a".repeat(32) } as Env);
    const second = await hashId("123e4567-e89b-12d3-a456-426614174000", { HASH_SECRET: "b".repeat(32) } as Env);
    expect(first).not.toBe(second);
  });

  it("disables legacy presence and stats endpoints cleanly by default", async () => {
    const health = await SELF.fetch("https://lyra.test/healthz");
    expect(health.status).toBe(200);
    expect(await health.json()).toEqual({
      ok: true,
      service: "lyra-api",
      jamEnabled: true,
      legacyPresenceEnabled: false,
    });

    const stats = await SELF.fetch("https://lyra.test/api/stats/live");
    expect(stats.status).toBe(410);
    const presence = await SELF.fetch("https://lyra.test/api/presence", {
      method: "POST",
      body: "{}",
    });
    expect(presence.status).toBe(410);
    const badge = await SELF.fetch("https://lyra.test/api/stats/live/badge.svg");
    expect(badge.status).toBe(410);
  });

  it("creates rooms with valid codes, supports joining, snapshots, and non-duplicating reconnects", async () => {
    const created = await createRoomHttp("  Host\u0000  Name ", "device_host_0001");
    expect(created.status).toBe(201);
    const code: string = created.json.roomCode;
    expect(code).toHaveLength(6);
    expect(created.json.role).toBe("host");
    expect(created.json.wsUrl).toBe(`wss://lyra.test/api/jam/rooms/${code}/ws`);
    expect(created.json.snapshot.participants[0].displayName).toBe("Host Name");
    expect(created.json.snapshot.lifecycle.maxParticipants).toBe(10);

    const hostConn = await connectWs(code, created.json.wsTicket);
    expect(hostConn.status).toBe(101);
    const hostSnap = await hostConn.client!.nextMessage((m) => m.type === "ROOM_SNAPSHOT");
    expect(hostSnap.type).toBe("ROOM_SNAPSHOT");
    if (hostSnap.type === "ROOM_SNAPSHOT") {
      expect(hostSnap.selfParticipantId).toBe(created.json.participantId);
    }

    const joined = await joinRoomHttp(code, "Guest Bob", "device_guest_0001");
    expect(joined.status).toBe(200);
    expect(joined.json.role).toBe("participant");

    // Host observes PARTICIPANT_JOINED on HTTP join and again when WS connects
    await hostConn.client!.nextMessage((m) => m.type === "PARTICIPANT_JOINED");

    const bobConn1 = await connectWs(code, joined.json.wsTicket, { headerMode: "x-lyra-ticket" });
    expect(bobConn1.status).toBe(101);
    const bobSnap = await bobConn1.client!.nextMessage((m) => m.type === "ROOM_SNAPSHOT");
    expect(bobSnap.type).toBe("ROOM_SNAPSHOT");

    // Unauthenticated or cross-participant deviceId-only reconnects must be rejected (no takeover)
    const spoofHost = await joinRoomHttp(code, "Evil Host", "device_host_0001");
    expect(spoofHost.status).toBe(403);
    const crossSpoofHost = await joinRoomHttp(code, "Evil Host 2", "device_host_0001", undefined, joined.json.participantToken);
    expect(crossSpoofHost.status).toBe(403);
    const spoofGuest = await joinRoomHttp(code, "Evil Guest", "device_guest_0001");
    expect(spoofGuest.status).toBe(403);

    // Same device rejoins with valid bearer proof / opens a fresh WS ticket -> replaces older socket cleanly without duplicate member
    const rejoin = await joinRoomHttp(code, "Guest Bob Updated", "device_guest_0001", undefined, joined.json.participantToken);
    expect(rejoin.status).toBe(200);
    expect(rejoin.json.participantId).toBe(joined.json.participantId);
    const bobClosed = waitForSocketClose(bobConn1.client!.ws);

    const bobConn2 = await connectWs(code, rejoin.json.wsTicket);
    expect(bobConn2.status).toBe(101);
    expect((await bobClosed).code).toBe(4001);

    const snap2 = await bobConn2.client!.nextMessage((m) => m.type === "ROOM_SNAPSHOT");
    if (snap2.type === "ROOM_SNAPSHOT") {
      expect(snap2.room.participants).toHaveLength(2);
      const bob = snap2.room.participants.find((p) => p.participantId === joined.json.participantId);
      expect(bob?.displayName).toBe("Guest Bob Updated");
      expect(bob?.connected).toBe(true);
    }

    // Authenticated GET snapshot works with bearer token
    const getResp = await SELF.fetch(`https://lyra.test/api/jam/rooms/${code}`, {
      headers: { Authorization: `Bearer ${joined.json.participantToken}` },
    });
    expect(getResp.status).toBe(200);
  });

  it("allows only the host to close a Jam room and notifies every participant", async () => {
    const created = await createRoomHttp("Host", "close_host_device_01");
    const code: string = created.json.roomCode;
    const hostConn = await connectWs(code, created.json.wsTicket);
    const host = hostConn.client!;
    await host.nextMessage((message) => message.type === "ROOM_SNAPSHOT");

    const joined = await joinRoomHttp(code, "Guest", "close_guest_device_01");
    const guestConn = await connectWs(code, joined.json.wsTicket);
    const guest = guestConn.client!;
    await guest.nextMessage((message) => message.type === "ROOM_SNAPSHOT");
    await host.nextMessage((message) => message.type === "PARTICIPANT_JOINED");

    guest.sendJson({ type: "CLOSE_ROOM" });
    const denied = await guest.nextMessage((message) => message.type === "ERROR");
    expect(denied.type).toBe("ERROR");
    if (denied.type === "ERROR") expect(denied.code).toBe("host_only");

    host.sendJson({ type: "CLOSE_ROOM" });
    const [hostClosed, guestClosed] = await Promise.all([
      host.nextMessage((message) => message.type === "ROOM_CLOSED"),
      guest.nextMessage((message) => message.type === "ROOM_CLOSED"),
    ]);
    expect(hostClosed.type).toBe("ROOM_CLOSED");
    expect(guestClosed.type).toBe("ROOM_CLOSED");
    if (hostClosed.type === "ROOM_CLOSED") expect(hostClosed.reason).toBe("host_closed");

    const snapshot = await SELF.fetch(`https://lyra.test/api/jam/rooms/${code}`, {
      headers: { Authorization: `Bearer ${created.json.participantToken}` },
    });
    expect(snapshot.status).toBe(404);
  });

  it("enforces room capacity limit and frees slot when a participant leaves", async () => {
    const created = await createRoomHttp("Host", "cap_host_device_1", { maxParticipants: 2 });
    expect(created.status).toBe(201);
    const code = created.json.roomCode;

    const g1 = await joinRoomHttp(code, "Guest 1", "cap_guest_device_1");
    expect(g1.status).toBe(200);

    const g2 = await joinRoomHttp(code, "Guest 2", "cap_guest_device_2");
    expect(g2.status).toBe(403);
    expect(g2.json.error).toBe("room_full");

    // Rejoining existing device while full is still allowed with valid bearer proof
    const g1Again = await joinRoomHttp(code, "Guest 1", "cap_guest_device_1", undefined, g1.json.participantToken);
    expect(g1Again.status).toBe(200);

    // Guest 1 leaves -> slot reopens for Guest 2
    const leaveResp = await SELF.fetch(`https://lyra.test/api/jam/rooms/${code}/leave`, {
      method: "POST",
      headers: { Authorization: `Bearer ${g1Again.json.participantToken}` },
    });
    expect(leaveResp.status).toBe(200);

    const g2Retry = await joinRoomHttp(code, "Guest 2", "cap_guest_device_2");
    expect(g2Retry.status).toBe(200);
  });

  it("enforces token/ticket security: rejects forged tokens, query participantTokens, and replays of wsTickets", async () => {
    const created = await createRoomHttp("Host", "sec_host_device_1");
    const code = created.json.roomCode;

    // Missing / forged bearer on REST endpoints
    const noAuth = await SELF.fetch(`https://lyra.test/api/jam/rooms/${code}`);
    expect(noAuth.status).toBe(401);
    const badAuth = await SELF.fetch(`https://lyra.test/api/jam/rooms/${code}`, {
      headers: { Authorization: "Bearer forged.invalid.signature" },
    });
    expect(badAuth.status).toBe(401);

    // WebSocket credentials in query strings are not accepted to avoid URL/log leakage.
    const queryTokenRes = await connectWs(code, created.json.participantToken, { useQueryParam: "token" });
    expect(queryTokenRes.status).toBe(403);
    const wrongTypTicketRes = await connectWs(code, created.json.participantToken, { useQueryParam: "ticket" });
    expect(wrongTypTicketRes.status).toBe(401);
    const queryTicketRes = await connectWs(code, created.json.wsTicket, { useQueryParam: "ticket" });
    expect(queryTicketRes.status).toBe(401);

    // Single-use wsTicket works once via Authorization and fails on replay
    const firstUse = await connectWs(code, created.json.wsTicket);
    expect(firstUse.status).toBe(101);
    await firstUse.client!.nextMessage((m) => m.type === "ROOM_SNAPSHOT");

    const replayUse = await connectWs(code, created.json.wsTicket);
    expect(replayUse.status).toBe(401);

    // Issuing a fresh ticket with valid participantToken succeeds
    const refreshResp = await SELF.fetch(`https://lyra.test/api/jam/rooms/${code}/ws-ticket`, {
      method: "POST",
      headers: { Authorization: `Bearer ${created.json.participantToken}` },
    });
    expect(refreshResp.status).toBe(200);
    const refreshed = (await refreshResp.json()) as any;
    const secondConn = await connectWs(code, refreshed.wsTicket);
    expect(secondConn.status).toBe(101);
  });

  it("enforces host-only transport & queue moderation, optimistic versions, and queue sync", async () => {
    const created = await createRoomHttp("DJ Host", "play_host_device_1");
    const code = created.json.roomCode;
    const host = (await connectWs(code, created.json.wsTicket)).client!;
    await host.nextMessage((m) => m.type === "ROOM_SNAPSHOT");

    const joined = await joinRoomHttp(code, "Listener", "play_guest_device_1");
    const guest = (await connectWs(code, joined.json.wsTicket)).client!;
    await guest.nextMessage((m) => m.type === "ROOM_SNAPSHOT");
    await host.nextMessage((m) => m.type === "PARTICIPANT_JOINED");

    // Guest CAN add tracks to queue
    guest.sendJson({ type: "ADD_TO_QUEUE", tracks: [SAMPLE_TRACK_1, SAMPLE_TRACK_2] });
    const q1Host = await host.nextMessage((m) => m.type === "QUEUE_UPDATED");
    const q1Guest = await guest.nextMessage((m) => m.type === "QUEUE_UPDATED");
    expect(q1Host.type).toBe("QUEUE_UPDATED");
    expect(q1Guest.type).toBe("QUEUE_UPDATED");
    if (q1Host.type !== "QUEUE_UPDATED") throw new Error("unexpected");
    expect(q1Host.queue).toHaveLength(2);
    expect(q1Host.currentIndex).toBe(0);
    expect(q1Host.actorParticipantId).toBe(joined.json.participantId);

    // Guest CANNOT send PLAY, PAUSE, SEEK, TRACK_CHANGED, REMOVE_FROM_QUEUE, REORDER_QUEUE
    for (const forbiddenMsg of [
      { type: "PLAY" },
      { type: "PAUSE" },
      { type: "SEEK", positionMs: 12_000 },
      { type: "TRACK_CHANGED", currentIndex: 1 },
      { type: "REMOVE_FROM_QUEUE", itemId: q1Host.queue[1].itemId },
      { type: "REORDER_QUEUE", fromIndex: 0, toIndex: 1 },
    ]) {
      guest.sendJson(forbiddenMsg);
      const err = await guest.nextMessage((m) => m.type === "ERROR");
      if (err.type !== "ERROR") throw new Error("expected ERROR");
      expect(err.code).toBe("host_only");
    }

    // Host adds a 3rd track with insertNext: true -> inserted right after currentIndex 0
    host.sendJson({ type: "ADD_TO_QUEUE", tracks: [SAMPLE_TRACK_3], insertNext: true });
    const q2 = await host.nextMessage((m) => m.type === "QUEUE_UPDATED");
    await guest.nextMessage((m) => m.type === "QUEUE_UPDATED");
    if (q2.type !== "QUEUE_UPDATED") throw new Error("unexpected");
    expect(q2.queue.map((i) => i.track.id)).toEqual([
      SAMPLE_TRACK_1.id,
      SAMPLE_TRACK_3.id,
      SAMPLE_TRACK_2.id,
    ]);

    // Stale expectedQueueVersion is rejected
    host.sendJson({ type: "REORDER_QUEUE", fromIndex: 1, toIndex: 2, expectedQueueVersion: 1 });
    const staleQ = await host.nextMessage((m) => m.type === "ERROR");
    if (staleQ.type !== "ERROR") throw new Error("expected ERROR");
    expect(staleQ.code).toBe("stale_queue_version");

    // Host playback controls: PLAY -> SEEK -> PAUSE -> TRACK_CHANGED -> REORDER -> REMOVE
    host.sendJson({ type: "PLAY", positionMs: 1_500 });
    const playMsg = await guest.nextMessage((m) => m.type === "PLAYBACK_UPDATED");
    await host.nextMessage((m) => m.type === "PLAYBACK_UPDATED");
    if (playMsg.type !== "PLAYBACK_UPDATED") throw new Error("unexpected");
    expect(playMsg.playback.isPlaying).toBe(true);
    expect(playMsg.playback.basePositionMs).toBe(1_500);

    // Stale stateVersion rejected
    host.sendJson({ type: "SEEK", positionMs: 5_000, expectedStateVersion: 1 });
    const staleS = await host.nextMessage((m) => m.type === "ERROR");
    if (staleS.type !== "ERROR") throw new Error("expected ERROR");
    expect(staleS.code).toBe("stale_state_version");

    host.sendJson({ type: "SEEK", positionMs: 42_000 });
    const seekMsg = await guest.nextMessage((m) => m.type === "PLAYBACK_UPDATED");
    await host.nextMessage((m) => m.type === "PLAYBACK_UPDATED");
    if (seekMsg.type !== "PLAYBACK_UPDATED") throw new Error("unexpected");
    expect(seekMsg.playback.basePositionMs).toBe(42_000);

    host.sendJson({ type: "PAUSE", positionMs: 45_000 });
    const pauseMsg = await guest.nextMessage((m) => m.type === "PLAYBACK_UPDATED");
    await host.nextMessage((m) => m.type === "PLAYBACK_UPDATED");
    if (pauseMsg.type !== "PLAYBACK_UPDATED") throw new Error("unexpected");
    expect(pauseMsg.playback.isPlaying).toBe(false);

    // Move currently playing track (index 0) to index 1 -> currentIndex tracks it to 1
    host.sendJson({ type: "REORDER_QUEUE", fromIndex: 0, toIndex: 1 });
    const reordered = await host.nextMessage((m) => m.type === "QUEUE_UPDATED");
    await guest.nextMessage((m) => m.type === "QUEUE_UPDATED");
    if (reordered.type !== "QUEUE_UPDATED") throw new Error("unexpected");
    expect(reordered.currentIndex).toBe(1);
    expect(reordered.currentTrack?.id).toBe(SAMPLE_TRACK_1.id);

    // Removing current playing item (index 1) emits QUEUE_UPDATED and TRACK_CHANGED(queue_removed)
    host.sendJson({ type: "REMOVE_FROM_QUEUE", itemId: reordered.queue[1].itemId });
    await guest.nextMessage((m) => m.type === "QUEUE_UPDATED");
    const removedTrackEv = await guest.nextMessage((m) => m.type === "TRACK_CHANGED");
    if (removedTrackEv.type !== "TRACK_CHANGED") throw new Error("unexpected");
    expect(removedTrackEv.reason).toBe("queue_removed");
    expect(removedTrackEv.currentTrack?.id).toBe(SAMPLE_TRACK_2.id);

    // PING / PONG clock sync
    guest.sendJson({ type: "PING", clientTimeMs: 123456 });
    const pong = await guest.nextMessage((m) => m.type === "PONG");
    if (pong.type !== "PONG") throw new Error("unexpected");
    expect(pong.clientTimeMs).toBe(123456);
    expect(pong.serverTimeMs).toBeGreaterThan(0);
  });

  it("rejects participant skip requests and advances only on a host track change", async () => {
    const created = await createRoomHttp("Host", "vote_host_device_1");
    const code = created.json.roomCode;
    const host = (await connectWs(code, created.json.wsTicket)).client!;
    await host.nextMessage((m) => m.type === "ROOM_SNAPSHOT");

    const g1Join = await joinRoomHttp(code, "Alice", "vote_guest_alice_1");
    const alice = (await connectWs(code, g1Join.json.wsTicket)).client!;
    await alice.nextMessage((m) => m.type === "ROOM_SNAPSHOT");

    const g2Join = await joinRoomHttp(code, "Bob", "vote_guest_bob_1");
    const bob = (await connectWs(code, g2Join.json.wsTicket)).client!;
    await bob.nextMessage((m) => m.type === "ROOM_SNAPSHOT");

    host.sendJson({ type: "ADD_TO_QUEUE", tracks: [SAMPLE_TRACK_1, SAMPLE_TRACK_2] });
    await host.nextMessage((m) => m.type === "QUEUE_UPDATED");
    await alice.nextMessage((m) => m.type === "QUEUE_UPDATED");
    await bob.nextMessage((m) => m.type === "QUEUE_UPDATED");

    alice.sendJson({ type: "VOTE_SKIP", trackIndex: 0 });
    const denied = await alice.nextMessage((m) => m.type === "ERROR");
    if (denied.type !== "ERROR") throw new Error("unexpected");
    expect(denied.code).toBe("host_only");

    host.sendJson({ type: "TRACK_CHANGED", currentIndex: 1, isPlaying: true });
    const skipped = await host.nextMessage((m) => m.type === "TRACK_CHANGED");
    if (skipped.type !== "TRACK_CHANGED") throw new Error("unexpected");
    expect(skipped.reason).toBe("host");
    expect(skipped.currentIndex).toBe(1);
    expect(skipped.playback.skipVotes).toEqual([]);
  });

  it("supports kicking participants and manual host ownership transfer with revocation of old host", async () => {
    const created = await createRoomHttp("Host", "mod_host_device_1");
    const code = created.json.roomCode;
    const host = (await connectWs(code, created.json.wsTicket)).client!;
    await host.nextMessage((m) => m.type === "ROOM_SNAPSHOT");

    const aliceJoin = await joinRoomHttp(code, "Alice", "mod_alice_device_1");
    const alice = (await connectWs(code, aliceJoin.json.wsTicket)).client!;
    await alice.nextMessage((m) => m.type === "ROOM_SNAPSHOT");

    const bobJoin = await joinRoomHttp(code, "Bob", "mod_bob_device_1");
    const bob = (await connectWs(code, bobJoin.json.wsTicket)).client!;
    await bob.nextMessage((m) => m.type === "ROOM_SNAPSHOT");

    host.sendJson({ type: "ADD_TO_QUEUE", tracks: [SAMPLE_TRACK_1] });
    await alice.nextMessage((m) => m.type === "QUEUE_UPDATED");

    // Host kicks Bob
    const bobClosed = waitForSocketClose(bob.ws);
    host.sendJson({ type: "KICK_PARTICIPANT", targetParticipantId: bobJoin.json.participantId });
    const bobErr = await bob.nextMessage((m) => m.type === "ERROR");
    expect(bobErr.type).toBe("ERROR");
    expect((await bobClosed).code).toBe(4003);

    const leftEv = await alice.nextMessage((m) => m.type === "PARTICIPANT_LEFT");
    if (leftEv.type !== "PARTICIPANT_LEFT") throw new Error("unexpected");
    expect(leftEv.reason).toBe("kicked");

    // Kicked Bob cannot use old participantToken anymore
    const kickedSnapshot = await SELF.fetch(`https://lyra.test/api/jam/rooms/${code}`, {
      headers: { Authorization: `Bearer ${bobJoin.json.participantToken}` },
    });
    expect(kickedSnapshot.status).toBe(403);

    // Host transfers ownership to Alice
    host.sendJson({ type: "TRANSFER_HOST", targetParticipantId: aliceJoin.json.participantId });
    const hostChanged = await alice.nextMessage((m) => m.type === "HOST_CHANGED");
    await host.nextMessage((m) => m.type === "HOST_CHANGED");
    if (hostChanged.type !== "HOST_CHANGED") throw new Error("unexpected");
    expect(hostChanged.hostId).toBe(aliceJoin.json.participantId);
    expect(hostChanged.reason).toBe("transfer");

    // Previous host now loses host controls even though old participantToken had role:"host"
    host.sendJson({ type: "PLAY" });
    const denied = await host.nextMessage((m) => m.type === "ERROR");
    if (denied.type !== "ERROR") throw new Error("expected ERROR");
    expect(denied.code).toBe("host_only");

    // New host Alice can control playback
    alice.sendJson({ type: "PLAY" });
    const alicePlay = await host.nextMessage((m) => m.type === "PLAYBACK_UPDATED");
    if (alicePlay.type !== "PLAYBACK_UPDATED") throw new Error("unexpected");
    expect(alicePlay.actorParticipantId).toBe(aliceJoin.json.participantId);
    expect(alicePlay.playback.isPlaying).toBe(true);
  });

  it("handles host 30s grace reconnect, alarm auto host-transfer, empty cleanup, and DO hibernation eviction", async () => {
    const created = await createRoomHttp("Original Host", "life_host_device_1");
    const code = created.json.roomCode;
    const host1 = (await connectWs(code, created.json.wsTicket)).client!;
    await host1.nextMessage((m) => m.type === "ROOM_SNAPSHOT");

    const aliceJoin = await joinRoomHttp(code, "Alice", "life_alice_device_1");
    const alice = (await connectWs(code, aliceJoin.json.wsTicket)).client!;
    await alice.nextMessage((m) => m.type === "ROOM_SNAPSHOT");

    host1.sendJson({ type: "ADD_TO_QUEUE", tracks: [SAMPLE_TRACK_1, SAMPLE_TRACK_2] });
    await host1.nextMessage((m) => m.type === "QUEUE_UPDATED");
    await alice.nextMessage((m) => m.type === "QUEUE_UPDATED");
    host1.sendJson({ type: "PLAY", positionMs: 9_000 });
    await alice.nextMessage((m) => m.type === "PLAYBACK_UPDATED");

    // Evict DO while WebSockets hibernate -> DO reloads state cleanly from SQLite + attachments
    const stub = workerEnv.JAM_ROOMS.get(workerEnv.JAM_ROOMS.idFromName(code));
    await evictDurableObject(stub, { webSockets: "hibernate" });

    alice.sendJson({ type: "PING", clientTimeMs: 777 });
    const pongAfterEvict = await alice.nextMessage((m) => m.type === "PONG");
    expect(pongAfterEvict.type).toBe("PONG");

    host1.sendJson({ type: "SEEK", positionMs: 25_000 });
    const seekAfterEvict = await alice.nextMessage((m) => m.type === "PLAYBACK_UPDATED");
    if (seekAfterEvict.type !== "PLAYBACK_UPDATED") throw new Error("unexpected");
    expect(seekAfterEvict.playback.basePositionMs).toBe(25_000);

    // Host disconnects -> starts grace timer; host reconnects within grace -> timer clears
    host1.close();
    const disc1 = await alice.nextMessage((m) => m.type === "PARTICIPANT_LEFT");
    if (disc1.type !== "PARTICIPANT_LEFT") throw new Error("unexpected");
    expect(disc1.hostGraceDeadlineMs).not.toBeNull();

    const hostTicketResp = await SELF.fetch(`https://lyra.test/api/jam/rooms/${code}/ws-ticket`, {
      method: "POST",
      headers: { Authorization: `Bearer ${created.json.participantToken}` },
    });
    const hostTicket2 = ((await hostTicketResp.json()) as any).wsTicket;
    const host2 = (await connectWs(code, hostTicket2)).client!;
    const hostSnap2 = await host2.nextMessage((m) => m.type === "ROOM_SNAPSHOT");
    if (hostSnap2.type !== "ROOM_SNAPSHOT") throw new Error("unexpected");
    expect(hostSnap2.room.hostId).toBe(created.json.participantId);
    expect(hostSnap2.room.lifecycle.hostGraceDeadlineMs).toBeNull();
    expect(hostSnap2.room.queue).toHaveLength(2);

    // Host disconnects and does NOT return -> grace alarm promotes Alice automatically
    host2.close();
    await alice.nextMessage((m) => m.type === "PARTICIPANT_LEFT");
    const ranGrace = await runDurableObjectAlarm(stub);
    expect(ranGrace).toBe(true);

    const autoTransfer = await alice.nextMessage((m) => m.type === "HOST_CHANGED");
    if (autoTransfer.type !== "HOST_CHANGED") throw new Error("unexpected");
    expect(autoTransfer.hostId).toBe(aliceJoin.json.participantId);
    expect(autoTransfer.reason).toBe("grace_expired");

    // Alice disconnects -> room is empty -> empty cleanup alarm wipes room storage
    alice.close();
    const ranCleanup = await runDurableObjectAlarm(stub);
    expect(ranCleanup).toBe(true);

    const checkDeleted = await SELF.fetch(`https://lyra.test/api/jam/rooms/${code}`, {
      headers: { Authorization: `Bearer ${aliceJoin.json.participantToken}` },
    });
    expect(checkDeleted.status).toBe(404);
  });

  it("rejects forbidden credential/CDN-stream fields, oversized payloads, malformed JSON, and enforces rate limits", async () => {
    // Reject forbidden fields on HTTP create
    const badCreateCreds = await SELF.fetch("https://lyra.test/api/jam/rooms", {
      method: "POST",
      headers: { "Content-Type": "application/json", "CF-Connecting-IP": nextTestIp() },
      body: JSON.stringify({
        deviceId: "bad_device_0001",
        displayName: "Bad",
        sp_dc: "secret_cookie",
      }),
    });
    expect(badCreateCreds.status).toBe(403);

    const badCreateRole = await SELF.fetch("https://lyra.test/api/jam/rooms", {
      method: "POST",
      headers: { "Content-Type": "application/json", "CF-Connecting-IP": nextTestIp() },
      body: JSON.stringify({
        deviceId: "bad_device_0002",
        displayName: "Bad",
        role: "host",
      }),
    });
    expect(badCreateRole.status).toBe(403);

    // Oversized HTTP body (> 16 KiB)
    const hugeBody = await SELF.fetch("https://lyra.test/api/jam/rooms", {
      method: "POST",
      headers: { "Content-Type": "application/json", "CF-Connecting-IP": nextTestIp() },
      body: JSON.stringify({
        deviceId: "huge_device_0001",
        displayName: "A".repeat(20_000),
      }),
    });
    expect(hugeBody.status).toBe(413);

    // Per-IP room creation rate limit (10/min -> 11th returns 429)
    const spamIp = nextTestIp();
    for (let i = 0; i < 10; i++) {
      const okCreate = await createRoomHttp(`User ${i}`, `spam_dev_0000_${i}`, { ip: spamIp });
      expect(okCreate.status).toBe(201);
    }
    const throttled = await createRoomHttp("User 11", "spam_dev_0000_11", { ip: spamIp });
    expect(throttled.status).toBe(429);
    expect(throttled.json.error).toBe("rate_limited");

    // WS malformed JSON, oversized WS payload, CDN googlevideo stream URL rejection
    const created = await createRoomHttp("Host", "val_host_device_1");
    const host = (await connectWs(created.json.roomCode, created.json.wsTicket)).client!;
    await host.nextMessage((m) => m.type === "ROOM_SNAPSHOT");

    host.ws.send("{not-valid-json");
    const jsonErr = await host.nextMessage((m) => m.type === "ERROR");
    if (jsonErr.type !== "ERROR") throw new Error("unexpected");
    expect(jsonErr.code).toBe("invalid_json");

    host.ws.send("x".repeat(20_000));
    const sizeErr = await host.nextMessage((m) => m.type === "ERROR");
    if (sizeErr.type !== "ERROR") throw new Error("unexpected");
    expect(sizeErr.code).toBe("payload_too_large");

    host.sendJson({
      type: "ADD_TO_QUEUE",
      tracks: [
        {
          id: "https://rr1---sn-abcd.googlevideo.com/videoplayback?sig=123",
          source: "youtube_music",
          title: "Leaked URL",
          artist: "Blocked",
          durationMs: 120_000,
        },
      ],
    });
    const streamErr = await host.nextMessage((m) => m.type === "ERROR");
    if (streamErr.type !== "ERROR") throw new Error("unexpected");
    expect(streamErr.code).toBe("forbidden");
  });

  it("handles voluntary host LEAVE_ROOM auto-transfer, binary WS frame rejection, unknown rooms, and WS burst rate limit", async () => {
    // Unknown and invalid room codes
    const invalidCode = await joinRoomHttp("BAD", "User", "dev_invalid_code_1");
    expect(invalidCode.status).toBe(400);
    const missingRoom = await joinRoomHttp("ABCDEF", "User", "dev_missing_room_1");
    expect(missingRoom.status).toBe(404);

    // Voluntary LEAVE_ROOM by host immediately transfers host ownership to remaining connected participant
    const created = await createRoomHttp("Leaving Host", "leave_host_dev_1");
    const code = created.json.roomCode;
    const host = (await connectWs(code, created.json.wsTicket)).client!;
    await host.nextMessage((m) => m.type === "ROOM_SNAPSHOT");

    const guestJoin = await joinRoomHttp(code, "Inheritor", "leave_guest_dev_1");
    const guest = (await connectWs(code, guestJoin.json.wsTicket)).client!;
    await guest.nextMessage((m) => m.type === "ROOM_SNAPSHOT");

    const hostClosed = waitForSocketClose(host.ws);
    host.sendJson({ type: "LEAVE_ROOM" });
    expect((await hostClosed).code).toBe(1000);

    const leftEv = await guest.nextMessage((m) => m.type === "PARTICIPANT_LEFT");
    if (leftEv.type !== "PARTICIPANT_LEFT") throw new Error("unexpected");
    expect(leftEv.reason).toBe("left");

    const promoted = await guest.nextMessage((m) => m.type === "HOST_CHANGED");
    if (promoted.type !== "HOST_CHANGED") throw new Error("unexpected");
    expect(promoted.hostId).toBe(guestJoin.json.participantId);
    expect(promoted.reason).toBe("transfer");

    // Binary WS frames are rejected cleanly
    guest.ws.send(new Uint8Array([1, 2, 3, 4]));
    const binaryErr = await guest.nextMessage((m) => m.type === "ERROR");
    if (binaryErr.type !== "ERROR") throw new Error("unexpected");
    expect(binaryErr.code).toBe("invalid_message");

    // WebSocket message burst rate limit (> 60 messages per 10s window)
    for (let i = 0; i < 62; i++) {
      guest.sendJson({ type: "PING", clientTimeMs: i });
    }
    const rateErr = await guest.nextMessage((m) => m.type === "ERROR" && m.code === "rate_limited");
    expect(rateErr.type).toBe("ERROR");
  });

  it("supports protocol v2 permissions, CLEAR_QUEUE, SYNC_REQUEST, playback status, requestId dedupe, and reconnect events", async () => {
    const created = await createRoomHttp("Host V2", "v2_host_dev_1");
    const code = created.json.roomCode;
    const host = (await connectWs(code, created.json.wsTicket)).client!;
    const hostSnap = await host.nextMessage((m) => m.type === "ROOM_SNAPSHOT");
    if (hostSnap.type !== "ROOM_SNAPSHOT") throw new Error("unexpected");
    expect(hostSnap.protocolVersion).toBe(2);
    expect(hostSnap.room.permissions?.allowParticipantQueue).toBe(true);

    const guestJoin = await joinRoomHttp(code, "Guest V2", "v2_guest_dev_1");
    const guest = (await connectWs(code, guestJoin.json.wsTicket)).client!;
    await guest.nextMessage((m) => m.type === "ROOM_SNAPSHOT");
    await host.nextMessage((m) => m.type === "PARTICIPANT_JOINED");

    // Host restricts participant queue additions
    host.sendJson({ type: "UPDATE_PERMISSIONS", allowParticipantQueue: false, requestId: "perm_lock_1" });
    const permEv = await guest.nextMessage((m) => m.type === "PERMISSIONS_UPDATED");
    if (permEv.type !== "PERMISSIONS_UPDATED") throw new Error("unexpected");
    expect(permEv.permissions.allowParticipantQueue).toBe(false);

    // Guest add attempt is blocked server-side
    guest.sendJson({
      type: "ADD_TO_QUEUE",
      tracks: [
        { id: "spotify:track:t1", source: "spotify", title: "Blocked", artist: "Artist", durationMs: 180_000 },
      ],
    });
    const forbidErr = await guest.nextMessage((m) => m.type === "ERROR");
    if (forbidErr.type !== "ERROR") throw new Error("unexpected");
    expect(forbidErr.code).toBe("forbidden");

    // Host adds track with duplicate requestId -> applied exactly once
    const track = { id: "spotify:track:t2", source: "spotify", title: "Track Two", artist: "Artist", durationMs: 200_000 };
    host.sendJson({ type: "ADD_TO_QUEUE", tracks: [track], requestId: "add_req_once_1" });
    const q1 = await host.nextMessage((m) => m.type === "QUEUE_UPDATED");
    if (q1.type !== "QUEUE_UPDATED") throw new Error("unexpected");
    expect(q1.queue).toHaveLength(1);
    await guest.nextMessage((m) => m.type === "QUEUE_UPDATED");
    const seq1 = q1.seq ?? 0;

    // Duplicate replay ignored
    host.sendJson({ type: "ADD_TO_QUEUE", tracks: [track], requestId: "add_req_once_1" });

    // Buffering / unavailable status propagates honestly without breaking queue
    guest.sendJson({ type: "BUFFERING_STARTED", trackId: "spotify:track:t2" });
    const bufEv = await host.nextMessage((m) => m.type === "PARTICIPANT_STATUS_UPDATED");
    if (bufEv.type !== "PARTICIPANT_STATUS_UPDATED") throw new Error("unexpected");
    expect(bufEv.playbackStatus).toBe("buffering");
    expect((bufEv.seq ?? 0) > seq1).toBe(true);

    guest.sendJson({ type: "PLAYBACK_UNAVAILABLE", trackId: "spotify:track:t2", reason: "No match" });
    const unavailEv = await host.nextMessage((m) => m.type === "PARTICIPANT_STATUS_UPDATED");
    if (unavailEv.type !== "PARTICIPANT_STATUS_UPDATED") throw new Error("unexpected");
    expect(unavailEv.playbackStatus).toBe("unavailable");

    // SYNC_REQUEST returns authoritative SYNC_RESPONSE
    guest.sendJson({ type: "SYNC_REQUEST", clientTimeMs: 12_345 });
    const syncRes = await guest.nextMessage((m) => m.type === "SYNC_RESPONSE");
    if (syncRes.type !== "SYNC_RESPONSE") throw new Error("unexpected");
    expect(syncRes.clientTimeMs).toBe(12_345);
    expect(syncRes.room.queue).toHaveLength(1);

    // Host clears queue -> emits QUEUE_CLEARED + empty QUEUE_UPDATED
    host.sendJson({ type: "CLEAR_QUEUE" });
    const clearedEv = await guest.nextMessage((m) => m.type === "QUEUE_CLEARED");
    if (clearedEv.type !== "QUEUE_CLEARED") throw new Error("unexpected");
    const emptyQ = await guest.nextMessage((m) => m.type === "QUEUE_UPDATED");
    if (emptyQ.type !== "QUEUE_UPDATED") throw new Error("unexpected");
    expect(emptyQ.queue).toHaveLength(0);
    expect(emptyQ.currentIndex).toBe(-1);
  });

  it("validates track durationMs boundaries strictly and preserves host add even when participant queue is locked", async () => {
    const created = await createRoomHttp("Host Locked", "dur_host_dev_1");
    const code = created.json.roomCode;
    const host = (await connectWs(code, created.json.wsTicket)).client!;
    await host.nextMessage((m) => m.type === "ROOM_SNAPSHOT");

    // Lock participant queue additions — host must STILL be allowed to add songs
    host.sendJson({ type: "UPDATE_PERMISSIONS", allowParticipantQueue: false, requestId: "lock_q_1" });
    const permEv = await host.nextMessage((m) => m.type === "PERMISSIONS_UPDATED");
    expect(permEv.requestId).toBe("lock_q_1");

    // 0 ms (unknown) and 86_400_000 ms (24h boundary) succeed for host
    host.sendJson({
      type: "ADD_TO_QUEUE",
      tracks: [
        { id: "ytm:track:zeroDur", source: "youtube_music", title: "Zero Dur", artist: "Artist", durationMs: 0 },
        { id: "spotify:track:maxDur", source: "spotify", title: "24h Boundary", artist: "Artist", durationMs: 86_400_000 },
      ],
      requestId: "valid_bounds_1",
    });
    const added = await host.nextMessage((m) => m.type === "QUEUE_UPDATED");
    if (added.type !== "QUEUE_UPDATED") throw new Error("unexpected");
    expect(added.requestId).toBe("valid_bounds_1");
    expect(added.queue).toHaveLength(2);
    expect(added.queue[0].track.durationMs).toBe(0);
    expect(added.queue[1].track.durationMs).toBe(86_400_000);

    // Invalid durations rejected cleanly without corrupting queue
    const invalidCases: Array<Record<string, unknown>> = [
      { id: "t_missing", source: "spotify", title: "Missing Dur", artist: "A" },
      { id: "t_float", source: "spotify", title: "Float Dur", artist: "A", durationMs: 270000.5 },
      { id: "t_neg", source: "spotify", title: "Neg Dur", artist: "A", durationMs: -100 },
      { id: "t_over", source: "spotify", title: "Over Max", artist: "A", durationMs: 86_400_001 },
      { id: "t_nan", source: "spotify", title: "String Dur", artist: "A", durationMs: "NaN" },
    ];
    for (const invalidTrack of invalidCases) {
      host.sendJson({ type: "ADD_TO_QUEUE", tracks: [invalidTrack] });
      const err = await host.nextMessage((m) => m.type === "ERROR");
      if (err.type !== "ERROR") throw new Error("unexpected");
      expect(err.code).toBe("invalid_track");
    }
  });

  it("maintains consistent monotonic state across rapid pause, seek, and resume with requestId forwarding", async () => {
    const created = await createRoomHttp("Sync Host", "sync_host_dev_1");
    const code = created.json.roomCode;
    const host = (await connectWs(code, created.json.wsTicket)).client!;
    await host.nextMessage((m) => m.type === "ROOM_SNAPSHOT");

    const guestJoin = await joinRoomHttp(code, "Sync Guest", "sync_guest_dev_1");
    const guest = (await connectWs(code, guestJoin.json.wsTicket)).client!;
    await guest.nextMessage((m) => m.type === "ROOM_SNAPSHOT");
    await host.nextMessage((m) => m.type === "PARTICIPANT_JOINED");

    host.sendJson({
      type: "ADD_TO_QUEUE",
      tracks: [{ id: "ytm:track:sync1", source: "youtube_music", title: "Sync Track", artist: "Artist", durationMs: 240_000 }],
      requestId: "req_add_sync_1",
    });
    const qUp = await guest.nextMessage((m) => m.type === "QUEUE_UPDATED");
    if (qUp.type !== "QUEUE_UPDATED") throw new Error("unexpected");
    expect(qUp.requestId).toBe("req_add_sync_1");
    await host.nextMessage((m) => m.type === "QUEUE_UPDATED");

    host.sendJson({ type: "PLAY", positionMs: 0, requestId: "req_play_1" });
    const p1 = await guest.nextMessage((m) => m.type === "PLAYBACK_UPDATED");
    if (p1.type !== "PLAYBACK_UPDATED") throw new Error("unexpected");
    expect(p1.requestId).toBe("req_play_1");
    expect(p1.playback.isPlaying).toBe(true);

    host.sendJson({ type: "PAUSE", positionMs: 32_500, expectedStateVersion: p1.stateVersion, requestId: "req_pause_1" });
    const p2 = await guest.nextMessage((m) => m.type === "PLAYBACK_UPDATED");
    if (p2.type !== "PLAYBACK_UPDATED") throw new Error("unexpected");
    expect(p2.requestId).toBe("req_pause_1");
    expect(p2.playback.isPlaying).toBe(false);
    expect(p2.playback.basePositionMs).toBe(32_500);
    expect(p2.stateVersion).toBe(p1.stateVersion + 1);

    // Seek while paused updates basePositionMs and increments stateVersion cleanly
    host.sendJson({ type: "SEEK", positionMs: 65_000, expectedStateVersion: p2.stateVersion, requestId: "req_seek_1" });
    const p3 = await guest.nextMessage((m) => m.type === "PLAYBACK_UPDATED");
    if (p3.type !== "PLAYBACK_UPDATED") throw new Error("unexpected");
    expect(p3.playback.isPlaying).toBe(false);
    expect(p3.playback.basePositionMs).toBe(65_000);

    // Resume starts from the seeked paused basePositionMs without losing anchor
    host.sendJson({ type: "PLAY", expectedStateVersion: p3.stateVersion, requestId: "req_resume_1" });
    const p4 = await guest.nextMessage((m) => m.type === "PLAYBACK_UPDATED");
    if (p4.type !== "PLAYBACK_UPDATED") throw new Error("unexpected");
    expect(p4.playback.isPlaying).toBe(true);
    expect(p4.playback.basePositionMs).toBe(65_000);
    expect((p4.seq ?? 0) > (p3.seq ?? 0)).toBe(true);
  });

  it("assigns future scheduledStartAtMs for multi-device PLAY/TRACK_CHANGED and keeps PING unicast isolated from broadcast seq", async () => {
    const created = await createRoomHttp("Sched Host", "sched_host_dev_1");
    const code = created.json.roomCode;
    const host = (await connectWs(code, created.json.wsTicket)).client!;
    await host.nextMessage((m) => m.type === "ROOM_SNAPSHOT");

    // Solo playback starts immediately (scheduledStartAtMs === 0)
    host.sendJson({
      type: "ADD_TO_QUEUE",
      tracks: [
        { id: "spotify:track:sched1", source: "spotify", title: "Track One", artist: "Artist", durationMs: 200_000 },
        { id: "spotify:track:sched2", source: "spotify", title: "Track Two", artist: "Artist", durationMs: 210_000 },
      ],
    });
    await host.nextMessage((m) => m.type === "QUEUE_UPDATED");

    host.sendJson({ type: "PLAY", positionMs: 0, requestId: "solo_play_1" });
    const soloPlay = await host.nextMessage((m) => m.type === "PLAYBACK_UPDATED");
    if (soloPlay.type !== "PLAYBACK_UPDATED") throw new Error("unexpected");
    expect(soloPlay.playback.scheduledStartAtMs).toBe(0);

    // Send several PINGs -> PONG must include serverReceiveTimeMs and must NOT advance broadcast seq
    const seqBeforePings = soloPlay.seq ?? 0;
    host.sendJson({ type: "PING", clientTimeMs: 123456 });
    const pong1 = await host.nextMessage((m) => m.type === "PONG");
    if (pong1.type !== "PONG") throw new Error("unexpected");
    expect(pong1.clientTimeMs).toBe(123456);
    expect(typeof pong1.serverReceiveTimeMs).toBe("number");
    expect(pong1.serverTimeMs).toBeGreaterThanOrEqual(pong1.serverReceiveTimeMs ?? 0);

    host.sendJson({ type: "PING", clientTimeMs: 123457 });
    await host.nextMessage((m) => m.type === "PONG");

    // Join second device -> PARTICIPANT_JOINED broadcast seq must increment contiguously by 1, not +3 from PONGs
    const guestJoin = await joinRoomHttp(code, "Sched Guest", "sched_guest_dev_1");
    const guest = (await connectWs(code, guestJoin.json.wsTicket)).client!;
    await guest.nextMessage((m) => m.type === "ROOM_SNAPSHOT");
    const joined = await host.nextMessage((m) => m.type === "PARTICIPANT_JOINED");
    expect(joined.seq).toBe(seqBeforePings + 1);

    // Multi-device PAUSE/PLAY -> expectedPlaybackStateVersion remains isolated from PARTICIPANT_JOINED,
    // and multi-device PLAY sets future scheduledStartAtMs.
    const pbVerBeforeJoin = soloPlay.playback.playbackStateVersion;
    host.sendJson({ type: "PAUSE", positionMs: 10_000, expectedPlaybackStateVersion: pbVerBeforeJoin, requestId: "sched_pause_1" });
    const paused = await host.nextMessage((m) => m.type === "PLAYBACK_UPDATED" && m.requestId === "sched_pause_1");
    await guest.nextMessage((m) => m.type === "PLAYBACK_UPDATED" && m.requestId === "sched_pause_1");
    if (paused.type !== "PLAYBACK_UPDATED") throw new Error("unexpected");
    expect(paused.playback.playbackStateVersion).toBe(pbVerBeforeJoin + 1);

    host.sendJson({
      type: "PLAY",
      positionMs: 10_000,
      expectedPlaybackStateVersion: paused.playback.playbackStateVersion,
      scheduledStartLeadMs: 350,
      requestId: "sched_play_2",
    });
    const multiPlay = await guest.nextMessage((m) => m.type === "PLAYBACK_UPDATED" && m.requestId === "sched_play_2");
    if (multiPlay.type !== "PLAYBACK_UPDATED") throw new Error("unexpected");
    expect(multiPlay.playback.scheduledStartAtMs).toBeGreaterThan(multiPlay.serverTimeMs);
    expect(multiPlay.playback.anchorServerTimeMs).toBe(multiPlay.playback.scheduledStartAtMs);
    await host.nextMessage((m) => m.type === "PLAYBACK_UPDATED" && m.requestId === "sched_play_2");

    // TRACK_CHANGED with 2 connected devices -> schedules coordinated transition ~1600ms in future
    host.sendJson({
      type: "TRACK_CHANGED",
      currentIndex: 1,
      expectedPlaybackStateVersion: multiPlay.playback.playbackStateVersion,
      requestId: "sched_next_1",
    });
    const nextChanged = await guest.nextMessage((m) => m.type === "TRACK_CHANGED" && m.requestId === "sched_next_1");
    if (nextChanged.type !== "TRACK_CHANGED") throw new Error("unexpected");
    expect(nextChanged.playback.scheduledStartAtMs).toBeGreaterThanOrEqual(nextChanged.serverTimeMs + 1400);
    expect(nextChanged.playback.anchorServerTimeMs).toBe(nextChanged.playback.scheduledStartAtMs);

    // SYNC_RESPONSE returns serverReceiveTimeMs without advancing room broadcast seq
    host.sendJson({ type: "SYNC_REQUEST", clientTimeMs: 555666, requestId: "sync_req_ntp_1" });
    const syncResp = await host.nextMessage((m) => m.type === "SYNC_RESPONSE" && m.requestId === "sync_req_ntp_1");
    if (syncResp.type !== "SYNC_RESPONSE") throw new Error("unexpected");
    expect(typeof syncResp.serverReceiveTimeMs).toBe("number");
    expect(syncResp.serverTimeMs).toBeGreaterThanOrEqual(syncResp.serverReceiveTimeMs ?? 0);
  });

  it("handles HOST_SYNC_BEACON -> PLAYBACK_ANCHOR_SYNC with host auth and isolated versions", async () => {
    const created = await createRoomHttp("Beacon Host", "beacon_host_dev_1");
    const code = created.json.roomCode;
    const host = (await connectWs(code, created.json.wsTicket)).client!;
    await host.nextMessage((m) => m.type === "ROOM_SNAPSHOT");

    const track = {
      id: "spotify:track:beacon1",
      source: "spotify" as const,
      title: "Anchor Track",
      artist: "Anchor Artist",
      durationMs: 240_000,
    };
    host.sendJson({ type: "ADD_TO_QUEUE", tracks: [track], expectedQueueVersion: 1, requestId: "beacon_add" });
    await host.nextMessage((m) => m.type === "QUEUE_UPDATED" && m.requestId === "beacon_add");

    host.sendJson({
      type: "PLAY",
      positionMs: 5_000,
      scheduledStartLeadMs: 0,
      requestId: "beacon_play",
    });
    const played = await host.nextMessage((m) => m.type === "PLAYBACK_UPDATED" && m.requestId === "beacon_play");
    if (played.type !== "PLAYBACK_UPDATED") throw new Error("unexpected");
    const pbVer = played.playback.playbackStateVersion ?? played.stateVersion;

    const guestJoin = await joinRoomHttp(code, "Beacon Guest", "beacon_guest_dev_1");
    const guest = (await connectWs(code, guestJoin.json.wsTicket)).client!;
    await guest.nextMessage((m) => m.type === "ROOM_SNAPSHOT");
    await host.nextMessage((m) => m.type === "PARTICIPANT_JOINED");

    // Non-host cannot publish sync anchors.
    guest.sendJson({
      type: "HOST_SYNC_BEACON",
      trackId: track.id,
      positionMs: 9_999,
      requestId: "beacon_guest_reject",
    });
    const guestErr = await guest.nextMessage((m) => m.type === "ERROR" && m.requestId === "beacon_guest_reject");
    if (guestErr.type !== "ERROR") throw new Error("unexpected");
    expect(guestErr.code).toBe("host_only");

    // Host publishes speaker anchor with measured one-way latency.
    host.sendJson({
      type: "HOST_SYNC_BEACON",
      trackId: track.id,
      positionMs: 12_345,
      oneWayLatencyMs: 25,
      expectedPlaybackStateVersion: pbVer,
      requestId: "beacon_host_ok",
    });
    const guestAnchor = await guest.nextMessage(
      (m) => m.type === "PLAYBACK_ANCHOR_SYNC" && m.requestId === "beacon_host_ok",
    );
    if (guestAnchor.type !== "PLAYBACK_ANCHOR_SYNC") throw new Error("unexpected");
    expect(guestAnchor.trackId).toBe(track.id);
    expect(guestAnchor.basePositionMs).toBe(12_345);
    expect(guestAnchor.anchorServerTimeMs).toBe(guestAnchor.serverTimeMs - 25);
    expect(guestAnchor.playbackStateVersion).toBe(pbVer);
    await host.nextMessage((m) => m.type === "PLAYBACK_ANCHOR_SYNC" && m.requestId === "beacon_host_ok");

    // Mismatched track beacons are harmlessly ignored without overwriting anchor or emitting an error.
    host.sendJson({
      type: "HOST_SYNC_BEACON",
      trackId: "spotify:track:stale_other",
      positionMs: 99_999,
      expectedPlaybackStateVersion: pbVer,
      requestId: "beacon_stale_ignored",
    });
    host.sendJson({ type: "SYNC_REQUEST", clientTimeMs: 777, requestId: "beacon_sync_verify" });
    const verified = await host.nextMessage(
      (m) => m.type === "SYNC_RESPONSE" && m.requestId === "beacon_sync_verify",
    );
    if (verified.type !== "SYNC_RESPONSE") throw new Error("unexpected");
    expect(verified.room.playback.basePositionMs).toBe(12_345);
    expect(verified.room.playback.playbackStateVersion).toBe(pbVer);

    // Manual Sync button from participant (`askHost: true`) nudges active Host to publish fresh anchor.
    guest.sendJson({
      type: "SYNC_REQUEST",
      clientTimeMs: 888,
      askHost: true,
      requestId: "manual_sync_ask_host",
    });
    const guestImmediateSync = await guest.nextMessage(
      (m) => m.type === "SYNC_RESPONSE" && m.requestId === "manual_sync_ask_host",
    );
    expect(guestImmediateSync.type).toBe("SYNC_RESPONSE");
    const hostAnchorReq = await host.nextMessage(
      (m) => m.type === "HOST_PUBLISH_ANCHOR_REQUEST" && m.requestId === "manual_sync_ask_host",
    );
    expect(hostAnchorReq.type).toBe("HOST_PUBLISH_ANCHOR_REQUEST");
  });

  it("auto-advances via Durable Object alarm and validated TRACK_ENDED_REPORT while ignoring premature participant skips", async () => {
    const created = await createRoomHttp("Auto Host", "auto_host_dev_1");
    const code = created.json.roomCode;
    const host = (await connectWs(code, created.json.wsTicket)).client!;
    await host.nextMessage((m) => m.type === "ROOM_SNAPSHOT");

    const guestJoin = await joinRoomHttp(code, "Auto Guest", "auto_guest_dev_1");
    const guest = (await connectWs(code, guestJoin.json.wsTicket)).client!;
    await guest.nextMessage((m) => m.type === "ROOM_SNAPSHOT");
    await host.nextMessage((m) => m.type === "PARTICIPANT_JOINED");

    const track1 = {
      id: "spotify:track:auto1",
      source: "spotify" as const,
      title: "Track One",
      artist: "Artist One",
      durationMs: 120_000,
    };
    const track2 = {
      id: "spotify:track:auto2",
      source: "spotify" as const,
      title: "Track Two",
      artist: "Artist Two",
      durationMs: 0,
    };
    const track3 = {
      id: "spotify:track:auto3",
      source: "spotify" as const,
      title: "Track Three",
      artist: "Artist Three",
      durationMs: 90_000,
    };
    host.sendJson({ type: "ADD_TO_QUEUE", tracks: [track1, track2, track3], expectedQueueVersion: 1, requestId: "auto_add" });
    await host.nextMessage((m) => m.type === "QUEUE_UPDATED" && m.requestId === "auto_add");
    await guest.nextMessage((m) => m.type === "QUEUE_UPDATED" && m.requestId === "auto_add");

    // Start playing track1 at 10s -> premature participant TRACK_ENDED_REPORT must be ignored.
    host.sendJson({ type: "PLAY", positionMs: 10_000, scheduledStartLeadMs: 0, requestId: "auto_play1" });
    await host.nextMessage((m) => m.type === "PLAYBACK_UPDATED" && m.requestId === "auto_play1");
    await guest.nextMessage((m) => m.type === "PLAYBACK_UPDATED" && m.requestId === "auto_play1");

    guest.sendJson({
      type: "TRACK_ENDED_REPORT",
      trackIndex: 0,
      trackId: track1.id,
      requestId: "premature_guest_end",
    });
    guest.sendJson({ type: "SYNC_REQUEST", clientTimeMs: 111, requestId: "verify_still_t1" });
    const stillT1 = await guest.nextMessage((m) => m.type === "SYNC_RESPONSE" && m.requestId === "verify_still_t1");
    if (stillT1.type !== "SYNC_RESPONSE") throw new Error("unexpected");
    expect(stillT1.room.currentIndex).toBe(0);

    // Simulate Durable Object track-end alarm firing -> automatically advances to track2 with reason "auto".
    const stub = workerEnv.JAM_ROOMS.get(workerEnv.JAM_ROOMS.idFromName(code));
    const ranAutoAdvance = await runDurableObjectAlarm(stub);
    expect(ranAutoAdvance).toBe(true);

    const autoChanged = await guest.nextMessage((m) => m.type === "TRACK_CHANGED");
    if (autoChanged.type !== "TRACK_CHANGED") throw new Error("unexpected");
    expect(autoChanged.currentIndex).toBe(1);
    expect(autoChanged.currentTrack?.id).toBe(track2.id);
    expect(autoChanged.reason).toBe("auto");
    expect(autoChanged.playback.isPlaying).toBe(true);
    await host.nextMessage((m) => m.type === "TRACK_CHANGED");

    // Unknown-duration track2 ended on participant -> TRACK_ENDED_REPORT advances cleanly to track3.
    guest.sendJson({
      type: "TRACK_ENDED_REPORT",
      trackIndex: 1,
      trackId: track2.id,
      requestId: "guest_t2_end",
    });
    const guestReportedChange = await guest.nextMessage((m) => m.type === "TRACK_CHANGED" && m.requestId === "guest_t2_end");
    if (guestReportedChange.type !== "TRACK_CHANGED") throw new Error("unexpected");
    expect(guestReportedChange.currentIndex).toBe(2);
    expect(guestReportedChange.currentTrack?.id).toBe(track3.id);
    expect(guestReportedChange.reason).toBe("auto");
    await host.nextMessage((m) => m.type === "TRACK_CHANGED" && m.requestId === "guest_t2_end");

    // End of last track (track3) via alarm pauses cleanly at durationMs instead of resetting to 0:00.
    const ranFinalEnd = await runDurableObjectAlarm(stub);
    expect(ranFinalEnd).toBe(true);
    const endedLast = await guest.nextMessage((m) => m.type === "PLAYBACK_UPDATED");
    if (endedLast.type !== "PLAYBACK_UPDATED") throw new Error("unexpected");
    expect(endedLast.playback.isPlaying).toBe(false);
    expect(endedLast.playback.basePositionMs).toBe(90_000);
    expect(endedLast.currentIndex).toBe(2);
  });

  it("coordinates PLAYBACK_READY barrier and broadcasts PLAYBACK_GO once all active listeners are buffered", async () => {
    const created = await createRoomHttp("DJ Barrier", "barrier_host_1");
    const code = created.json.roomCode;
    const joined = await joinRoomHttp(code, "Guest One", "barrier_guest_1");

    const host = (await connectWs(code, created.json.wsTicket)).client!;
    await host.nextMessage((m) => m.type === "ROOM_SNAPSHOT");
    const guest = (await connectWs(code, joined.json.wsTicket)).client!;
    await guest.nextMessage((m) => m.type === "ROOM_SNAPSHOT");
    await host.nextMessage((m) => m.type === "PARTICIPANT_JOINED");

    const track = {
      id: "spotify:track:barrier1",
      source: "spotify" as const,
      title: "Barrier Anthem",
      artist: "Sync Band",
      durationMs: 180_000,
    };
    host.sendJson({ type: "ADD_TO_QUEUE", tracks: [track], expectedQueueVersion: 1, requestId: "add_b1" });
    await guest.nextMessage((m) => m.type === "QUEUE_UPDATED" && m.requestId === "add_b1");
    await host.nextMessage((m) => m.type === "QUEUE_UPDATED" && m.requestId === "add_b1");

    host.sendJson({ type: "TRACK_CHANGED", currentIndex: 0, isPlaying: true, requestId: "track_b1" });
    const hostChanged = await host.nextMessage((m) => m.type === "TRACK_CHANGED" && m.requestId === "track_b1");
    const guestChanged = await guest.nextMessage((m) => m.type === "TRACK_CHANGED" && m.requestId === "track_b1");
    if (hostChanged.type !== "TRACK_CHANGED" || guestChanged.type !== "TRACK_CHANGED") throw new Error("unexpected");
    expect(hostChanged.playback.barrierActive).toBe(true);
    expect(hostChanged.playback.scheduledStartAtMs).toBeGreaterThanOrEqual(hostChanged.serverTimeMs + 4_000);
    const pbVer = hostChanged.playback.playbackStateVersion;

    // Guest ready alone must not release barrier before host finishes buffering.
    guest.sendJson({ type: "PLAYBACK_READY", trackId: track.id, playbackStateVersion: pbVer, positionMs: 0, rttMs: 18 });
    await new Promise((r) => setTimeout(r, 40));
    host.sendJson({ type: "PING", clientTimeMs: Date.now() });
    const pongBeforeHost = await host.nextMessage((m) => m.type === "PONG");
    expect(pongBeforeHost.type).toBe("PONG");

    // Once Host also reports ready, server immediately fires PLAYBACK_GO with tight synchronized lead.
    host.sendJson({ type: "PLAYBACK_READY", trackId: track.id, playbackStateVersion: pbVer, positionMs: 0, rttMs: 12 });
    const hostGo = await host.nextMessage((m) => m.type === "PLAYBACK_GO");
    const guestGo = await guest.nextMessage((m) => m.type === "PLAYBACK_GO");
    if (hostGo.type !== "PLAYBACK_GO" || guestGo.type !== "PLAYBACK_GO") throw new Error("unexpected");
    expect(hostGo.trackId).toBe(track.id);
    expect(hostGo.playbackStateVersion).toBe(pbVer);
    expect(hostGo.scheduledStartAtMs).toBe(guestGo.scheduledStartAtMs);
    expect(hostGo.scheduledStartAtMs - hostGo.serverTimeMs).toBeGreaterThanOrEqual(180);
    expect(hostGo.scheduledStartAtMs - hostGo.serverTimeMs).toBeLessThanOrEqual(540);
    expect(hostGo.readyParticipantIds.sort()).toEqual(
      [created.json.participantId, joined.json.participantId].sort(),
    );
  });

  it("HOST_SYNC_BEACON clears scheduledStartAtMs so track does not double-count or skip prematurely", async () => {
    const created = await createRoomHttp("Host", "host-beacon-no-skip");
    const code = created.json.roomCode;
    const joined = await joinRoomHttp(code, "Guest", "guest-beacon-no-skip");
    const host = (await connectWs(code, created.json.wsTicket)).client!;
    await host.nextMessage((m) => m.type === "ROOM_SNAPSHOT");
    const guest = (await connectWs(code, joined.json.wsTicket)).client!;
    await guest.nextMessage((m) => m.type === "ROOM_SNAPSHOT");
    await host.nextMessage((m) => m.type === "PARTICIPANT_JOINED");

    const tracks = [
      {
        id: "spotify:track:beacon1",
        source: "spotify" as const,
        title: "First Song",
        artist: "Artist A",
        durationMs: 12_000,
      },
      {
        id: "spotify:track:beacon2",
        source: "spotify" as const,
        title: "Second Song",
        artist: "Artist B",
        durationMs: 180_000,
      },
    ];
    host.sendJson({ type: "ADD_TO_QUEUE", tracks, expectedQueueVersion: 1, requestId: "add_beacon" });
    await host.nextMessage((m) => m.type === "QUEUE_UPDATED" && m.requestId === "add_beacon");
    await guest.nextMessage((m) => m.type === "QUEUE_UPDATED" && m.requestId === "add_beacon");

    host.sendJson({ type: "TRACK_CHANGED", currentIndex: 0, isPlaying: true, requestId: "tc_beacon" });
    const tc = await host.nextMessage((m) => m.type === "TRACK_CHANGED" && m.requestId === "tc_beacon");
    await guest.nextMessage((m) => m.type === "TRACK_CHANGED" && m.requestId === "tc_beacon");
    if (tc.type !== "TRACK_CHANGED") throw new Error("unexpected");
    const pbVer = tc.playback.playbackStateVersion;

    // Both signal ready so barrier releases with scheduledStartAtMs in the near future (~200-500ms).
    guest.sendJson({ type: "PLAYBACK_READY", trackId: tracks[0].id, playbackStateVersion: pbVer, positionMs: 0, rttMs: 12 });
    host.sendJson({ type: "PLAYBACK_READY", trackId: tracks[0].id, playbackStateVersion: pbVer, positionMs: 0, rttMs: 10 });
    const go = await host.nextMessage((m) => m.type === "PLAYBACK_GO");
    await guest.nextMessage((m) => m.type === "PLAYBACK_GO");
    if (go.type !== "PLAYBACK_GO") throw new Error("unexpected");
    const waitUntilStarted = Math.max(80, go.scheduledStartAtMs - Date.now() + 120);
    await new Promise((r) => setTimeout(r, waitUntilStarted));

    // Host emits a mid-song beacon after 6s of track time. If scheduled_start_at_ms were NOT cleared,
    // computeLivePosition would double-count and computeTrackEndDeadlineMs would fire the alarm immediately.
    host.sendJson({
      type: "HOST_SYNC_BEACON",
      trackId: tracks[0].id,
      positionMs: 6_000,
      expectedPlaybackStateVersion: pbVer,
      oneWayLatencyMs: 10,
      requestId: "beacon_6s",
    });
    const anchorSync = await host.nextMessage((m) => m.type === "PLAYBACK_ANCHOR_SYNC" && m.requestId === "beacon_6s");
    expect(anchorSync.type).toBe("PLAYBACK_ANCHOR_SYNC");

    await new Promise((r) => setTimeout(r, 120));
    host.sendJson({ type: "SYNC_REQUEST", clientTimeMs: Date.now(), askHost: false, requestId: "sync_after_beacon" });
    const syncResp = await host.nextMessage((m) => m.type === "SYNC_RESPONSE" && m.requestId === "sync_after_beacon");
    if (syncResp.type !== "SYNC_RESPONSE") throw new Error("unexpected");
    expect(syncResp.room.currentIndex).toBe(0);
    expect(syncResp.room.playback.scheduledStartAtMs).toBe(0);
    expect(syncResp.room.playback.basePositionMs).toBe(6_000);
    expect(syncResp.room.playback.isPlaying).toBe(true);
  });
});
