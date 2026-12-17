import { type ParticipantRole, ROOM_CODE_ALPHABET, ROOM_CODE_LENGTH } from "./types.ts";

export interface ParticipantTokenClaims {
  v: 1;
  typ: "participant";
  rid: string;
  pid: string;
  did: string;
  role: ParticipantRole;
  iat: number;
  exp: number;
}

export interface WsTicketClaims {
  v: 1;
  typ: "ws_ticket";
  rid: string;
  pid: string;
  did: string;
  jti: string;
  iat: number;
  exp: number;
}

export type TokenVerificationResult<T> =
  | { ok: true; claims: T }
  | { ok: false; reason: "invalid_token" | "token_expired" };

let ephemeralDevSecret: string | null = null;

/**
 * Resolves the HMAC signing secret from environment bindings.
 * Production deployments must provision `JAM_TOKEN_SECRET` via `wrangler secret put`.
 * Never uses a hardcoded constant fallback secret.
 */
export function resolveTokenSecret(env: {
  JAM_TOKEN_SECRET?: string;
  ALLOW_EPHEMERAL_DEV_SECRET?: string;
}): string {
  const configured = env.JAM_TOKEN_SECRET?.trim();
  if (configured && configured.length >= 32) {
    return configured;
  }
  if (env.ALLOW_EPHEMERAL_DEV_SECRET === "true") {
    if (!ephemeralDevSecret) {
      const bytes = new Uint8Array(32);
      crypto.getRandomValues(bytes);
      ephemeralDevSecret = Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
    }
    return ephemeralDevSecret;
  }
  throw new Error("JAM_TOKEN_SECRET is not configured (minimum 32 characters required).");
}

export function generateRoomCode(): string {
  const alphabetLen = ROOM_CODE_ALPHABET.length; // 32 (power of 2 -> modulo-unbiased)
  const random = new Uint8Array(ROOM_CODE_LENGTH);
  crypto.getRandomValues(random);
  let out = "";
  for (let i = 0; i < ROOM_CODE_LENGTH; i++) {
    out += ROOM_CODE_ALPHABET[random[i] % alphabetLen];
  }
  return out;
}

export function generateSecureId(bytesLen = 16): string {
  const bytes = new Uint8Array(bytesLen);
  crypto.getRandomValues(bytes);
  return base64UrlEncode(bytes);
}

function base64UrlEncode(bytes: Uint8Array): string {
  let binary = "";
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function base64UrlDecode(text: string): Uint8Array<ArrayBuffer> | null {
  if (!/^[A-Za-z0-9_-]+$/.test(text)) return null;
  const padded = text + "=".repeat((4 - (text.length % 4)) % 4);
  const base64 = padded.replace(/-/g, "+").replace(/_/g, "/");
  try {
    const binary = atob(base64);
    const bytes = new Uint8Array(new ArrayBuffer(binary.length));
    for (let i = 0; i < binary.length; i++) {
      bytes[i] = binary.charCodeAt(i);
    }
    return bytes;
  } catch {
    return null;
  }
}

async function importHmacKey(secret: string): Promise<CryptoKey> {
  return crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign", "verify"],
  );
}

async function signPayload(payload: object, secret: string): Promise<string> {
  const encoded = base64UrlEncode(new TextEncoder().encode(JSON.stringify(payload)));
  const key = await importHmacKey(secret);
  const sigBuffer = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(encoded));
  const signature = base64UrlEncode(new Uint8Array(sigBuffer));
  return `${encoded}.${signature}`;
}

async function verifySignedPayload(token: string, secret: string): Promise<Record<string, unknown> | null> {
  if (typeof token !== "string" || token.length < 16 || token.length > 2048) return null;
  const dotIndex = token.indexOf(".");
  if (dotIndex <= 0 || dotIndex !== token.lastIndexOf(".")) return null;
  const bodyB64 = token.slice(0, dotIndex);
  const sigB64 = token.slice(dotIndex + 1);
  const sigBytes = base64UrlDecode(sigB64);
  if (!sigBytes) return null;
  const key = await importHmacKey(secret);
  const valid = await crypto.subtle.verify("HMAC", key, sigBytes, new TextEncoder().encode(bodyB64));
  if (!valid) return null;
  const bodyBytes = base64UrlDecode(bodyB64);
  if (!bodyBytes) return null;
  try {
    const parsed = JSON.parse(new TextDecoder().decode(bodyBytes));
    return parsed && typeof parsed === "object" && !Array.isArray(parsed)
      ? (parsed as Record<string, unknown>)
      : null;
  } catch {
    return null;
  }
}

export async function issueParticipantToken(
  params: { roomCode: string; participantId: string; deviceId: string; role: ParticipantRole; ttlSec: number; nowMs?: number },
  secret: string,
): Promise<{ token: string; expiresAtMs: number }> {
  const nowSec = Math.floor((params.nowMs ?? Date.now()) / 1000);
  const exp = nowSec + Math.max(60, params.ttlSec);
  const claims: ParticipantTokenClaims = {
    v: 1,
    typ: "participant",
    rid: params.roomCode,
    pid: params.participantId,
    did: params.deviceId,
    role: params.role,
    iat: nowSec,
    exp,
  };
  return {
    token: await signPayload(claims, secret),
    expiresAtMs: exp * 1000,
  };
}

export async function verifyParticipantToken(
  token: string,
  expectedRoomCode: string,
  secret: string,
  nowMs = Date.now(),
): Promise<TokenVerificationResult<ParticipantTokenClaims>> {
  const parsed = await verifySignedPayload(token, secret);
  if (!parsed) return { ok: false, reason: "invalid_token" };
  if (
    parsed.v !== 1 ||
    parsed.typ !== "participant" ||
    parsed.rid !== expectedRoomCode ||
    typeof parsed.pid !== "string" ||
    typeof parsed.did !== "string" ||
    (parsed.role !== "host" && parsed.role !== "cohost" && parsed.role !== "participant") ||
    typeof parsed.iat !== "number" ||
    typeof parsed.exp !== "number"
  ) {
    return { ok: false, reason: "invalid_token" };
  }
  const nowSec = Math.floor(nowMs / 1000);
  if (nowSec >= parsed.exp) {
    return { ok: false, reason: "token_expired" };
  }
  return {
    ok: true,
    claims: {
      v: 1,
      typ: "participant",
      rid: parsed.rid,
      pid: parsed.pid,
      did: parsed.did,
      role: parsed.role,
      iat: parsed.iat,
      exp: parsed.exp,
    },
  };
}

export async function issueWsTicket(
  params: { roomCode: string; participantId: string; deviceId: string; ttlSec: number; nowMs?: number },
  secret: string,
): Promise<{ ticket: string; expiresAtMs: number }> {
  const nowSec = Math.floor((params.nowMs ?? Date.now()) / 1000);
  const exp = nowSec + Math.max(10, Math.min(300, params.ttlSec));
  const claims: WsTicketClaims = {
    v: 1,
    typ: "ws_ticket",
    rid: params.roomCode,
    pid: params.participantId,
    did: params.deviceId,
    jti: generateSecureId(12),
    iat: nowSec,
    exp,
  };
  return {
    ticket: await signPayload(claims, secret),
    expiresAtMs: exp * 1000,
  };
}

export async function verifyWsTicket(
  ticket: string,
  expectedRoomCode: string,
  secret: string,
  nowMs = Date.now(),
): Promise<TokenVerificationResult<WsTicketClaims>> {
  const parsed = await verifySignedPayload(ticket, secret);
  if (!parsed) return { ok: false, reason: "invalid_token" };
  if (
    parsed.v !== 1 ||
    parsed.typ !== "ws_ticket" ||
    parsed.rid !== expectedRoomCode ||
    typeof parsed.pid !== "string" ||
    typeof parsed.did !== "string" ||
    typeof parsed.jti !== "string" ||
    typeof parsed.iat !== "number" ||
    typeof parsed.exp !== "number"
  ) {
    return { ok: false, reason: "invalid_token" };
  }
  const nowSec = Math.floor(nowMs / 1000);
  if (nowSec >= parsed.exp) {
    return { ok: false, reason: "token_expired" };
  }
  return {
    ok: true,
    claims: {
      v: 1,
      typ: "ws_ticket",
      rid: parsed.rid,
      pid: parsed.pid,
      did: parsed.did,
      jti: parsed.jti,
      iat: parsed.iat,
      exp: parsed.exp,
    },
  };
}

export function extractBearerToken(headerValue: string | null): string | null {
  if (!headerValue) return null;
  const match = /^Bearer\s+([A-Za-z0-9._-]+)$/i.exec(headerValue.trim());
  return match ? match[1] : null;
}

/** Masks secrets before diagnostic logging. */
export function redactSecret(value: string | null | undefined): string {
  if (!value) return "<none>";
  if (value.length <= 8) return "***";
  return `${value.slice(0, 4)}...${value.slice(-4)}`;
}
