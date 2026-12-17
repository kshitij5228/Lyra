import {
  type C2SMessage,
  type JamErrorCode,
  type JamTrack,
  MAX_ADD_TRACKS_BATCH,
  MAX_HTTP_BODY_BYTES,
  MAX_WS_MESSAGE_BYTES,
  ROOM_CODE_ALPHABET,
  ROOM_CODE_LENGTH,
  type TrackSource,
} from "./types.ts";

export const MIN_DEVICE_ID_LENGTH = 8;
export const MAX_DEVICE_ID_LENGTH = 128;
export const MAX_DISPLAY_NAME_LENGTH = 40;
export const MAX_TRACK_ID_LENGTH = 256;
export const MAX_TRACK_TEXT_LENGTH = 200;
export const MAX_URL_LENGTH = 1024;
export const MAX_TRACK_DURATION_MS = 24 * 60 * 60 * 1000;

const VALID_TRACK_SOURCES = new Set<TrackSource>(["spotify", "youtube_music", "local", "addon"]);
const ROOM_CODE_REGEX = new RegExp(`^[${ROOM_CODE_ALPHABET}]{${ROOM_CODE_LENGTH}}$`);
const DEVICE_ID_REGEX = /^[A-Za-z0-9._:-]{8,128}$/;
const ITEM_ID_REGEX = /^[A-Za-z0-9_-]{4,128}$/;
const REQUEST_ID_REGEX = /^[A-Za-z0-9._:-]{4,64}$/;

const FORBIDDEN_BODY_KEYS = new Set([
  "role",
  "hostid",
  "host_id",
  "cookie",
  "cookies",
  "authorization",
  "accesstoken",
  "access_token",
  "refreshtoken",
  "refresh_token",
  "sp_dc",
  "streamurl",
  "stream_url",
  "audiourl",
  "audio_url",
  "cdnurl",
  "cdn_url",
  "credentials",
  "password",
  "secret",
  "token",
]);

const FORBIDDEN_STREAM_PATTERNS = [
  /googlevideo\.com/i,
  /videoplayback/i,
  /audio[-a-z0-9]*\.scdn\.co/i,
  /scdn\.co\/audio/i,
  /\.m3u8(\?|$)/i,
  /\.mpd(\?|$)/i,
  /[?&](sig|lsig|signature|access_token|refresh_token|sp_dc)=/i,
];

export type ValidationResult<T> =
  | { ok: true; value: T }
  | { ok: false; code: JamErrorCode; message: string; status?: number };

export interface CreateRoomInput {
  deviceId: string;
  displayName: string;
  maxParticipants?: number;
}

export interface JoinRoomInput {
  deviceId: string;
  displayName: string;
}

export function normalizeRoomCode(raw: string): string | null {
  const normalized = raw.trim().toUpperCase();
  return ROOM_CODE_REGEX.test(normalized) ? normalized : null;
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function stripControlChars(input: string): string {
  let out = "";
  for (let i = 0; i < input.length; i++) {
    const code = input.charCodeAt(i);
    if (code >= 0x20 && code !== 0x7f) {
      out += input[i];
    }
  }
  return out;
}

function scanForbiddenFields(value: unknown, depth = 0): string | null {
  if (depth > 6 || value === null || value === undefined) return null;
  if (Array.isArray(value)) {
    for (const item of value) {
      const hit = scanForbiddenFields(item, depth + 1);
      if (hit) return hit;
    }
    return null;
  }
  if (isPlainObject(value)) {
    for (const [key, nested] of Object.entries(value)) {
      if (FORBIDDEN_BODY_KEYS.has(key.toLowerCase())) {
        return key;
      }
      const hit = scanForbiddenFields(nested, depth + 1);
      if (hit) return hit;
    }
    return null;
  }
  if (typeof value === "string") {
    for (const pattern of FORBIDDEN_STREAM_PATTERNS) {
      if (pattern.test(value)) {
        return "forbidden_stream_or_credential_value";
      }
    }
  }
  return null;
}

export function sanitizeDisplayName(raw: unknown): ValidationResult<string> {
  if (typeof raw !== "string") {
    return { ok: false, code: "invalid_message", message: "displayName must be a string.", status: 400 };
  }
  const cleaned = stripControlChars(raw).replace(/\s+/g, " ").trim();
  if (cleaned.length === 0) {
    return { ok: false, code: "invalid_message", message: "displayName must not be empty.", status: 400 };
  }
  if (cleaned.length > MAX_DISPLAY_NAME_LENGTH) {
    return {
      ok: false,
      code: "invalid_message",
      message: `displayName exceeds ${MAX_DISPLAY_NAME_LENGTH} characters.`,
      status: 400,
    };
  }
  return { ok: true, value: cleaned };
}

export function validateDeviceId(raw: unknown): ValidationResult<string> {
  if (typeof raw !== "string") {
    return { ok: false, code: "invalid_message", message: "deviceId must be a string.", status: 400 };
  }
  const trimmed = raw.trim();
  if (!DEVICE_ID_REGEX.test(trimmed)) {
    return {
      ok: false,
      code: "invalid_message",
      message: `deviceId must match [A-Za-z0-9._:-] and be ${MIN_DEVICE_ID_LENGTH}-${MAX_DEVICE_ID_LENGTH} characters.`,
      status: 400,
    };
  }
  return { ok: true, value: trimmed };
}

function validateNonNegativeInt(raw: unknown, field: string, max: number): ValidationResult<number> {
  if (typeof raw !== "number" || !Number.isFinite(raw) || !Number.isInteger(raw) || raw < 0 || raw > max) {
    return {
      ok: false,
      code: "invalid_message",
      message: `${field} must be an integer between 0 and ${max}.`,
      status: 400,
    };
  }
  return { ok: true, value: raw };
}

function validatePositionMs(raw: unknown, field: string): ValidationResult<number> {
  if (typeof raw !== "number" || !Number.isFinite(raw) || raw < 0 || raw > MAX_TRACK_DURATION_MS) {
    return {
      ok: false,
      code: "invalid_message",
      message: `${field} must be a finite number between 0 and ${MAX_TRACK_DURATION_MS}.`,
      status: 400,
    };
  }
  return { ok: true, value: Math.round(raw) };
}

function validateExpectedVersion(raw: unknown, field: string): ValidationResult<number | undefined> {
  if (raw === undefined) return { ok: true, value: undefined };
  return validateNonNegativeInt(raw, field, Number.MAX_SAFE_INTEGER);
}

function validateOptionalRequestId(raw: unknown): ValidationResult<string | undefined> {
  if (raw === undefined) return { ok: true, value: undefined };
  if (typeof raw !== "string" || !REQUEST_ID_REGEX.test(raw.trim())) {
    return { ok: false, code: "invalid_message", message: "requestId must be 4-64 safe characters." };
  }
  return { ok: true, value: raw.trim() };
}

function validateTrackId(raw: unknown, field: string): ValidationResult<string> {
  if (typeof raw !== "string") {
    return { ok: false, code: "invalid_message", message: `${field} must be a string.` };
  }
  const clean = stripControlChars(raw).trim();
  if (clean.length === 0 || clean.length > MAX_TRACK_ID_LENGTH) {
    return { ok: false, code: "invalid_message", message: `${field} must be 1-${MAX_TRACK_ID_LENGTH} characters.` };
  }
  return { ok: true, value: clean };
}

export function validateTrack(raw: unknown): ValidationResult<JamTrack> {
  if (!isPlainObject(raw)) {
    return { ok: false, code: "invalid_track", message: "Track must be an object." };
  }
  const forbidden = scanForbiddenFields(raw);
  if (forbidden) {
    return { ok: false, code: "forbidden", message: `Forbidden field or URL detected (${forbidden}).` };
  }

  if (typeof raw.id !== "string") {
    return { ok: false, code: "invalid_track", message: "track.id must be a string." };
  }
  const id = stripControlChars(raw.id).trim();
  if (id.length === 0 || id.length > MAX_TRACK_ID_LENGTH || /^https?:\/\//i.test(id)) {
    return {
      ok: false,
      code: "invalid_track",
      message: "track.id must be a non-empty canonical track ID (not an HTTP URL).",
    };
  }

  if (typeof raw.source !== "string" || !VALID_TRACK_SOURCES.has(raw.source as TrackSource)) {
    return { ok: false, code: "invalid_track", message: "track.source is invalid." };
  }
  const source = raw.source as TrackSource;

  if (typeof raw.title !== "string") {
    return { ok: false, code: "invalid_track", message: "track.title must be a string." };
  }
  const title = stripControlChars(raw.title).replace(/\s+/g, " ").trim();
  if (title.length === 0 || title.length > MAX_TRACK_TEXT_LENGTH) {
    return { ok: false, code: "invalid_track", message: "track.title must be 1-200 characters." };
  }

  if (typeof raw.artist !== "string") {
    return { ok: false, code: "invalid_track", message: "track.artist must be a string." };
  }
  const artist = stripControlChars(raw.artist).replace(/\s+/g, " ").trim();
  if (artist.length === 0 || artist.length > MAX_TRACK_TEXT_LENGTH) {
    return { ok: false, code: "invalid_track", message: "track.artist must be 1-200 characters." };
  }

  let album: string | undefined;
  if (raw.album !== undefined) {
    if (typeof raw.album !== "string") {
      return { ok: false, code: "invalid_track", message: "track.album must be a string." };
    }
    const cleanAlbum = stripControlChars(raw.album).replace(/\s+/g, " ").trim();
    if (cleanAlbum.length > MAX_TRACK_TEXT_LENGTH) {
      return { ok: false, code: "invalid_track", message: "track.album exceeds 200 characters." };
    }
    if (cleanAlbum.length > 0) album = cleanAlbum;
  }

  const durationCheck = validateNonNegativeInt(raw.durationMs, "track.durationMs", MAX_TRACK_DURATION_MS);
  if (!durationCheck.ok) {
    return { ok: false, code: "invalid_track", message: durationCheck.message };
  }

  let artworkUrl: string | undefined;
  if (raw.artworkUrl !== undefined) {
    if (typeof raw.artworkUrl !== "string") {
      return { ok: false, code: "invalid_track", message: "track.artworkUrl must be a string." };
    }
    const cleanUrl = raw.artworkUrl.trim();
    if (cleanUrl.length > 0) {
      if (cleanUrl.length > MAX_URL_LENGTH || !cleanUrl.startsWith("https://")) {
        return {
          ok: false,
          code: "invalid_track",
          message: "track.artworkUrl must be an HTTPS URL <= 1024 chars.",
        };
      }
      artworkUrl = cleanUrl;
    }
  }

  return {
    ok: true,
    value: {
      id,
      source,
      title,
      artist,
      ...(album !== undefined ? { album } : {}),
      durationMs: durationCheck.value,
      ...(artworkUrl !== undefined ? { artworkUrl } : {}),
    },
  };
}

export async function readBoundedJsonBody(
  request: Request,
  maxBytes = MAX_HTTP_BODY_BYTES,
): Promise<ValidationResult<Record<string, unknown>>> {
  const contentLengthHeader = request.headers.get("content-length");
  if (contentLengthHeader) {
    const parsedLength = Number(contentLengthHeader);
    if (Number.isFinite(parsedLength) && parsedLength > maxBytes) {
      return {
        ok: false,
        code: "payload_too_large",
        message: `Request body exceeds ${maxBytes} bytes.`,
        status: 413,
      };
    }
  }

  let rawBuffer: ArrayBuffer;
  try {
    rawBuffer = await request.arrayBuffer();
  } catch {
    return { ok: false, code: "invalid_json", message: "Unable to read request body.", status: 400 };
  }
  if (rawBuffer.byteLength > maxBytes) {
    return {
      ok: false,
      code: "payload_too_large",
      message: `Request body exceeds ${maxBytes} bytes.`,
      status: 413,
    };
  }
  const text = new TextDecoder().decode(rawBuffer).trim();
  if (!text) {
    return { ok: false, code: "invalid_json", message: "Request body is required.", status: 400 };
  }
  let parsed: unknown;
  try {
    parsed = JSON.parse(text);
  } catch {
    return { ok: false, code: "invalid_json", message: "Malformed JSON body.", status: 400 };
  }
  if (!isPlainObject(parsed)) {
    return { ok: false, code: "invalid_message", message: "JSON body must be an object.", status: 400 };
  }
  const forbidden = scanForbiddenFields(parsed);
  if (forbidden) {
    return {
      ok: false,
      code: "forbidden",
      message: `Forbidden field or URL detected (${forbidden}).`,
      status: 403,
    };
  }
  return { ok: true, value: parsed };
}

export function validateCreateRoomBody(
  body: Record<string, unknown>,
  defaultMaxParticipants: number,
  hardMaxParticipants = 25,
): ValidationResult<CreateRoomInput> {
  const deviceId = validateDeviceId(body.deviceId);
  if (!deviceId.ok) return deviceId;
  const displayName = sanitizeDisplayName(body.displayName);
  if (!displayName.ok) return displayName;

  let maxParticipants: number | undefined;
  if (body.maxParticipants !== undefined) {
    if (
      typeof body.maxParticipants !== "number" ||
      !Number.isInteger(body.maxParticipants) ||
      body.maxParticipants < 2 ||
      body.maxParticipants > hardMaxParticipants
    ) {
      return {
        ok: false,
        code: "invalid_message",
        message: `maxParticipants must be an integer between 2 and ${hardMaxParticipants}.`,
        status: 400,
      };
    }
    maxParticipants = body.maxParticipants;
  }

  return {
    ok: true,
    value: {
      deviceId: deviceId.value,
      displayName: displayName.value,
      maxParticipants: maxParticipants ?? defaultMaxParticipants,
    },
  };
}

export function validateJoinRoomBody(body: Record<string, unknown>): ValidationResult<JoinRoomInput> {
  const deviceId = validateDeviceId(body.deviceId);
  if (!deviceId.ok) return deviceId;
  const displayName = sanitizeDisplayName(body.displayName);
  if (!displayName.ok) return displayName;
  return {
    ok: true,
    value: {
      deviceId: deviceId.value,
      displayName: displayName.value,
    },
  };
}

export function parseC2SMessage(rawData: string): ValidationResult<C2SMessage> {
  const byteLength = new TextEncoder().encode(rawData).byteLength;
  if (byteLength > MAX_WS_MESSAGE_BYTES) {
    return {
      ok: false,
      code: "payload_too_large",
      message: `WebSocket message exceeds ${MAX_WS_MESSAGE_BYTES} bytes.`,
    };
  }

  let parsed: unknown;
  try {
    parsed = JSON.parse(rawData);
  } catch {
    return { ok: false, code: "invalid_json", message: "Malformed JSON WebSocket payload." };
  }
  if (!isPlainObject(parsed) || typeof parsed.type !== "string") {
    return { ok: false, code: "invalid_message", message: "Message must be an object with string type." };
  }

  const forbidden = scanForbiddenFields(parsed);
  if (forbidden) {
    return {
      ok: false,
      code: "forbidden",
      message: `Forbidden field or URL detected (${forbidden}).`,
    };
  }

  const reqCheck = validateOptionalRequestId(parsed.requestId);
  if (!reqCheck.ok) return reqCheck;
  const reqExtra = reqCheck.value !== undefined ? { requestId: reqCheck.value } : {};

  switch (parsed.type) {
    case "JOIN": {
      if (parsed.displayName === undefined) {
        return { ok: true, value: { type: "JOIN", ...reqExtra } };
      }
      const name = sanitizeDisplayName(parsed.displayName);
      if (!name.ok) return name;
      return { ok: true, value: { type: "JOIN", displayName: name.value, ...reqExtra } };
    }
    case "PING": {
      if (typeof parsed.clientTimeMs !== "number" || !Number.isFinite(parsed.clientTimeMs) || parsed.clientTimeMs < 0) {
        return { ok: false, code: "invalid_message", message: "PING.clientTimeMs must be a finite non-negative number." };
      }
      return { ok: true, value: { type: "PING", clientTimeMs: Math.round(parsed.clientTimeMs), ...reqExtra } };
    }
    case "SYNC_REQUEST": {
      let clientTimeMs: number | undefined;
      if (parsed.clientTimeMs !== undefined) {
        if (typeof parsed.clientTimeMs !== "number" || !Number.isFinite(parsed.clientTimeMs) || parsed.clientTimeMs < 0) {
          return { ok: false, code: "invalid_message", message: "SYNC_REQUEST.clientTimeMs must be a finite non-negative number." };
        }
        clientTimeMs = Math.round(parsed.clientTimeMs);
      }
      let askHost: boolean | undefined;
      if (parsed.askHost !== undefined) {
        if (typeof parsed.askHost !== "boolean") {
          return { ok: false, code: "invalid_message", message: "SYNC_REQUEST.askHost must be a boolean." };
        }
        askHost = parsed.askHost;
      }
      return {
        ok: true,
        value: {
          type: "SYNC_REQUEST",
          ...(clientTimeMs !== undefined ? { clientTimeMs } : {}),
          ...(askHost !== undefined ? { askHost } : {}),
          ...reqExtra,
        },
      };
    }
    case "PLAY":
    case "PAUSE": {
      let positionMs: number | undefined;
      if (parsed.positionMs !== undefined) {
        const check = validatePositionMs(parsed.positionMs, "positionMs");
        if (!check.ok) return check;
        positionMs = check.value;
      }
      let scheduledStartLeadMs: number | undefined;
      if (parsed.type === "PLAY" && parsed.scheduledStartLeadMs !== undefined) {
        const leadCheck = validateNonNegativeInt(parsed.scheduledStartLeadMs, "scheduledStartLeadMs", 6_000);
        if (!leadCheck.ok) return leadCheck;
        scheduledStartLeadMs = leadCheck.value;
      }
      const expected = validateExpectedVersion(parsed.expectedStateVersion, "expectedStateVersion");
      if (!expected.ok) return expected;
      const expectedPlayback = validateExpectedVersion(parsed.expectedPlaybackStateVersion, "expectedPlaybackStateVersion");
      if (!expectedPlayback.ok) return expectedPlayback;
      return {
        ok: true,
        value: {
          type: parsed.type,
          ...(positionMs !== undefined ? { positionMs } : {}),
          ...(scheduledStartLeadMs !== undefined ? { scheduledStartLeadMs } : {}),
          ...(expected.value !== undefined ? { expectedStateVersion: expected.value } : {}),
          ...(expectedPlayback.value !== undefined ? { expectedPlaybackStateVersion: expectedPlayback.value } : {}),
          ...reqExtra,
        },
      };
    }
    case "SEEK": {
      const pos = validatePositionMs(parsed.positionMs, "SEEK.positionMs");
      if (!pos.ok) return pos;
      const expected = validateExpectedVersion(parsed.expectedStateVersion, "expectedStateVersion");
      if (!expected.ok) return expected;
      const expectedPlayback = validateExpectedVersion(parsed.expectedPlaybackStateVersion, "expectedPlaybackStateVersion");
      if (!expectedPlayback.ok) return expectedPlayback;
      return {
        ok: true,
        value: {
          type: "SEEK",
          positionMs: pos.value,
          ...(expected.value !== undefined ? { expectedStateVersion: expected.value } : {}),
          ...(expectedPlayback.value !== undefined ? { expectedPlaybackStateVersion: expectedPlayback.value } : {}),
          ...reqExtra,
        },
      };
    }
    case "TRACK_CHANGED": {
      const idx = validateNonNegativeInt(parsed.currentIndex, "TRACK_CHANGED.currentIndex", 10_000);
      if (!idx.ok) return { ok: false, code: "invalid_index", message: idx.message };
      let positionMs: number | undefined;
      if (parsed.positionMs !== undefined) {
        const pos = validatePositionMs(parsed.positionMs, "positionMs");
        if (!pos.ok) return pos;
        positionMs = pos.value;
      }
      let isPlaying: boolean | undefined;
      if (parsed.isPlaying !== undefined) {
        if (typeof parsed.isPlaying !== "boolean") {
          return { ok: false, code: "invalid_message", message: "isPlaying must be a boolean." };
        }
        isPlaying = parsed.isPlaying;
      }
      let scheduledStartLeadMs: number | undefined;
      if (parsed.scheduledStartLeadMs !== undefined) {
        const leadCheck = validateNonNegativeInt(parsed.scheduledStartLeadMs, "scheduledStartLeadMs", 6_000);
        if (!leadCheck.ok) return leadCheck;
        scheduledStartLeadMs = leadCheck.value;
      }
      const expected = validateExpectedVersion(parsed.expectedStateVersion, "expectedStateVersion");
      if (!expected.ok) return expected;
      const expectedPlayback = validateExpectedVersion(parsed.expectedPlaybackStateVersion, "expectedPlaybackStateVersion");
      if (!expectedPlayback.ok) return expectedPlayback;
      return {
        ok: true,
        value: {
          type: "TRACK_CHANGED",
          currentIndex: idx.value,
          ...(positionMs !== undefined ? { positionMs } : {}),
          ...(isPlaying !== undefined ? { isPlaying } : {}),
          ...(scheduledStartLeadMs !== undefined ? { scheduledStartLeadMs } : {}),
          ...(expected.value !== undefined ? { expectedStateVersion: expected.value } : {}),
          ...(expectedPlayback.value !== undefined ? { expectedPlaybackStateVersion: expectedPlayback.value } : {}),
          ...reqExtra,
        },
      };
    }
    case "ADD_TO_QUEUE": {
      if (!Array.isArray(parsed.tracks) || parsed.tracks.length === 0 || parsed.tracks.length > MAX_ADD_TRACKS_BATCH) {
        return {
          ok: false,
          code: "invalid_message",
          message: `ADD_TO_QUEUE.tracks must contain 1-${MAX_ADD_TRACKS_BATCH} tracks.`,
        };
      }
      const tracks: JamTrack[] = [];
      for (const rawTrack of parsed.tracks) {
        const valid = validateTrack(rawTrack);
        if (!valid.ok) return valid;
        tracks.push(valid.value);
      }
      let insertNext: boolean | undefined;
      if (parsed.insertNext !== undefined) {
        if (typeof parsed.insertNext !== "boolean") {
          return { ok: false, code: "invalid_message", message: "insertNext must be a boolean." };
        }
        insertNext = parsed.insertNext;
      }
      const expected = validateExpectedVersion(parsed.expectedQueueVersion, "expectedQueueVersion");
      if (!expected.ok) return expected;
      return {
        ok: true,
        value: {
          type: "ADD_TO_QUEUE",
          tracks,
          ...(insertNext !== undefined ? { insertNext } : {}),
          ...(expected.value !== undefined ? { expectedQueueVersion: expected.value } : {}),
          ...reqExtra,
        },
      };
    }
    case "REMOVE_FROM_QUEUE": {
      if (typeof parsed.itemId !== "string" || !ITEM_ID_REGEX.test(parsed.itemId)) {
        return { ok: false, code: "invalid_message", message: "REMOVE_FROM_QUEUE.itemId is invalid." };
      }
      const expected = validateExpectedVersion(parsed.expectedQueueVersion, "expectedQueueVersion");
      if (!expected.ok) return expected;
      return {
        ok: true,
        value: {
          type: "REMOVE_FROM_QUEUE",
          itemId: parsed.itemId,
          ...(expected.value !== undefined ? { expectedQueueVersion: expected.value } : {}),
          ...reqExtra,
        },
      };
    }
    case "REORDER_QUEUE": {
      const fromIndex = validateNonNegativeInt(parsed.fromIndex, "REORDER_QUEUE.fromIndex", 10_000);
      if (!fromIndex.ok) return { ok: false, code: "invalid_index", message: fromIndex.message };
      const toIndex = validateNonNegativeInt(parsed.toIndex, "REORDER_QUEUE.toIndex", 10_000);
      if (!toIndex.ok) return { ok: false, code: "invalid_index", message: toIndex.message };
      const expected = validateExpectedVersion(parsed.expectedQueueVersion, "expectedQueueVersion");
      if (!expected.ok) return expected;
      return {
        ok: true,
        value: {
          type: "REORDER_QUEUE",
          fromIndex: fromIndex.value,
          toIndex: toIndex.value,
          ...(expected.value !== undefined ? { expectedQueueVersion: expected.value } : {}),
          ...reqExtra,
        },
      };
    }
    case "CLEAR_QUEUE": {
      const expected = validateExpectedVersion(parsed.expectedQueueVersion, "expectedQueueVersion");
      if (!expected.ok) return expected;
      return {
        ok: true,
        value: {
          type: "CLEAR_QUEUE",
          ...(expected.value !== undefined ? { expectedQueueVersion: expected.value } : {}),
          ...reqExtra,
        },
      };
    }
    case "VOTE_SKIP": {
      let trackIndex: number | undefined;
      if (parsed.trackIndex !== undefined) {
        const check = validateNonNegativeInt(parsed.trackIndex, "VOTE_SKIP.trackIndex", 10_000);
        if (!check.ok) return { ok: false, code: "invalid_index", message: check.message };
        trackIndex = check.value;
      }
      const expected = validateExpectedVersion(parsed.expectedStateVersion, "expectedStateVersion");
      if (!expected.ok) return expected;
      return {
        ok: true,
        value: {
          type: "VOTE_SKIP",
          ...(trackIndex !== undefined ? { trackIndex } : {}),
          ...(expected.value !== undefined ? { expectedStateVersion: expected.value } : {}),
          ...reqExtra,
        },
      };
    }
    case "BUFFERING_STARTED": {
      const trackId = validateTrackId(parsed.trackId, "BUFFERING_STARTED.trackId");
      if (!trackId.ok) return trackId;
      return { ok: true, value: { type: "BUFFERING_STARTED", trackId: trackId.value, ...reqExtra } };
    }
    case "BUFFERING_ENDED": {
      const trackId = validateTrackId(parsed.trackId, "BUFFERING_ENDED.trackId");
      if (!trackId.ok) return trackId;
      let positionMs: number | undefined;
      if (parsed.positionMs !== undefined) {
        const check = validatePositionMs(parsed.positionMs, "BUFFERING_ENDED.positionMs");
        if (!check.ok) return check;
        positionMs = check.value;
      }
      return {
        ok: true,
        value: {
          type: "BUFFERING_ENDED",
          trackId: trackId.value,
          ...(positionMs !== undefined ? { positionMs } : {}),
          ...reqExtra,
        },
      };
    }
    case "PLAYBACK_READY": {
      const trackId = validateTrackId(parsed.trackId, "PLAYBACK_READY.trackId");
      if (!trackId.ok) return trackId;
      const playbackStateVersion = validateNonNegativeInt(
        parsed.playbackStateVersion,
        "PLAYBACK_READY.playbackStateVersion",
        10_000_000,
      );
      if (!playbackStateVersion.ok) return playbackStateVersion;
      if (playbackStateVersion.value < 1) {
        return {
          ok: false,
          code: "invalid_message",
          message: "PLAYBACK_READY.playbackStateVersion must be >= 1.",
        };
      }
      let positionMs: number | undefined;
      if (parsed.positionMs !== undefined) {
        const pos = validatePositionMs(parsed.positionMs, "PLAYBACK_READY.positionMs");
        if (!pos.ok) return pos;
        positionMs = pos.value;
      }
      let skipped: boolean | undefined;
      if (parsed.skipped !== undefined) {
        if (typeof parsed.skipped !== "boolean") {
          return { ok: false, code: "invalid_message", message: "PLAYBACK_READY.skipped must be a boolean." };
        }
        skipped = parsed.skipped;
      }
      let rttMs: number | undefined;
      if (parsed.rttMs !== undefined) {
        const rttCheck = validateNonNegativeInt(parsed.rttMs, "PLAYBACK_READY.rttMs", 2_000);
        if (!rttCheck.ok) return rttCheck;
        rttMs = rttCheck.value;
      }
      return {
        ok: true,
        value: {
          type: "PLAYBACK_READY",
          trackId: trackId.value,
          playbackStateVersion: playbackStateVersion.value,
          ...(positionMs !== undefined ? { positionMs } : {}),
          ...(skipped !== undefined ? { skipped } : {}),
          ...(rttMs !== undefined ? { rttMs } : {}),
          ...reqExtra,
        },
      };
    }
    case "HOST_SYNC_BEACON": {
      const trackId = validateTrackId(parsed.trackId, "HOST_SYNC_BEACON.trackId");
      if (!trackId.ok) return trackId;
      const positionMs = validatePositionMs(parsed.positionMs, "HOST_SYNC_BEACON.positionMs");
      if (!positionMs.ok) return positionMs;
      let oneWayLatencyMs: number | undefined;
      if (parsed.oneWayLatencyMs !== undefined) {
        const latencyCheck = validateNonNegativeInt(
          parsed.oneWayLatencyMs,
          "HOST_SYNC_BEACON.oneWayLatencyMs",
          500,
        );
        if (!latencyCheck.ok) return latencyCheck;
        oneWayLatencyMs = latencyCheck.value;
      }
      let hostServerTimeMs: number | undefined;
      if (parsed.hostServerTimeMs !== undefined) {
        const hostTimeCheck = validateNonNegativeInt(
          parsed.hostServerTimeMs,
          "HOST_SYNC_BEACON.hostServerTimeMs",
          Number.MAX_SAFE_INTEGER,
        );
        if (!hostTimeCheck.ok) return hostTimeCheck;
        hostServerTimeMs = hostTimeCheck.value;
      }
      const expectedPlayback = validateExpectedVersion(
        parsed.expectedPlaybackStateVersion,
        "expectedPlaybackStateVersion",
      );
      if (!expectedPlayback.ok) return expectedPlayback;
      return {
        ok: true,
        value: {
          type: "HOST_SYNC_BEACON",
          trackId: trackId.value,
          positionMs: positionMs.value,
          ...(oneWayLatencyMs !== undefined ? { oneWayLatencyMs } : {}),
          ...(hostServerTimeMs !== undefined ? { hostServerTimeMs } : {}),
          ...(expectedPlayback.value !== undefined
            ? { expectedPlaybackStateVersion: expectedPlayback.value }
            : {}),
          ...reqExtra,
        },
      };
    }
    case "PLAYBACK_UNAVAILABLE": {
      const trackId = validateTrackId(parsed.trackId, "PLAYBACK_UNAVAILABLE.trackId");
      if (!trackId.ok) return trackId;
      let reason: string | undefined;
      if (parsed.reason !== undefined) {
        if (typeof parsed.reason !== "string") {
          return { ok: false, code: "invalid_message", message: "PLAYBACK_UNAVAILABLE.reason must be a string." };
        }
        const cleaned = stripControlChars(parsed.reason).trim();
        if (cleaned.length > MAX_TRACK_TEXT_LENGTH) {
          return { ok: false, code: "invalid_message", message: "PLAYBACK_UNAVAILABLE.reason exceeds 200 characters." };
        }
        if (cleaned.length > 0) reason = cleaned;
      }
      return {
        ok: true,
        value: {
          type: "PLAYBACK_UNAVAILABLE",
          trackId: trackId.value,
          ...(reason !== undefined ? { reason } : {}),
          ...reqExtra,
        },
      };
    }
    case "TRACK_ENDED_REPORT": {
      const trackIndex = validateNonNegativeInt(parsed.trackIndex, "TRACK_ENDED_REPORT.trackIndex", 500);
      if (!trackIndex.ok) return trackIndex;
      const trackId = validateTrackId(parsed.trackId, "TRACK_ENDED_REPORT.trackId");
      if (!trackId.ok) return trackId;
      return {
        ok: true,
        value: {
          type: "TRACK_ENDED_REPORT",
          trackIndex: trackIndex.value,
          trackId: trackId.value,
          ...reqExtra,
        },
      };
    }
    case "UPDATE_PERMISSIONS": {
      let allowParticipantQueue: boolean | undefined;
      if (parsed.allowParticipantQueue !== undefined) {
        if (typeof parsed.allowParticipantQueue !== "boolean") {
          return { ok: false, code: "invalid_message", message: "allowParticipantQueue must be a boolean." };
        }
        allowParticipantQueue = parsed.allowParticipantQueue;
      }
      let allowParticipantSkip: boolean | undefined;
      if (parsed.allowParticipantSkip !== undefined) {
        if (typeof parsed.allowParticipantSkip !== "boolean") {
          return { ok: false, code: "invalid_message", message: "allowParticipantSkip must be a boolean." };
        }
        allowParticipantSkip = parsed.allowParticipantSkip;
      }
      if (allowParticipantQueue === undefined && allowParticipantSkip === undefined) {
        return { ok: false, code: "invalid_message", message: "At least one permission field is required." };
      }
      const expected = validateExpectedVersion(parsed.expectedStateVersion, "expectedStateVersion");
      if (!expected.ok) return expected;
      return {
        ok: true,
        value: {
          type: "UPDATE_PERMISSIONS",
          ...(allowParticipantQueue !== undefined ? { allowParticipantQueue } : {}),
          ...(allowParticipantSkip !== undefined ? { allowParticipantSkip } : {}),
          ...(expected.value !== undefined ? { expectedStateVersion: expected.value } : {}),
          ...reqExtra,
        },
      };
    }
    case "SET_COHOST": {
      if (typeof parsed.targetParticipantId !== "string" || !ITEM_ID_REGEX.test(parsed.targetParticipantId)) {
        return { ok: false, code: "invalid_message", message: "SET_COHOST.targetParticipantId is invalid." };
      }
      if (typeof parsed.enabled !== "boolean") {
        return { ok: false, code: "invalid_message", message: "SET_COHOST.enabled must be a boolean." };
      }
      const expected = validateExpectedVersion(parsed.expectedStateVersion, "expectedStateVersion");
      if (!expected.ok) return expected;
      return {
        ok: true,
        value: {
          type: "SET_COHOST",
          targetParticipantId: parsed.targetParticipantId,
          enabled: parsed.enabled,
          ...(expected.value !== undefined ? { expectedStateVersion: expected.value } : {}),
          ...reqExtra,
        },
      };
    }
    case "TRANSFER_HOST":
    case "KICK_PARTICIPANT": {
      if (typeof parsed.targetParticipantId !== "string" || !ITEM_ID_REGEX.test(parsed.targetParticipantId)) {
        return { ok: false, code: "invalid_message", message: `${parsed.type}.targetParticipantId is invalid.` };
      }
      const expected = validateExpectedVersion(parsed.expectedStateVersion, "expectedStateVersion");
      if (!expected.ok) return expected;
      return {
        ok: true,
        value: {
          type: parsed.type,
          targetParticipantId: parsed.targetParticipantId,
          ...(expected.value !== undefined ? { expectedStateVersion: expected.value } : {}),
          ...reqExtra,
        },
      };
    }
    case "LEAVE_ROOM":
      return { ok: true, value: { type: "LEAVE_ROOM", ...reqExtra } };
    case "CLOSE_ROOM":
      return { ok: true, value: { type: "CLOSE_ROOM", ...reqExtra } };
    default:
      return { ok: false, code: "invalid_message", message: `Unsupported message type: ${parsed.type}` };
  }
}
