import { DurableObject } from "cloudflare:workers";
import type { Env } from "./env.ts";
import { JamLimiter } from "./jam/limiter.ts";
import { JamRoom } from "./jam/room.ts";
import { extractBearerToken, generateRoomCode } from "./jam/security.ts";
import {
  normalizeRoomCode,
  readBoundedJsonBody,
  validateCreateRoomBody,
  validateJoinRoomBody,
} from "./jam/validation.ts";
import { badge, type Counts, parsePing, type Platform, RateLimiter, Tracker } from "./tracker.ts";

export type { Env };
export { JamLimiter, JamRoom };

const SWEEP_MS = 15_000;
const MAX_BODY_BYTES = 4096;

function number(value: string | undefined, fallback: number): number {
  const parsed = Number.parseInt(value ?? "", 10);
  return Number.isFinite(parsed) && parsed >= 0 ? parsed : fallback;
}

function intervalSec(env: Env): number {
  return number(env.PRESENCE_INTERVAL_SEC, 300);
}

const PLATFORM_CODES: Record<Platform, number> = { android: 1, pc: 2, browser: 3 };
const CODE_PLATFORMS: Record<number, Platform> = { 1: "android", 2: "pc", 3: "browser" };

/**
 * The live count, in one object so every ping lands in the same table. Installs are held in
 * memory and mirrored to the object's own SQLite storage, so an evicted or restarted object
 * picks up where it left off instead of starting again from zero.
 */
export class LiveCounter extends DurableObject<Env> {
  private readonly tracker: Tracker;
  private readonly limiter: RateLimiter;
  private sweptAt = 0;

  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
    const windowMs = (intervalSec(env) + number(env.PRESENCE_GRACE_SEC, 90)) * 1000;
    this.tracker = new Tracker(windowMs, number(env.PRESENCE_MAX_ENTRIES, 200_000));
    this.limiter = new RateLimiter(60_000, number(env.PRESENCE_PINGS_PER_MINUTE, 20), number(env.PRESENCE_RATE_LIMIT_MAX_IPS, 100_000));
    ctx.blockConcurrencyWhile(async () => {
      const sql = this.ctx.storage.sql;
      sql.exec("CREATE TABLE IF NOT EXISTS installs (id TEXT PRIMARY KEY, platform INTEGER NOT NULL, last INTEGER NOT NULL)");
      for (const row of sql.exec<{ id: string; platform: number; last: number }>("SELECT id, platform, last FROM installs")) {
        const platform = CODE_PLATFORMS[row.platform];
        if (platform) this.tracker.ping(row.id, platform, row.last);
      }
      this.sweep(Date.now(), true);
    });
  }

  /** Records one ping. Returns false when the address has sent too many this minute. */
  async ping(key: string, platform: Platform, open: boolean, ip: string): Promise<boolean> {
    const now = Date.now();
    if (!this.limiter.allow(ip, now)) return false;
    const sql = this.ctx.storage.sql;
    if (open) {
      if (this.tracker.ping(key, platform, now)) {
        sql.exec(
          "INSERT INTO installs (id, platform, last) VALUES (?, ?, ?) ON CONFLICT(id) DO UPDATE SET platform = excluded.platform, last = excluded.last",
          key, PLATFORM_CODES[platform], now,
        );
      }
    } else if (this.tracker.close(key)) {
      sql.exec("DELETE FROM installs WHERE id = ?", key);
      // A close is meant to show at once: recount now rather than at the next pass.
      this.sweep(now, true);
    }
    this.sweep(now, false);
    return true;
  }

  async counts(): Promise<Counts> {
    this.sweep(Date.now(), false);
    return this.tracker.current();
  }

  private sweep(now: number, force: boolean) {
    if (!force && now - this.sweptAt < SWEEP_MS) return;
    this.sweptAt = now;
    const dropped = this.tracker.sweep(now);
    for (const key of dropped) this.ctx.storage.sql.exec("DELETE FROM installs WHERE id = ?", key);
  }
}

function json(data: unknown, status = 200, cache = "no-store"): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": cache,
      "Access-Control-Allow-Origin": "*",
      "X-Content-Type-Options": "nosniff",
    },
  });
}

function error(status: number, code: string, message: string): Response {
  return json({ error: code, message }, status);
}

/** The caller's address. Behind the Vercel forward, the first hop it records is the app's. */
export function clientIp(request: Request): string {
  // Cloudflare overwrites this platform header. Caller-controlled forwarding headers are ignored.
  return request.headers.get("cf-connecting-ip") ?? "unknown";
}

export async function hashId(id: string, env: Env): Promise<string> {
  if (!env.HASH_SECRET || env.HASH_SECRET.length < 32) throw new Error("Presence HASH_SECRET is missing or too short");
  const data = new TextEncoder().encode(id);
  const digest = await crypto.subtle.sign(
    "HMAC",
    await crypto.subtle.importKey("raw", new TextEncoder().encode(env.HASH_SECRET), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]),
    data,
  );
  return [...new Uint8Array(digest)].map((byte) => byte.toString(16).padStart(2, "0")).join("");
}

function counter(env: Env): DurableObjectStub<LiveCounter> {
  return env.LIVE.get(env.LIVE.idFromName("live"));
}

async function handlePresence(request: Request, env: Env): Promise<Response> {
  const raw = await request.text();
  if (raw.length > MAX_BODY_BYTES) return error(413, "payload_too_large", "The body is too large.");
  let value: unknown;
  try { value = JSON.parse(raw); } catch { return error(400, "invalid_json", "The body is not JSON."); }
  const ping = parsePing(value);
  if ("error" in ping) {
    const messages: Record<string, string> = {
      invalid_payload: "The body must be an object.",
      invalid_id: "id must be a UUID.",
      invalid_platform: "platform must be android, pc or browser.",
      invalid_open: "open must be true or false.",
    };
    return error(422, ping.error, messages[ping.error] ?? "Invalid ping.");
  }
  // The apps send no Origin; only a web player does, and only from a named origin. Refusing every
  // other browser stops any page from having its visitors post made-up installs.
  const origin = request.headers.get("origin");
  const allowed = (env.ALLOWED_ORIGINS ?? "").split(",").map((entry) => entry.trim()).filter(Boolean);
  if ((ping.platform === "browser") !== (origin !== null) || (origin !== null && !allowed.includes(origin))) {
    return error(403, "origin_not_allowed", "Presence is only accepted from the apps and the web player.");
  }
  if (!env.HASH_SECRET || env.HASH_SECRET.length < 32) {
    return error(503, "presence_unavailable", "Presence is unavailable because privacy protection is not configured.");
  }
  const accepted = await counter(env).ping(await hashId(ping.id, env), ping.platform, ping.open, clientIp(request));
  if (!accepted) return error(429, "rate_limited", "Too many presence pings from this address.");
  return json({ intervalSec: intervalSec(env) });
}

function legacyPresenceEnabled(env: Env): boolean {
  return env.ENABLE_LEGACY_PRESENCE === "true";
}

function parsePositiveInt(raw: string | undefined, fallback: number): number {
  const n = Number.parseInt(raw ?? "", 10);
  return Number.isFinite(n) && n > 0 ? n : fallback;
}

function buildWsUrl(request: Request, roomCode: string): string {
  const url = new URL(request.url);
  const scheme = url.protocol === "https:" ? "wss:" : "ws:";
  return `${scheme}//${url.host}/api/jam/rooms/${roomCode}/ws`;
}

function jamRoomStub(env: Env, roomCode: string): DurableObjectStub<JamRoom> {
  return env.JAM_ROOMS.get(env.JAM_ROOMS.idFromName(roomCode));
}

function jamLimiterStub(env: Env, ip: string): DurableObjectStub<JamLimiter> {
  return env.JAM_LIMITER.get(env.JAM_LIMITER.idFromName(`ip:${ip}`));
}

async function handleCreateJamRoom(request: Request, env: Env): Promise<Response> {
  const parsedBody = await readBoundedJsonBody(request);
  if (!parsedBody.ok) {
    return error(parsedBody.status ?? 400, parsedBody.code, parsedBody.message);
  }
  const validated = validateCreateRoomBody(
    parsedBody.value,
    parsePositiveInt(env.JAM_MAX_PARTICIPANTS, 10),
  );
  if (!validated.ok) {
    return error(validated.status ?? 400, validated.code, validated.message);
  }

  const ip = clientIp(request);
  const allowed = await jamLimiterStub(env, ip).consumeCreate(ip);
  if (!allowed) {
    return error(429, "rate_limited", "Too many room creation requests from this address.");
  }

  for (let attempt = 0; attempt < 5; attempt++) {
    const roomCode = generateRoomCode();
    try {
      const res = await jamRoomStub(env, roomCode).createRoom({
        roomCode,
        deviceId: validated.value.deviceId,
        displayName: validated.value.displayName,
        maxParticipants: validated.value.maxParticipants,
      });
      if (!res.ok) {
        if (res.code === "room_exists") continue;
        return error(res.status, res.code, res.message);
      }
      return json(
        {
          ...res.data,
          wsUrl: buildWsUrl(request, roomCode),
        },
        201,
      );
    } catch (err) {
      const msg = err instanceof Error && err.message.includes("JAM_TOKEN_SECRET")
        ? "Server token signing secret is not configured."
        : "Unable to create Jam room.";
      return error(500, "server_error", msg);
    }
  }
  return error(503, "room_allocation_failed", "Unable to allocate a unique room code. Please retry.");
}

async function handleJoinJamRoom(request: Request, env: Env, rawCode: string): Promise<Response> {
  const roomCode = normalizeRoomCode(rawCode);
  if (!roomCode) {
    return error(400, "invalid_message", "Invalid room code format.");
  }

  const parsedBody = await readBoundedJsonBody(request);
  if (!parsedBody.ok) {
    return error(parsedBody.status ?? 400, parsedBody.code, parsedBody.message);
  }
  const validated = validateJoinRoomBody(parsedBody.value);
  if (!validated.ok) {
    return error(validated.status ?? 400, validated.code, validated.message);
  }

  const ip = clientIp(request);
  const allowed = await jamLimiterStub(env, ip).consumeJoin(ip);
  if (!allowed) {
    return error(429, "rate_limited", "Too many room join requests from this address.");
  }

  try {
    const bearerToken = extractBearerToken(request.headers.get("authorization")) ?? undefined;
    const res = await jamRoomStub(env, roomCode).joinRoom({
      roomCode,
      deviceId: validated.value.deviceId,
      displayName: validated.value.displayName,
      bearerToken,
    });
    if (!res.ok) {
      return error(res.status, res.code, res.message);
    }
    return json({
      ...res.data,
      wsUrl: buildWsUrl(request, roomCode),
    });
  } catch (err) {
    const msg = err instanceof Error && err.message.includes("JAM_TOKEN_SECRET")
      ? "Server token signing secret is not configured."
      : "Unable to join Jam room.";
    return error(500, "server_error", msg);
  }
}

async function handleGetJamRoom(request: Request, env: Env, rawCode: string): Promise<Response> {
  const roomCode = normalizeRoomCode(rawCode);
  if (!roomCode) {
    return error(400, "invalid_message", "Invalid room code format.");
  }
  const bearer = extractBearerToken(request.headers.get("authorization"));
  if (!bearer) {
    return error(401, "unauthorized", "Authorization Bearer participant token required.");
  }
  try {
    const res = await jamRoomStub(env, roomCode).getRoomSnapshot(roomCode, bearer);
    if (!res.ok) return error(res.status, res.code, res.message);
    return json(res.data);
  } catch {
    return error(500, "server_error", "Unable to inspect Jam room.");
  }
}

async function handleIssueWsTicket(request: Request, env: Env, rawCode: string): Promise<Response> {
  const roomCode = normalizeRoomCode(rawCode);
  if (!roomCode) {
    return error(400, "invalid_message", "Invalid room code format.");
  }
  const bearer = extractBearerToken(request.headers.get("authorization"));
  if (!bearer) {
    return error(401, "unauthorized", "Authorization Bearer participant token required.");
  }
  try {
    const res = await jamRoomStub(env, roomCode).issueWsTicketForParticipant(roomCode, bearer);
    if (!res.ok) return error(res.status, res.code, res.message);
    return json({
      roomCode,
      ...res.data,
      wsUrl: buildWsUrl(request, roomCode),
    });
  } catch {
    return error(500, "server_error", "Unable to issue WebSocket ticket.");
  }
}

async function handleLeaveJamRoom(request: Request, env: Env, rawCode: string): Promise<Response> {
  const roomCode = normalizeRoomCode(rawCode);
  if (!roomCode) {
    return error(400, "invalid_message", "Invalid room code format.");
  }
  const bearer = extractBearerToken(request.headers.get("authorization"));
  if (!bearer) {
    return error(401, "unauthorized", "Authorization Bearer participant token required.");
  }
  try {
    const res = await jamRoomStub(env, roomCode).leaveRoomHttp(roomCode, bearer);
    if (!res.ok) return error(res.status, res.code, res.message);
    return json(res.data);
  } catch {
    return error(500, "server_error", "Unable to leave Jam room.");
  }
}

async function handleJamWebSocket(request: Request, env: Env, rawCode: string): Promise<Response> {
  const roomCode = normalizeRoomCode(rawCode);
  if (!roomCode) {
    return error(400, "invalid_message", "Invalid room code format.");
  }
  const upgrade = request.headers.get("upgrade");
  if (!upgrade || upgrade.toLowerCase() !== "websocket") {
    return error(426, "upgrade_required", "Expected Upgrade: websocket.");
  }
  const normalizedUrl = new URL(request.url);
  normalizedUrl.pathname = `/api/jam/rooms/${roomCode}/ws`;
  const forwarded = new Request(normalizedUrl.toString(), request);
  try {
    return await jamRoomStub(env, roomCode).fetch(forwarded);
  } catch {
    return error(500, "server_error", "WebSocket upgrade failed.");
  }
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const { pathname } = new URL(request.url);
    const cleanPath = pathname.replace(/\/+$/, "") || "/";
    // HEAD is answered as GET; the runtime drops the body.
    const method = request.method === "HEAD" ? "GET" : request.method;

    if (method === "OPTIONS" && cleanPath.startsWith("/api/jam")) {
      return new Response(null, {
        status: 204,
        headers: {
          "Access-Control-Allow-Origin": "*",
          "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
          "Access-Control-Allow-Headers": "Content-Type, Authorization, X-Lyra-Ticket",
          "Cache-Control": "no-store",
        },
      });
    }

    if (cleanPath === "/" && method === "GET") {
      return json({
        name: "LYRA API",
        jam: [
          "POST /api/jam/rooms",
          "POST /api/jam/rooms/:code/join",
          "GET /api/jam/rooms/:code",
          "POST /api/jam/rooms/:code/ws-ticket",
          "POST /api/jam/rooms/:code/leave",
          "GET /api/jam/rooms/:code/ws",
        ],
        legacyPresenceEnabled: legacyPresenceEnabled(env),
      });
    }

    if (cleanPath === "/healthz" && method === "GET") {
      return json({
        ok: true,
        service: "lyra-api",
        jamEnabled: true,
        legacyPresenceEnabled: legacyPresenceEnabled(env),
      });
    }

    if (cleanPath === "/api/jam/rooms" && method === "POST") {
      return handleCreateJamRoom(request, env);
    }

    const jamMatch = cleanPath.match(/^\/api\/jam\/rooms\/([^/]+)(?:\/(join|ws-ticket|leave|ws))?$/);
    if (jamMatch) {
      const rawCode = decodeURIComponent(jamMatch[1]);
      const action = jamMatch[2];
      if (!action && method === "GET") {
        return handleGetJamRoom(request, env, rawCode);
      }
      if (action === "join" && method === "POST") {
        return handleJoinJamRoom(request, env, rawCode);
      }
      if (action === "ws-ticket" && method === "POST") {
        return handleIssueWsTicket(request, env, rawCode);
      }
      if (action === "leave" && method === "POST") {
        return handleLeaveJamRoom(request, env, rawCode);
      }
      if (action === "ws" && method === "GET") {
        return handleJamWebSocket(request, env, rawCode);
      }
    }

    const route = `${method} ${cleanPath}`;
    switch (route) {
      case "POST /api/presence":
        if (!legacyPresenceEnabled(env)) {
          return error(410, "legacy_presence_disabled", "Legacy presence telemetry is disabled.");
        }
        return handlePresence(request, env);
      case "GET /api/stats":
      case "GET /api/stats/live":
        if (!legacyPresenceEnabled(env)) {
          return error(410, "legacy_presence_disabled", "Legacy live stats are disabled.");
        }
        return json(await counter(env).counts(), 200, "public, max-age=15");
      case "GET /api/stats/live/badge.svg":
        if (!legacyPresenceEnabled(env)) {
          return error(410, "legacy_presence_disabled", "Legacy live stats are disabled.");
        }
        return new Response(badge((await counter(env).counts()).online), {
          headers: {
            "Content-Type": "image/svg+xml; charset=utf-8",
            "Cache-Control": "no-cache, no-store, must-revalidate, max-age=0",
            "Access-Control-Allow-Origin": "*",
            "X-Content-Type-Options": "nosniff",
          },
        });
      case "OPTIONS /api/presence":
        if (!legacyPresenceEnabled(env)) {
          return error(410, "legacy_presence_disabled", "Legacy presence telemetry is disabled.");
        }
        return new Response(null, {
          status: 204,
          headers: {
            "Access-Control-Allow-Origin": request.headers.get("origin") ?? "*",
            "Access-Control-Allow-Methods": "POST",
            "Access-Control-Allow-Headers": "Content-Type",
          },
        });
      default:
        return error(404, "not_found", "No such endpoint.");
    }
  },
} satisfies ExportedHandler<Env>;
