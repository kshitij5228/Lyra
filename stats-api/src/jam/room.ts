import { DurableObject } from "cloudflare:workers";
import type { Env } from "../env.ts";
import { RateLimiter } from "../tracker.ts";
import {
  generateSecureId,
  issueParticipantToken,
  issueWsTicket,
  resolveTokenSecret,
  verifyParticipantToken,
  verifyWsTicket,
} from "./security.ts";
import {
  type JamErrorCode,
  type JamTrack,
  MAX_QUEUE_ITEMS,
  type Participant,
  type ParticipantPlaybackStatus,
  type ParticipantRole,
  type PlaybackState,
  PROTOCOL_VERSION,
  type QueueItem,
  type RoomPermissions,
  type RoomSnapshot,
  type RoomStatus,
  type S2CMessage,
} from "./types.ts";
import { parseC2SMessage } from "./validation.ts";

interface SocketAttachment {
  participantId: string;
  deviceId: string;
  replacedOrRemoved?: boolean;
}

type RoomMetaRow = {
  room_code: string;
  host_id: string;
  status: RoomStatus;
  created_at_ms: number;
  updated_at_ms: number;
  max_participants: number;
  state_version: number;
  queue_version: number;
  event_seq: number;
  allow_participant_queue: number;
  allow_participant_skip: number;
  current_index: number;
  is_playing: number;
  base_position_ms: number;
  anchor_server_time_ms: number;
  playback_rate: number;
  playback_state_version?: number;
  scheduled_start_at_ms?: number;
  barrier_active?: number;
  last_command_id?: string | null;
  host_grace_deadline_ms: number | null;
  cleanup_deadline_ms: number | null;
};

type ParticipantRow = {
  participant_id: string;
  device_id: string;
  display_name: string;
  role: ParticipantRole;
  joined_at_ms: number;
  last_seen_ms: number;
  playback_status?: ParticipantPlaybackStatus;
  status_track_id?: string | null;
};

type QueueRow = {
  position: number;
  item_id: string;
  track_json: string;
  added_by_id: string;
  added_by_name: string;
  added_at_ms: number;
};

export type DoHttpResult<T> =
  | { ok: true; data: T }
  | { ok: false; status: number; code: JamErrorCode | "room_exists"; message: string };

export interface AuthSessionData {
  roomCode: string;
  participantId: string;
  role: ParticipantRole;
  participantToken: string;
  expiresAtMs: number;
  wsTicket: string;
  wsTicketExpiresAtMs: number;
  snapshot: RoomSnapshot;
}

function parsePositiveInt(raw: string | undefined, fallback: number): number {
  const n = Number.parseInt(raw ?? "", 10);
  return Number.isFinite(n) && n > 0 ? n : fallback;
}

function clampPosition(positionMs: number, track: JamTrack | null): number {
  const safe = Math.max(0, Math.round(positionMs));
  if (track && track.durationMs > 0) {
    return Math.min(safe, track.durationMs);
  }
  return safe;
}

export class JamRoom extends DurableObject<Env> {
  private readonly wsLimiter: RateLimiter;
  private readonly maxParticipantsDefault: number;
  private readonly maxQueueItems: number;
  private readonly hostGraceMs: number;
  private readonly emptyCleanupMs: number;
  private readonly tokenTtlSec: number;
  private readonly wsTicketTtlSec: number;

  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
    this.maxParticipantsDefault = parsePositiveInt(env.JAM_MAX_PARTICIPANTS, 10);
    this.maxQueueItems = Math.min(MAX_QUEUE_ITEMS, parsePositiveInt(env.JAM_MAX_QUEUE_ITEMS, MAX_QUEUE_ITEMS));
    this.hostGraceMs = parsePositiveInt(env.JAM_HOST_GRACE_MS, 30_000);
    this.emptyCleanupMs = parsePositiveInt(env.JAM_EMPTY_CLEANUP_MS, 60_000);
    this.tokenTtlSec = parsePositiveInt(env.JAM_TOKEN_TTL_SEC, 86_400);
    this.wsTicketTtlSec = parsePositiveInt(env.JAM_WS_TICKET_TTL_SEC, 60);
    this.wsLimiter = new RateLimiter(10_000, parsePositiveInt(env.JAM_WS_MSG_PER_10SEC, 60), 256);

    ctx.blockConcurrencyWhile(async () => {
      this.ensureSchema();
    });
  }

  private ensureSchema(): void {
    const sql = this.ctx.storage.sql;
    sql.exec(`
      CREATE TABLE IF NOT EXISTS room_meta (
        id INTEGER PRIMARY KEY CHECK (id = 1),
        room_code TEXT NOT NULL,
        host_id TEXT NOT NULL,
        status TEXT NOT NULL,
        created_at_ms INTEGER NOT NULL,
        updated_at_ms INTEGER NOT NULL,
        max_participants INTEGER NOT NULL,
        state_version INTEGER NOT NULL,
        queue_version INTEGER NOT NULL,
        event_seq INTEGER NOT NULL DEFAULT 1,
        allow_participant_queue INTEGER NOT NULL DEFAULT 1,
        allow_participant_skip INTEGER NOT NULL DEFAULT 0,
        current_index INTEGER NOT NULL,
        is_playing INTEGER NOT NULL,
        base_position_ms INTEGER NOT NULL,
        anchor_server_time_ms INTEGER NOT NULL,
        playback_rate REAL NOT NULL,
        playback_state_version INTEGER NOT NULL DEFAULT 1,
        scheduled_start_at_ms INTEGER NOT NULL DEFAULT 0,
        barrier_active INTEGER NOT NULL DEFAULT 0,
        last_command_id TEXT,
        host_grace_deadline_ms INTEGER,
        cleanup_deadline_ms INTEGER
      );
      CREATE TABLE IF NOT EXISTS participants (
        participant_id TEXT PRIMARY KEY,
        device_id TEXT NOT NULL UNIQUE,
        display_name TEXT NOT NULL,
        role TEXT NOT NULL,
        joined_at_ms INTEGER NOT NULL,
        last_seen_ms INTEGER NOT NULL,
        playback_status TEXT NOT NULL DEFAULT 'ready',
        status_track_id TEXT
      );
      CREATE TABLE IF NOT EXISTS queue_items (
        position INTEGER NOT NULL PRIMARY KEY,
        item_id TEXT NOT NULL UNIQUE,
        track_json TEXT NOT NULL,
        added_by_id TEXT NOT NULL,
        added_by_name TEXT NOT NULL,
        added_at_ms INTEGER NOT NULL
      );
      CREATE TABLE IF NOT EXISTS skip_votes (
        participant_id TEXT PRIMARY KEY
      );
      CREATE TABLE IF NOT EXISTS used_tickets (
        jti TEXT PRIMARY KEY,
        expires_at_ms INTEGER NOT NULL
      );
      CREATE TABLE IF NOT EXISTS recent_requests (
        request_id TEXT PRIMARY KEY,
        expires_at_ms INTEGER NOT NULL
      );
      CREATE TABLE IF NOT EXISTS ready_barrier (
        participant_id TEXT PRIMARY KEY,
        playback_version INTEGER NOT NULL,
        status TEXT NOT NULL,
        rtt_ms INTEGER NOT NULL DEFAULT 0,
        reported_at_ms INTEGER NOT NULL
      );
    `);
    this.ensureColumn("room_meta", "event_seq", "INTEGER NOT NULL DEFAULT 1");
    this.ensureColumn("room_meta", "allow_participant_queue", "INTEGER NOT NULL DEFAULT 1");
    this.ensureColumn("room_meta", "allow_participant_skip", "INTEGER NOT NULL DEFAULT 0");
    this.ensureColumn("room_meta", "playback_state_version", "INTEGER NOT NULL DEFAULT 1");
    this.ensureColumn("room_meta", "scheduled_start_at_ms", "INTEGER NOT NULL DEFAULT 0");
    this.ensureColumn("room_meta", "barrier_active", "INTEGER NOT NULL DEFAULT 0");
    this.ensureColumn("room_meta", "last_command_id", "TEXT");
    this.ensureColumn("participants", "playback_status", "TEXT NOT NULL DEFAULT 'ready'");
    this.ensureColumn("participants", "status_track_id", "TEXT");
  }

  private ensureColumn(table: string, column: string, definition: string): void {
    try {
      this.ctx.storage.sql.exec(`ALTER TABLE ${table} ADD COLUMN ${column} ${definition}`);
    } catch {
      // Column already exists.
    }
  }

  private secret(): string {
    return resolveTokenSecret(this.env);
  }

  private loadMeta(): RoomMetaRow | null {
    const rows = [
      ...this.ctx.storage.sql.exec<RoomMetaRow>("SELECT * FROM room_meta WHERE id = 1"),
    ];
    return rows[0] ?? null;
  }

  private loadParticipantRows(): ParticipantRow[] {
    return [
      ...this.ctx.storage.sql.exec<ParticipantRow>(
        "SELECT participant_id, device_id, display_name, role, joined_at_ms, last_seen_ms, playback_status, status_track_id FROM participants ORDER BY joined_at_ms ASC",
      ),
    ];
  }

  private findParticipantById(participantId: string): ParticipantRow | null {
    const rows = [
      ...this.ctx.storage.sql.exec<ParticipantRow>(
        "SELECT participant_id, device_id, display_name, role, joined_at_ms, last_seen_ms, playback_status, status_track_id FROM participants WHERE participant_id = ?",
        participantId,
      ),
    ];
    return rows[0] ?? null;
  }

  private findParticipantByDevice(deviceId: string): ParticipantRow | null {
    const rows = [
      ...this.ctx.storage.sql.exec<ParticipantRow>(
        "SELECT participant_id, device_id, display_name, role, joined_at_ms, last_seen_ms, playback_status, status_track_id FROM participants WHERE device_id = ?",
        deviceId,
      ),
    ];
    return rows[0] ?? null;
  }

  private loadQueue(): QueueItem[] {
    const rows = [
      ...this.ctx.storage.sql.exec<QueueRow>(
        "SELECT position, item_id, track_json, added_by_id, added_by_name, added_at_ms FROM queue_items ORDER BY position ASC",
      ),
    ];
    return rows.map((row) => ({
      itemId: row.item_id,
      track: JSON.parse(row.track_json) as JamTrack,
      addedById: row.added_by_id,
      addedByName: row.added_by_name,
      addedAtMs: row.added_at_ms,
    }));
  }

  private loadSkipVotes(): string[] {
    return [
      ...this.ctx.storage.sql.exec<{ participant_id: string }>(
        "SELECT participant_id FROM skip_votes ORDER BY rowid ASC",
      ),
    ].map((r) => r.participant_id);
  }

  private activeSockets(excludeSocket?: WebSocket): Array<{ ws: WebSocket; attachment: SocketAttachment }> {
    const out: Array<{ ws: WebSocket; attachment: SocketAttachment }> = [];
    for (const ws of this.ctx.getWebSockets()) {
      if (excludeSocket && ws === excludeSocket) continue;
      const att = ws.deserializeAttachment() as SocketAttachment | null;
      if (!att || att.replacedOrRemoved) continue;
      out.push({ ws, attachment: att });
    }
    return out;
  }

  private connectedParticipantIds(excludeSocket?: WebSocket): Set<string> {
    const ids = new Set<string>();
    for (const { attachment } of this.activeSockets(excludeSocket)) {
      ids.add(attachment.participantId);
    }
    return ids;
  }

  private buildParticipants(connectedIds: Set<string>): Participant[] {
    return this.loadParticipantRows().map((row) => ({
      participantId: row.participant_id,
      displayName: row.display_name,
      role: row.role,
      connected: connectedIds.has(row.participant_id),
      joinedAtMs: row.joined_at_ms,
      lastSeenMs: row.last_seen_ms,
      playbackStatus: row.playback_status ?? "ready",
      ...(row.status_track_id ? { statusTrackId: row.status_track_id } : {}),
    }));
  }

  private buildPermissions(meta: RoomMetaRow): RoomPermissions {
    return {
      allowParticipantQueue: meta.allow_participant_queue !== 0,
      allowParticipantSkip: false,
    };
  }

  private nextEventSeq(): { sessionId?: string; seq?: number } {
    const meta = this.loadMeta();
    if (!meta) return {};
    const seq = (meta.event_seq ?? 0) + 1;
    this.ctx.storage.sql.exec("UPDATE room_meta SET event_seq = ? WHERE id = 1", seq);
    return { sessionId: meta.room_code, seq };
  }

  private currentEventSeq(): { sessionId?: string; seq?: number } {
    const meta = this.loadMeta();
    if (!meta) return {};
    return { sessionId: meta.room_code, seq: meta.event_seq ?? 1 };
  }

  private wrapEnvelope<T extends S2CMessage>(message: T, requestId?: string, advanceSeq = true): T {
    const envelope = message.seq !== undefined
      ? { sessionId: message.sessionId, seq: message.seq }
      : (advanceSeq ? this.nextEventSeq() : this.currentEventSeq());
    return {
      ...message,
      protocolVersion: PROTOCOL_VERSION,
      ...(envelope.sessionId ? { sessionId: envelope.sessionId } : {}),
      ...(envelope.seq !== undefined ? { seq: envelope.seq } : {}),
      ...(requestId ? { requestId } : {}),
    };
  }

  private isDuplicateRequest(participantId: string, requestId: string | undefined, nowMs: number): boolean {
    if (!requestId) return false;
    const sql = this.ctx.storage.sql;
    sql.exec("DELETE FROM recent_requests WHERE expires_at_ms <= ?", nowMs);
    const key = `${participantId}:${requestId}`;
    const existing = [
      ...sql.exec<{ request_id: string }>("SELECT request_id FROM recent_requests WHERE request_id = ?", key),
    ];
    if (existing.length > 0) return true;
    sql.exec("INSERT INTO recent_requests (request_id, expires_at_ms) VALUES (?, ?)", key, nowMs + 60_000);
    return false;
  }

  private computeSkipVotesRequired(connectedIds: Set<string>): number {
    const count = Math.max(1, connectedIds.size);
    return Math.floor(count / 2) + 1;
  }

  private buildPlayback(meta: RoomMetaRow, connectedIds: Set<string>, votes = this.loadSkipVotes()): PlaybackState {
    return {
      isPlaying: meta.is_playing === 1,
      basePositionMs: meta.base_position_ms,
      anchorServerTimeMs: meta.anchor_server_time_ms,
      playbackRate: meta.playback_rate,
      scheduledStartAtMs: meta.scheduled_start_at_ms ?? 0,
      barrierActive: (meta.barrier_active ?? 0) === 1 && (meta.scheduled_start_at_ms ?? 0) > 0,
      playbackStateVersion: meta.playback_state_version ?? meta.state_version,
      ...(meta.last_command_id ? { playbackCommandId: meta.last_command_id } : {}),
      skipVotes: votes,
      skipVotesRequired: this.computeSkipVotesRequired(connectedIds),
    };
  }

  private buildSnapshot(nowMs: number, excludeSocket?: WebSocket): RoomSnapshot {
    const meta = this.loadMeta()!;
    const queue = this.loadQueue();
    const currentIndex = meta.current_index >= 0 && meta.current_index < queue.length ? meta.current_index : -1;
    const currentTrack = currentIndex >= 0 ? queue[currentIndex].track : null;
    const connectedIds = this.connectedParticipantIds(excludeSocket);

    return {
      protocolVersion: PROTOCOL_VERSION,
      roomCode: meta.room_code,
      hostId: meta.host_id,
      participants: this.buildParticipants(connectedIds),
      currentTrack,
      playback: this.buildPlayback(meta, connectedIds),
      queue,
      currentIndex,
      stateVersion: meta.state_version,
      playbackStateVersion: meta.playback_state_version ?? meta.state_version,
      queueVersion: meta.queue_version,
      seq: meta.event_seq ?? 1,
      serverTimeMs: nowMs,
      permissions: this.buildPermissions(meta),
      lifecycle: {
        status: meta.status,
        createdAtMs: meta.created_at_ms,
        updatedAtMs: meta.updated_at_ms,
        hostGraceDeadlineMs: meta.host_grace_deadline_ms,
        cleanupDeadlineMs: meta.cleanup_deadline_ms,
        maxParticipants: meta.max_participants,
      },
    };
  }

  private computeLivePosition(meta: RoomMetaRow, currentTrack: JamTrack | null, nowMs: number): number {
    if (meta.is_playing !== 1) {
      return clampPosition(meta.base_position_ms, currentTrack);
    }
    const scheduled = meta.scheduled_start_at_ms ?? 0;
    if (scheduled > 0 && nowMs < scheduled) {
      return clampPosition(meta.base_position_ms, currentTrack);
    }
    const anchor = Math.max(scheduled, meta.anchor_server_time_ms);
    const elapsed = Math.max(0, Math.round((nowMs - anchor) * meta.playback_rate));
    return clampPosition(meta.base_position_ms + elapsed, currentTrack);
  }

  private computeTrackEndDeadlineMs(meta: RoomMetaRow, queue: QueueItem[]): number | null {
    if (meta.status !== "active" || meta.is_playing !== 1) return null;
    if (meta.current_index < 0 || meta.current_index >= queue.length) return null;
    const currentTrack = queue[meta.current_index]?.track;
    if (!currentTrack || currentTrack.durationMs <= 0) return null;
    const scheduled = meta.scheduled_start_at_ms ?? 0;
    const anchor = Math.max(scheduled, meta.anchor_server_time_ms);
    const rate = meta.playback_rate > 0 ? meta.playback_rate : 1;
    const remainingMs = Math.max(0, currentTrack.durationMs - meta.base_position_ms);
    return anchor + Math.ceil(remainingMs / rate) + 400;
  }

  private async syncAlarm(meta: RoomMetaRow, queueOverride?: QueueItem[]): Promise<void> {
    if (meta.status !== "active") {
      await this.ctx.storage.deleteAlarm();
      return;
    }
    const deadlines: number[] = [];
    if (meta.host_grace_deadline_ms !== null) deadlines.push(meta.host_grace_deadline_ms);
    if (meta.cleanup_deadline_ms !== null) deadlines.push(meta.cleanup_deadline_ms);
    const trackEnd = this.computeTrackEndDeadlineMs(meta, queueOverride ?? this.loadQueue());
    if (trackEnd !== null) deadlines.push(Math.max(trackEnd, Date.now() + 150));
    if (deadlines.length === 0) {
      await this.ctx.storage.deleteAlarm();
      return;
    }
    await this.ctx.storage.setAlarm(Math.min(...deadlines));
  }

  private async tryReleaseReadyBarrier(
    meta: RoomMetaRow,
    queue: QueueItem[],
    nowMs: number,
  ): Promise<boolean> {
    if (
      meta.status !== "active" ||
      meta.is_playing !== 1 ||
      (meta.barrier_active ?? 0) !== 1 ||
      (meta.scheduled_start_at_ms ?? 0) <= nowMs
    ) {
      return false;
    }
    if (meta.current_index < 0 || meta.current_index >= queue.length) {
      this.ctx.storage.sql.exec("UPDATE room_meta SET barrier_active = 0 WHERE id = 1");
      return false;
    }
    const sql = this.ctx.storage.sql;
    const connectedIds = this.connectedParticipantIds();
    if (connectedIds.size === 0) {
      sql.exec("UPDATE room_meta SET barrier_active = 0 WHERE id = 1");
      return false;
    }
    const currentTrack = queue[meta.current_index].track;
    const currentPlaybackVersion = meta.playback_state_version ?? meta.state_version;
    const rows = [
      ...sql.exec<{ participant_id: string; status: string; rtt_ms: number }>(
        "SELECT participant_id, status, rtt_ms FROM ready_barrier WHERE playback_version = ?",
        currentPlaybackVersion,
      ),
    ];
    const barrierByPid = new Map<string, { status: string; rtt_ms: number }>();
    for (const r of rows) {
      barrierByPid.set(r.participant_id, { status: r.status, rtt_ms: r.rtt_ms });
    }
    const participantRows = this.loadParticipantRows();
    const unavailableIds = new Set<string>();
    for (const p of participantRows) {
      if (p.playback_status === "unavailable" && p.status_track_id === currentTrack.id) {
        unavailableIds.add(p.participant_id);
      }
    }

    if (connectedIds.has(meta.host_id) && !unavailableIds.has(meta.host_id) && !barrierByPid.has(meta.host_id)) {
      return false;
    }
    for (const pid of connectedIds) {
      if (unavailableIds.has(pid)) continue;
      if (!barrierByPid.has(pid)) return false;
    }

    const readyParticipantIds: string[] = [];
    let maxRttMs = 0;
    for (const pid of connectedIds) {
      const entry = barrierByPid.get(pid);
      if (entry && entry.status === "ready") {
        readyParticipantIds.push(pid);
        if (entry.rtt_ms > maxRttMs) maxRttMs = entry.rtt_ms;
      }
    }
    const goLeadMs = Math.min(540, Math.max(300, Math.round(maxRttMs * 0.75) + 220));
    const currentScheduled = meta.scheduled_start_at_ms ?? 0;
    const candidateGo = nowMs + goLeadMs;
    const nextScheduled =
      currentScheduled > nowMs ? Math.max(nowMs + 180, Math.min(currentScheduled, candidateGo)) : candidateGo;

    sql.exec(
      `UPDATE room_meta
       SET scheduled_start_at_ms = ?, anchor_server_time_ms = ?, barrier_active = 0, updated_at_ms = ?
       WHERE id = 1`,
      nextScheduled,
      nextScheduled,
      nowMs,
    );
    const updated = this.loadMeta()!;
    await this.syncAlarm(updated, queue);
    this.broadcast({
      type: "PLAYBACK_GO",
      trackId: currentTrack.id,
      playbackStateVersion: currentPlaybackVersion,
      basePositionMs: updated.base_position_ms,
      anchorServerTimeMs: nextScheduled,
      scheduledStartAtMs: nextScheduled,
      playbackRate: updated.playback_rate,
      readyParticipantIds,
      serverTimeMs: nowMs,
    });
    return true;
  }

  private async advanceTrackAutomatically(
    meta: RoomMetaRow,
    queue: QueueItem[],
    now: number,
    actorParticipantId: string,
    requestId?: string,
  ): Promise<void> {
    if (meta.status !== "active" || meta.is_playing !== 1) return;
    if (meta.current_index < 0 || meta.current_index >= queue.length) return;
    const sql = this.ctx.storage.sql;
    const connectedIds = this.connectedParticipantIds();
    const currentPlaybackVersion = meta.playback_state_version ?? meta.state_version;
    const nextPlaybackStateVersion = currentPlaybackVersion + 1;
    const nextStateVersion = meta.state_version + 1;

    if (meta.current_index + 1 < queue.length) {
      const nextIndex = meta.current_index + 1;
      const nextTrack = queue[nextIndex].track;
      const leadMs = connectedIds.size > 1 ? 4_500 : 0;
      const scheduledStartAtMs = leadMs > 0 ? now + leadMs : 0;
      const barrierActive = scheduledStartAtMs > now && connectedIds.size > 1 ? 1 : 0;
      const anchorServerTimeMs = scheduledStartAtMs > 0 ? scheduledStartAtMs : now;
      const commandId = requestId ?? `auto_${generateSecureId(8)}`;
      sql.exec("DELETE FROM skip_votes");
      sql.exec("DELETE FROM ready_barrier");
      sql.exec(
        `UPDATE room_meta
         SET current_index = ?, is_playing = 1, base_position_ms = 0, anchor_server_time_ms = ?,
             scheduled_start_at_ms = ?, barrier_active = ?, playback_state_version = ?, last_command_id = ?,
             state_version = ?, updated_at_ms = ?
         WHERE id = 1`,
        nextIndex,
        anchorServerTimeMs,
        scheduledStartAtMs,
        barrierActive,
        nextPlaybackStateVersion,
        commandId,
        nextStateVersion,
        now,
      );
      const updated = this.loadMeta()!;
      await this.syncAlarm(updated, queue);
      this.broadcast({
        type: "TRACK_CHANGED",
        currentIndex: nextIndex,
        currentTrack: nextTrack,
        playback: this.buildPlayback(updated, connectedIds, []),
        stateVersion: nextStateVersion,
        playbackStateVersion: nextPlaybackStateVersion,
        actorParticipantId,
        reason: "auto",
        serverTimeMs: now,
      }, undefined, requestId);
      return;
    }

    const endedTrack = queue[meta.current_index].track;
    const endPos = endedTrack.durationMs > 0 ? endedTrack.durationMs : meta.base_position_ms;
    const commandId = requestId ?? `end_${generateSecureId(8)}`;
    sql.exec("DELETE FROM ready_barrier");
    sql.exec(
      `UPDATE room_meta
       SET is_playing = 0, base_position_ms = ?, anchor_server_time_ms = ?,
           scheduled_start_at_ms = 0, barrier_active = 0, playback_state_version = ?, last_command_id = ?,
           state_version = ?, updated_at_ms = ?
       WHERE id = 1`,
      endPos,
      now,
      nextPlaybackStateVersion,
      commandId,
      nextStateVersion,
      now,
    );
    const updated = this.loadMeta()!;
    await this.syncAlarm(updated, queue);
    this.broadcast({
      type: "PLAYBACK_UPDATED",
      playback: this.buildPlayback(updated, connectedIds),
      currentIndex: meta.current_index,
      currentTrack: endedTrack,
      stateVersion: nextStateVersion,
      playbackStateVersion: nextPlaybackStateVersion,
      actorParticipantId,
      serverTimeMs: now,
    }, undefined, requestId);
  }

  private sendTo(ws: WebSocket, message: S2CMessage, requestId?: string): void {
    try {
      // Unicast control/snapshot frames never advance room-wide broadcast event_seq.
      ws.send(JSON.stringify(this.wrapEnvelope(message, requestId, false)));
    } catch {
      // Closed socket cleanup occurs on close/error callback.
    }
  }

  private sendError(
    ws: WebSocket,
    code: JamErrorCode,
    message: string,
    meta: RoomMetaRow | null,
    nowMs: number,
    requestId?: string,
  ): void {
    this.sendTo(
      ws,
      {
        type: "ERROR",
        code,
        message,
        ...(meta ? { stateVersion: meta.state_version, queueVersion: meta.queue_version } : {}),
        serverTimeMs: nowMs,
      },
      requestId,
    );
  }

  private broadcast(message: S2CMessage, excludeSocket?: WebSocket, requestId?: string): void {
    const serialized = JSON.stringify(this.wrapEnvelope(message, requestId));
    for (const { ws } of this.activeSockets(excludeSocket)) {
      try {
        ws.send(serialized);
      } catch {
        // Ignore broken pipes; close handler reconciles membership.
      }
    }
  }

  private replaceQueue(queue: QueueItem[]): void {
    const sql = this.ctx.storage.sql;
    sql.exec("DELETE FROM queue_items");
    queue.forEach((item, index) => {
      sql.exec(
        "INSERT INTO queue_items (position, item_id, track_json, added_by_id, added_by_name, added_at_ms) VALUES (?, ?, ?, ?, ?, ?)",
        index,
        item.itemId,
        JSON.stringify(item.track),
        item.addedById,
        item.addedByName,
        item.addedAtMs,
      );
    });
  }

  async createRoom(input: {
    roomCode: string;
    deviceId: string;
    displayName: string;
    maxParticipants?: number;
  }): Promise<DoHttpResult<AuthSessionData>> {
    this.ensureSchema();
    const existing = this.loadMeta();
    if (existing && existing.status === "active") {
      return { ok: false, status: 409, code: "room_exists", message: "Room code collision." };
    }
    if (existing) {
      await this.ctx.storage.deleteAll();
      this.ensureSchema();
    }

    const now = Date.now();
    const participantId = `p_${generateSecureId(12)}`;
    const maxParticipants = Math.max(2, input.maxParticipants ?? this.maxParticipantsDefault);
    const cleanupDeadlineMs = now + this.emptyCleanupMs;
    const sql = this.ctx.storage.sql;

    sql.exec(
      `INSERT INTO room_meta (
        id, room_code, host_id, status, created_at_ms, updated_at_ms, max_participants,
        state_version, queue_version, current_index, is_playing, base_position_ms,
        anchor_server_time_ms, playback_rate, host_grace_deadline_ms, cleanup_deadline_ms
      ) VALUES (1, ?, ?, 'active', ?, ?, ?, 1, 1, -1, 0, 0, ?, 1.0, NULL, ?)`,
      input.roomCode,
      participantId,
      now,
      now,
      maxParticipants,
      now,
      cleanupDeadlineMs,
    );

    sql.exec(
      "INSERT INTO participants (participant_id, device_id, display_name, role, joined_at_ms, last_seen_ms) VALUES (?, ?, ?, 'host', ?, ?)",
      participantId,
      input.deviceId,
      input.displayName,
      now,
      now,
    );

    const meta = this.loadMeta()!;
    await this.syncAlarm(meta);

    const secret = this.secret();
    const pToken = await issueParticipantToken(
      {
        roomCode: input.roomCode,
        participantId,
        deviceId: input.deviceId,
        role: "host",
        ttlSec: this.tokenTtlSec,
        nowMs: now,
      },
      secret,
    );
    const ticket = await issueWsTicket(
      {
        roomCode: input.roomCode,
        participantId,
        deviceId: input.deviceId,
        ttlSec: this.wsTicketTtlSec,
        nowMs: now,
      },
      secret,
    );

    return {
      ok: true,
      data: {
        roomCode: input.roomCode,
        participantId,
        role: "host",
        participantToken: pToken.token,
        expiresAtMs: pToken.expiresAtMs,
        wsTicket: ticket.ticket,
        wsTicketExpiresAtMs: ticket.expiresAtMs,
        snapshot: this.buildSnapshot(now),
      },
    };
  }

  async joinRoom(input: {
    roomCode: string;
    deviceId: string;
    displayName: string;
    bearerToken?: string;
  }): Promise<DoHttpResult<AuthSessionData>> {
    this.ensureSchema();
    const meta = this.loadMeta();
    if (!meta || meta.room_code !== input.roomCode) {
      return { ok: false, status: 404, code: "room_not_found", message: "Room not found." };
    }
    if (meta.status !== "active") {
      return { ok: false, status: 410, code: "room_closed", message: "Room is closed." };
    }

    const now = Date.now();
    const sql = this.ctx.storage.sql;
    const existing = this.findParticipantByDevice(input.deviceId);
    let participantId: string;
    let role: ParticipantRole;

    if (existing) {
      if (!input.bearerToken) {
        return {
          ok: false,
          status: 403,
          code: "forbidden",
          message: "Valid participant bearer token is required to reconnect as an existing device.",
        };
      }
      const verified = await verifyParticipantToken(input.bearerToken, meta.room_code, this.secret(), now);
      if (
        !verified.ok ||
        verified.claims.pid !== existing.participant_id ||
        verified.claims.did !== existing.device_id
      ) {
        return {
          ok: false,
          status: 403,
          code: "forbidden",
          message: "Valid participant bearer token is required to reconnect as an existing device.",
        };
      }
      participantId = existing.participant_id;
      role = existing.role;
      sql.exec(
        "UPDATE participants SET display_name = ?, last_seen_ms = ? WHERE participant_id = ?",
        input.displayName,
        now,
        participantId,
      );
      sql.exec("UPDATE room_meta SET state_version = state_version + 1, updated_at_ms = ? WHERE id = 1", now);
    } else {
      const currentRows = this.loadParticipantRows();
      if (currentRows.length >= meta.max_participants) {
        return {
          ok: false,
          status: 403,
          code: "room_full",
          message: `Room is full (maximum ${meta.max_participants} participants).`,
        };
      }
      participantId = `p_${generateSecureId(12)}`;
      role = "participant";
      sql.exec(
        "INSERT INTO participants (participant_id, device_id, display_name, role, joined_at_ms, last_seen_ms) VALUES (?, ?, ?, 'participant', ?, ?)",
        participantId,
        input.deviceId,
        input.displayName,
        now,
        now,
      );
      sql.exec("UPDATE room_meta SET state_version = state_version + 1, updated_at_ms = ? WHERE id = 1", now);
    }

    const secret = this.secret();
    const pToken = await issueParticipantToken(
      {
        roomCode: meta.room_code,
        participantId,
        deviceId: input.deviceId,
        role,
        ttlSec: this.tokenTtlSec,
        nowMs: now,
      },
      secret,
    );
    const ticket = await issueWsTicket(
      {
        roomCode: meta.room_code,
        participantId,
        deviceId: input.deviceId,
        ttlSec: this.wsTicketTtlSec,
        nowMs: now,
      },
      secret,
    );

    const snapshot = this.buildSnapshot(now);
    const joinedParticipant = snapshot.participants.find((p) => p.participantId === participantId);
    if (joinedParticipant && !existing) {
      this.broadcast({
        type: "PARTICIPANT_JOINED",
        participant: joinedParticipant,
        participants: snapshot.participants,
        stateVersion: snapshot.stateVersion,
        serverTimeMs: now,
      });
    }

    return {
      ok: true,
      data: {
        roomCode: meta.room_code,
        participantId,
        role,
        participantToken: pToken.token,
        expiresAtMs: pToken.expiresAtMs,
        wsTicket: ticket.ticket,
        wsTicketExpiresAtMs: ticket.expiresAtMs,
        snapshot,
      },
    };
  }

  private async authenticateParticipantBearer(
    roomCode: string,
    token: string,
    nowMs: number,
  ): Promise<
    | { ok: true; meta: RoomMetaRow; participant: ParticipantRow }
    | { ok: false; status: number; code: JamErrorCode; message: string }
  > {
    this.ensureSchema();
    const meta = this.loadMeta();
    if (!meta || meta.room_code !== roomCode) {
      return { ok: false, status: 404, code: "room_not_found", message: "Room not found." };
    }
    if (meta.status !== "active") {
      return { ok: false, status: 410, code: "room_closed", message: "Room is closed." };
    }

    const verified = await verifyParticipantToken(token, roomCode, this.secret(), nowMs);
    if (!verified.ok) {
      return {
        ok: false,
        status: 401,
        code: verified.reason === "token_expired" ? "token_expired" : "unauthorized",
        message: verified.reason === "token_expired" ? "Participant token expired." : "Invalid participant token.",
      };
    }

    const participant = this.findParticipantById(verified.claims.pid);
    if (!participant || participant.device_id !== verified.claims.did) {
      return {
        ok: false,
        status: 403,
        code: "forbidden",
        message: "Participant is not a member of this room.",
      };
    }

    return { ok: true, meta, participant };
  }

  async getRoomSnapshot(roomCode: string, bearerToken: string): Promise<DoHttpResult<{ snapshot: RoomSnapshot }>> {
    const now = Date.now();
    const auth = await this.authenticateParticipantBearer(roomCode, bearerToken, now);
    if (!auth.ok) return auth;
    return { ok: true, data: { snapshot: this.buildSnapshot(now) } };
  }

  async issueWsTicketForParticipant(
    roomCode: string,
    bearerToken: string,
  ): Promise<DoHttpResult<{ wsTicket: string; expiresAtMs: number; participantId: string; role: ParticipantRole }>> {
    const now = Date.now();
    const auth = await this.authenticateParticipantBearer(roomCode, bearerToken, now);
    if (!auth.ok) return auth;
    const issued = await issueWsTicket(
      {
        roomCode,
        participantId: auth.participant.participant_id,
        deviceId: auth.participant.device_id,
        ttlSec: this.wsTicketTtlSec,
        nowMs: now,
      },
      this.secret(),
    );
    return {
      ok: true,
      data: {
        wsTicket: issued.ticket,
        expiresAtMs: issued.expiresAtMs,
        participantId: auth.participant.participant_id,
        role: auth.participant.role,
      },
    };
  }

  async leaveRoomHttp(roomCode: string, bearerToken: string): Promise<DoHttpResult<{ left: true }>> {
    const now = Date.now();
    const auth = await this.authenticateParticipantBearer(roomCode, bearerToken, now);
    if (!auth.ok) return auth;
    await this.removeParticipant(auth.participant.participant_id, "left", now);
    return { ok: true, data: { left: true } };
  }

  override async fetch(request: Request): Promise<Response> {
    this.ensureSchema();
    const upgradeHeader = request.headers.get("upgrade");
    if (!upgradeHeader || upgradeHeader.toLowerCase() !== "websocket") {
      return new Response(JSON.stringify({ error: "upgrade_required", message: "Expected Upgrade: websocket." }), {
        status: 426,
        headers: { "Content-Type": "application/json; charset=utf-8" },
      });
    }

    const url = new URL(request.url);
    const segments = url.pathname.replace(/\/+$/, "").split("/");
    const roomCodeFromPath = segments[4] ?? "";
    const meta = this.loadMeta();
    if (!meta || meta.room_code !== roomCodeFromPath) {
      return new Response(JSON.stringify({ error: "room_not_found", message: "Room not found." }), {
        status: 404,
        headers: { "Content-Type": "application/json; charset=utf-8" },
      });
    }
    if (meta.status !== "active") {
      return new Response(JSON.stringify({ error: "room_closed", message: "Room is closed." }), {
        status: 410,
        headers: { "Content-Type": "application/json; charset=utf-8" },
      });
    }

    if (url.searchParams.has("token") || url.searchParams.has("participantToken")) {
      return new Response(
        JSON.stringify({
          error: "forbidden",
          message: "Long-lived participant tokens are forbidden in WebSocket query parameters.",
        }),
        { status: 403, headers: { "Content-Type": "application/json; charset=utf-8" } },
      );
    }

    const authHeader = request.headers.get("authorization");
    const bearer = authHeader?.match(/^Bearer\s+([A-Za-z0-9._-]+)$/i)?.[1] ?? null;
    const ticketHeader = request.headers.get("x-lyra-ticket");
    const ticket = bearer ?? ticketHeader;

    if (!ticket) {
      return new Response(JSON.stringify({ error: "unauthorized", message: "Missing WebSocket ticket." }), {
        status: 401,
        headers: { "Content-Type": "application/json; charset=utf-8" },
      });
    }

    const now = Date.now();
    const verified = await verifyWsTicket(ticket, meta.room_code, this.secret(), now);
    if (!verified.ok) {
      return new Response(
        JSON.stringify({
          error: verified.reason,
          message: verified.reason === "token_expired" ? "WebSocket ticket expired." : "Invalid WebSocket ticket.",
        }),
        { status: 401, headers: { "Content-Type": "application/json; charset=utf-8" } },
      );
    }

    const sql = this.ctx.storage.sql;
    sql.exec("DELETE FROM used_tickets WHERE expires_at_ms <= ?", now);
    const alreadyUsed = [
      ...sql.exec<{ jti: string }>("SELECT jti FROM used_tickets WHERE jti = ?", verified.claims.jti),
    ];
    if (alreadyUsed.length > 0) {
      return new Response(
        JSON.stringify({ error: "unauthorized", message: "WebSocket ticket has already been used." }),
        { status: 401, headers: { "Content-Type": "application/json; charset=utf-8" } },
      );
    }

    const participant = this.findParticipantById(verified.claims.pid);
    if (!participant || participant.device_id !== verified.claims.did) {
      return new Response(
        JSON.stringify({ error: "forbidden", message: "Participant is no longer in this room." }),
        { status: 403, headers: { "Content-Type": "application/json; charset=utf-8" } },
      );
    }

    sql.exec(
      "INSERT INTO used_tickets (jti, expires_at_ms) VALUES (?, ?)",
      verified.claims.jti,
      verified.claims.exp * 1000,
    );

    // Replace any older WebSocket owned by the same participant without emitting disconnect events.
    for (const { ws: oldWs, attachment: oldAtt } of this.activeSockets()) {
      if (oldAtt.participantId === participant.participant_id) {
        oldWs.serializeAttachment({ ...oldAtt, replacedOrRemoved: true });
        try {
          oldWs.close(4001, "Replaced by newer connection");
        } catch {
          // Ignore already closed socket.
        }
      }
    }

    const pair = new WebSocketPair();
    const client = pair[0];
    const server = pair[1];
    this.ctx.acceptWebSocket(server);
    server.serializeAttachment({
      participantId: participant.participant_id,
      deviceId: participant.device_id,
    } satisfies SocketAttachment);

    const isReconnect = now - participant.last_seen_ms > 0 && participant.joined_at_ms !== participant.last_seen_ms;
    sql.exec("UPDATE participants SET last_seen_ms = ?, playback_status = 'ready' WHERE participant_id = ?", now, participant.participant_id);
    const nextGrace = meta.host_id === participant.participant_id ? null : meta.host_grace_deadline_ms;
    sql.exec(
      "UPDATE room_meta SET host_grace_deadline_ms = ?, cleanup_deadline_ms = NULL, updated_at_ms = ? WHERE id = 1",
      nextGrace,
      now,
    );

    const updatedMeta = this.loadMeta()!;
    await this.syncAlarm(updatedMeta);

    const snapshot = this.buildSnapshot(now);
    this.sendTo(server, {
      type: "ROOM_SNAPSHOT",
      room: snapshot,
      selfParticipantId: participant.participant_id,
      serverTimeMs: now,
    });

    const connectedParticipant = snapshot.participants.find((p) => p.participantId === participant.participant_id);
    if (connectedParticipant) {
      if (isReconnect) {
        this.broadcast(
          {
            type: "PARTICIPANT_RECONNECTED",
            participant: connectedParticipant,
            participants: snapshot.participants,
            stateVersion: snapshot.stateVersion,
            serverTimeMs: now,
          },
          server,
        );
      } else {
        this.broadcast(
          {
            type: "PARTICIPANT_JOINED",
            participant: connectedParticipant,
            participants: snapshot.participants,
            stateVersion: snapshot.stateVersion,
            serverTimeMs: now,
          },
          server,
        );
      }
    }

    return new Response(null, { status: 101, webSocket: client });
  }

  override async webSocketMessage(ws: WebSocket, message: string | ArrayBuffer): Promise<void> {
    this.ensureSchema();
    const now = Date.now();
    const att = ws.deserializeAttachment() as SocketAttachment | null;
    if (!att || att.replacedOrRemoved) {
      try {
        ws.close(1000, "Stale socket");
      } catch {}
      return;
    }

    const meta = this.loadMeta();
    if (!meta || meta.status !== "active") {
      this.sendError(ws, "room_closed", "Room is closed.", meta, now);
      try {
        ws.close(4000, "Room closed");
      } catch {}
      return;
    }

    const sender = this.findParticipantById(att.participantId);
    if (!sender) {
      this.sendError(ws, "forbidden", "Participant is not a member of this room.", meta, now);
      ws.serializeAttachment({ ...att, replacedOrRemoved: true });
      try {
        ws.close(4003, "Removed from room");
      } catch {}
      return;
    }

    if (!this.wsLimiter.allow(sender.participant_id, now)) {
      this.sendError(ws, "rate_limited", "Too many WebSocket messages; slow down.", meta, now);
      return;
    }

    if (typeof message !== "string") {
      this.sendError(ws, "invalid_message", "Binary WebSocket frames are not supported.", meta, now);
      return;
    }

    const parsed = parseC2SMessage(message);
    if (!parsed.ok) {
      this.sendError(ws, parsed.code, parsed.message, meta, now);
      return;
    }

    const msg = parsed.value;
    if (msg.type === "PING") {
      this.sendTo(
        ws,
        {
          type: "PONG",
          clientTimeMs: msg.clientTimeMs,
          serverReceiveTimeMs: now,
          serverTimeMs: Date.now(),
        },
        msg.requestId,
      );
      return;
    }

    const sql = this.ctx.storage.sql;
    if (msg.type === "SYNC_REQUEST") {
      sql.exec("UPDATE participants SET last_seen_ms = ? WHERE participant_id = ?", now, sender.participant_id);
      this.sendTo(
        ws,
        {
          type: "SYNC_RESPONSE",
          room: this.buildSnapshot(now),
          selfParticipantId: sender.participant_id,
          ...(msg.clientTimeMs !== undefined ? { clientTimeMs: msg.clientTimeMs } : {}),
          serverReceiveTimeMs: now,
          serverTimeMs: Date.now(),
        },
        msg.requestId,
      );
      if (msg.askHost === true && meta.host_id !== sender.participant_id && meta.is_playing === 1) {
        for (const { ws: targetWs, attachment } of this.activeSockets()) {
          if (attachment.participantId === meta.host_id) {
            this.sendTo(
              targetWs,
              {
                type: "HOST_PUBLISH_ANCHOR_REQUEST",
                requesterId: sender.participant_id,
                serverTimeMs: Date.now(),
              },
              msg.requestId,
            );
            break;
          }
        }
      }
      return;
    }

    if (this.isDuplicateRequest(sender.participant_id, msg.requestId, now)) {
      return;
    }

    switch (msg.type) {
      case "JOIN": {
        if (msg.displayName) {
          sql.exec(
            "UPDATE participants SET display_name = ?, last_seen_ms = ? WHERE participant_id = ?",
            msg.displayName,
            now,
            sender.participant_id,
          );
          sql.exec("UPDATE room_meta SET state_version = state_version + 1, updated_at_ms = ? WHERE id = 1", now);
        } else {
          sql.exec("UPDATE participants SET last_seen_ms = ? WHERE participant_id = ?", now, sender.participant_id);
        }
        const snap = this.buildSnapshot(now);
        this.sendTo(ws, {
          type: "ROOM_SNAPSHOT",
          room: snap,
          selfParticipantId: sender.participant_id,
          serverTimeMs: now,
        });
        if (msg.displayName) {
          const p = snap.participants.find((item) => item.participantId === sender.participant_id);
          if (p) {
            this.broadcast(
              {
                type: "PARTICIPANT_JOINED",
                participant: p,
                participants: snap.participants,
                stateVersion: snap.stateVersion,
                serverTimeMs: now,
              },
              ws,
            );
          }
        }
        return;
      }

      case "PLAY":
      case "PAUSE":
      case "SEEK": {
        if (meta.host_id !== sender.participant_id && sender.role !== "cohost") {
          this.sendError(ws, "host_only", "Only the host or a co-host can control playback.", meta, now, msg.requestId);
          return;
        }
        if (msg.expectedStateVersion !== undefined && msg.expectedStateVersion !== meta.state_version) {
          this.sendError(ws, "stale_state_version", "Playback state version conflict.", meta, now, msg.requestId);
          return;
        }
        const currentPlaybackVersion = meta.playback_state_version ?? meta.state_version;
        if (msg.expectedPlaybackStateVersion !== undefined && msg.expectedPlaybackStateVersion !== currentPlaybackVersion) {
          this.sendError(ws, "stale_state_version", "Playback state version conflict.", meta, now, msg.requestId);
          return;
        }
        const queue = this.loadQueue();
        if (queue.length === 0) {
          this.sendError(ws, "invalid_index", "Cannot control playback on an empty queue.", meta, now, msg.requestId);
          return;
        }
        const nextIndex = meta.current_index >= 0 && meta.current_index < queue.length ? meta.current_index : 0;
        const currentTrack = queue[nextIndex].track;
        const connectedIds = this.connectedParticipantIds();
        let nextPlaying = meta.is_playing === 1;
        let nextPos: number;
        let scheduledStartAtMs = 0;
        let barrierActive = 0;
        if (msg.type === "PLAY") {
          nextPlaying = true;
          nextPos =
            msg.positionMs !== undefined
              ? clampPosition(msg.positionMs, currentTrack)
              : this.computeLivePosition(meta, currentTrack, now);
          const defaultLead = connectedIds.size > 1 ? 1_600 : 0;
          const leadMs = msg.scheduledStartLeadMs !== undefined ? msg.scheduledStartLeadMs : defaultLead;
          scheduledStartAtMs = leadMs > 0 ? now + leadMs : 0;
          barrierActive = scheduledStartAtMs > now && connectedIds.size > 1 ? 1 : 0;
        } else if (msg.type === "PAUSE") {
          nextPlaying = false;
          nextPos =
            msg.positionMs !== undefined
              ? clampPosition(msg.positionMs, currentTrack)
              : this.computeLivePosition(meta, currentTrack, now);
          scheduledStartAtMs = 0;
          barrierActive = 0;
        } else {
          nextPos = clampPosition(msg.positionMs, currentTrack);
          const seekLead = nextPlaying && connectedIds.size > 1 ? 1_500 : 0;
          scheduledStartAtMs = seekLead > 0 ? now + seekLead : 0;
          barrierActive = scheduledStartAtMs > now && connectedIds.size > 1 ? 1 : 0;
        }

        const anchorServerTimeMs = scheduledStartAtMs > 0 ? scheduledStartAtMs : now;
        const nextStateVersion = meta.state_version + 1;
        const nextPlaybackStateVersion = currentPlaybackVersion + 1;
        const commandId = msg.requestId ?? `cmd_${generateSecureId(8)}`;
        sql.exec("DELETE FROM ready_barrier");
        sql.exec(
          `UPDATE room_meta
           SET current_index = ?, is_playing = ?, base_position_ms = ?, anchor_server_time_ms = ?,
               scheduled_start_at_ms = ?, barrier_active = ?, playback_state_version = ?, last_command_id = ?,
               state_version = ?, updated_at_ms = ?
           WHERE id = 1`,
          nextIndex,
          nextPlaying ? 1 : 0,
          nextPos,
          anchorServerTimeMs,
          scheduledStartAtMs,
          barrierActive,
          nextPlaybackStateVersion,
          commandId,
          nextStateVersion,
          now,
        );
        sql.exec("UPDATE participants SET last_seen_ms = ? WHERE participant_id = ?", now, sender.participant_id);
        const updated = this.loadMeta()!;
        await this.syncAlarm(updated, queue);
        this.broadcast({
          type: "PLAYBACK_UPDATED",
          playback: this.buildPlayback(updated, connectedIds),
          currentIndex: nextIndex,
          currentTrack,
          stateVersion: nextStateVersion,
          playbackStateVersion: nextPlaybackStateVersion,
          actorParticipantId: sender.participant_id,
          serverTimeMs: now,
        }, undefined, msg.requestId);
        return;
      }

      case "TRACK_CHANGED": {
        if (meta.host_id !== sender.participant_id && sender.role !== "cohost") {
          this.sendError(ws, "host_only", "Only the host or a co-host can change tracks.", meta, now, msg.requestId);
          return;
        }
        if (msg.expectedStateVersion !== undefined && msg.expectedStateVersion !== meta.state_version) {
          this.sendError(ws, "stale_state_version", "State version conflict.", meta, now, msg.requestId);
          return;
        }
        const currentPlaybackVersion = meta.playback_state_version ?? meta.state_version;
        if (msg.expectedPlaybackStateVersion !== undefined && msg.expectedPlaybackStateVersion !== currentPlaybackVersion) {
          this.sendError(ws, "stale_state_version", "State version conflict.", meta, now, msg.requestId);
          return;
        }
        const queue = this.loadQueue();
        if (msg.currentIndex < 0 || msg.currentIndex >= queue.length) {
          this.sendError(ws, "invalid_index", "Track index out of range.", meta, now, msg.requestId);
          return;
        }
        const currentTrack = queue[msg.currentIndex].track;
        const connectedIds = this.connectedParticipantIds();
        const nextPlaying = msg.isPlaying ?? meta.is_playing === 1;
        const nextPos = clampPosition(msg.positionMs ?? 0, currentTrack);
        const defaultLead = nextPlaying && connectedIds.size > 1 ? 4_500 : 0;
        const leadMs = nextPlaying ? (msg.scheduledStartLeadMs !== undefined ? msg.scheduledStartLeadMs : defaultLead) : 0;
        const scheduledStartAtMs = leadMs > 0 ? now + leadMs : 0;
        const barrierActive = scheduledStartAtMs > now && connectedIds.size > 1 ? 1 : 0;
        const anchorServerTimeMs = scheduledStartAtMs > 0 ? scheduledStartAtMs : now;
        const nextStateVersion = meta.state_version + 1;
        const nextPlaybackStateVersion = currentPlaybackVersion + 1;
        const commandId = msg.requestId ?? `cmd_${generateSecureId(8)}`;
        sql.exec("DELETE FROM skip_votes");
        sql.exec("DELETE FROM ready_barrier");
        sql.exec(
          `UPDATE room_meta
           SET current_index = ?, is_playing = ?, base_position_ms = ?, anchor_server_time_ms = ?,
               scheduled_start_at_ms = ?, barrier_active = ?, playback_state_version = ?, last_command_id = ?,
               state_version = ?, updated_at_ms = ?
           WHERE id = 1`,
          msg.currentIndex,
          nextPlaying ? 1 : 0,
          nextPos,
          anchorServerTimeMs,
          scheduledStartAtMs,
          barrierActive,
          nextPlaybackStateVersion,
          commandId,
          nextStateVersion,
          now,
        );
        sql.exec("UPDATE participants SET last_seen_ms = ? WHERE participant_id = ?", now, sender.participant_id);
        const updated = this.loadMeta()!;
        await this.syncAlarm(updated, queue);
        this.broadcast({
          type: "TRACK_CHANGED",
          currentIndex: msg.currentIndex,
          currentTrack,
          playback: this.buildPlayback(updated, connectedIds, []),
          stateVersion: nextStateVersion,
          playbackStateVersion: nextPlaybackStateVersion,
          actorParticipantId: sender.participant_id,
          reason: "host",
          serverTimeMs: now,
        }, undefined, msg.requestId);
        return;
      }

      case "ADD_TO_QUEUE": {
        if (meta.allow_participant_queue === 0 && meta.host_id !== sender.participant_id && sender.role !== "cohost") {
          this.sendError(ws, "forbidden", "Host has restricted adding tracks to the queue.", meta, now, msg.requestId);
          return;
        }
        if (msg.expectedQueueVersion !== undefined && msg.expectedQueueVersion !== meta.queue_version) {
          this.sendError(ws, "stale_queue_version", "Queue version conflict.", meta, now, msg.requestId);
          return;
        }
        const queue = this.loadQueue();
        if (queue.length + msg.tracks.length > this.maxQueueItems) {
          this.sendError(
            ws,
            "queue_limit_reached",
            `Queue cannot exceed ${this.maxQueueItems} items.`,
            meta,
            now,
            msg.requestId,
          );
          return;
        }
        const newItems: QueueItem[] = msg.tracks.map((track) => ({
          itemId: `q_${generateSecureId(10)}`,
          track,
          addedById: sender.participant_id,
          addedByName: sender.display_name,
          addedAtMs: now,
        }));
        const insertIndex =
          msg.insertNext && meta.current_index >= 0 && meta.current_index < queue.length
            ? meta.current_index + 1
            : queue.length;
        queue.splice(insertIndex, 0, ...newItems);
        this.replaceQueue(queue);

        const nextIndex = meta.current_index === -1 ? 0 : meta.current_index;
        const nextQueueVersion = meta.queue_version + 1;
        const nextStateVersion = meta.state_version + 1;
        sql.exec(
          "UPDATE room_meta SET current_index = ?, queue_version = ?, state_version = ?, updated_at_ms = ? WHERE id = 1",
          nextIndex,
          nextQueueVersion,
          nextStateVersion,
          now,
        );
        sql.exec("UPDATE participants SET last_seen_ms = ? WHERE participant_id = ?", now, sender.participant_id);
        await this.syncAlarm(this.loadMeta()!, queue);
        this.broadcast({
          type: "QUEUE_UPDATED",
          queue,
          currentIndex: nextIndex,
          currentTrack: nextIndex >= 0 ? queue[nextIndex].track : null,
          queueVersion: nextQueueVersion,
          stateVersion: nextStateVersion,
          actorParticipantId: sender.participant_id,
          serverTimeMs: now,
        }, undefined, msg.requestId);
        return;
      }

      case "CLEAR_QUEUE": {
        if (meta.host_id !== sender.participant_id) {
          this.sendError(ws, "host_only", "Only the host can clear the queue.", meta, now, msg.requestId);
          return;
        }
        if (msg.expectedQueueVersion !== undefined && msg.expectedQueueVersion !== meta.queue_version) {
          this.sendError(ws, "stale_queue_version", "Queue version conflict.", meta, now, msg.requestId);
          return;
        }
        this.replaceQueue([]);
        sql.exec("DELETE FROM skip_votes");
        sql.exec("DELETE FROM ready_barrier");
        const nextQueueVersion = meta.queue_version + 1;
        const nextStateVersion = meta.state_version + 1;
        sql.exec(
          `UPDATE room_meta
           SET current_index = -1, is_playing = 0, base_position_ms = 0, anchor_server_time_ms = ?,
               scheduled_start_at_ms = 0, barrier_active = 0,
               queue_version = ?, state_version = ?, updated_at_ms = ?
           WHERE id = 1`,
          now,
          nextQueueVersion,
          nextStateVersion,
          now,
        );
        sql.exec("UPDATE participants SET last_seen_ms = ? WHERE participant_id = ?", now, sender.participant_id);
        await this.syncAlarm(this.loadMeta()!, []);
        this.broadcast({
          type: "QUEUE_CLEARED",
          queueVersion: nextQueueVersion,
          stateVersion: nextStateVersion,
          actorParticipantId: sender.participant_id,
          serverTimeMs: now,
        }, undefined, msg.requestId);
        this.broadcast({
          type: "QUEUE_UPDATED",
          queue: [],
          currentIndex: -1,
          currentTrack: null,
          queueVersion: nextQueueVersion,
          stateVersion: nextStateVersion,
          actorParticipantId: sender.participant_id,
          serverTimeMs: now,
        }, undefined, msg.requestId);
        return;
      }

      case "BUFFERING_STARTED":
      case "BUFFERING_ENDED":
      case "PLAYBACK_UNAVAILABLE": {
        const nextStatus: ParticipantPlaybackStatus =
          msg.type === "BUFFERING_STARTED"
            ? "buffering"
            : msg.type === "PLAYBACK_UNAVAILABLE"
              ? "unavailable"
              : "ready";
        sql.exec(
          "UPDATE participants SET playback_status = ?, status_track_id = ?, last_seen_ms = ? WHERE participant_id = ?",
          nextStatus,
          msg.trackId,
          now,
          sender.participant_id,
        );
        const connectedIds = this.connectedParticipantIds();
        this.broadcast({
          type: "PARTICIPANT_STATUS_UPDATED",
          participantId: sender.participant_id,
          playbackStatus: nextStatus,
          statusTrackId: msg.trackId,
          participants: this.buildParticipants(connectedIds),
          serverTimeMs: now,
        });
        if (msg.type === "PLAYBACK_UNAVAILABLE" && (meta.barrier_active ?? 0) === 1) {
          await this.tryReleaseReadyBarrier(this.loadMeta()!, this.loadQueue(), now);
        }
        return;
      }

      case "PLAYBACK_READY": {
        const currentPlaybackVersion = meta.playback_state_version ?? meta.state_version;
        if (
          meta.is_playing !== 1 ||
          currentPlaybackVersion !== msg.playbackStateVersion ||
          (meta.barrier_active ?? 0) !== 1 ||
          (meta.scheduled_start_at_ms ?? 0) <= now
        ) {
          sql.exec("UPDATE participants SET last_seen_ms = ? WHERE participant_id = ?", now, sender.participant_id);
          return;
        }
        const queue = this.loadQueue();
        if (meta.current_index < 0 || meta.current_index >= queue.length) return;
        const currentTrack = queue[meta.current_index].track;
        if (currentTrack.id !== msg.trackId) return;

        const status = msg.skipped ? "skipped" : "ready";
        const rttMs = msg.rttMs ?? 0;
        sql.exec(
          `INSERT INTO ready_barrier (participant_id, playback_version, status, rtt_ms, reported_at_ms)
           VALUES (?, ?, ?, ?, ?)
           ON CONFLICT(participant_id) DO UPDATE SET
             playback_version = excluded.playback_version,
             status = excluded.status,
             rtt_ms = excluded.rtt_ms,
             reported_at_ms = excluded.reported_at_ms`,
          sender.participant_id,
          currentPlaybackVersion,
          status,
          rttMs,
          now,
        );
        sql.exec(
          "UPDATE participants SET playback_status = 'ready', status_track_id = ?, last_seen_ms = ? WHERE participant_id = ?",
          currentTrack.id,
          now,
          sender.participant_id,
        );
        await this.tryReleaseReadyBarrier(this.loadMeta()!, queue, now);
        return;
      }

      case "TRACK_ENDED_REPORT": {
        if (meta.is_playing !== 1) return;
        const queue = this.loadQueue();
        if (meta.current_index !== msg.trackIndex || meta.current_index < 0 || meta.current_index >= queue.length) {
          return;
        }
        const currentTrack = queue[meta.current_index].track;
        if (currentTrack.id !== msg.trackId) {
          return;
        }
        const livePos = this.computeLivePosition(meta, currentTrack, now);
        if (meta.host_id !== sender.participant_id && currentTrack.durationMs > 0 && livePos < currentTrack.durationMs - 2_000) {
          return;
        }
        sql.exec("UPDATE participants SET last_seen_ms = ? WHERE participant_id = ?", now, sender.participant_id);
        await this.advanceTrackAutomatically(meta, queue, now, sender.participant_id, msg.requestId);
        return;
      }

      case "HOST_SYNC_BEACON": {
        if (meta.host_id !== sender.participant_id) {
          this.sendError(ws, "host_only", "Only the host can publish playback anchors.", meta, now, msg.requestId);
          return;
        }
        const currentPlaybackVersion = meta.playback_state_version ?? meta.state_version;
        if (
          (msg.expectedPlaybackStateVersion !== undefined &&
            msg.expectedPlaybackStateVersion !== currentPlaybackVersion) ||
          meta.is_playing !== 1 ||
          (meta.scheduled_start_at_ms ?? 0) > now
        ) {
          return;
        }
        const queue = this.loadQueue();
        if (meta.current_index < 0 || meta.current_index >= queue.length) {
          return;
        }
        const currentTrack = queue[meta.current_index].track;
        if (currentTrack.id !== msg.trackId) {
          return;
        }
        const clampedPos = clampPosition(msg.positionMs, currentTrack);
        const oneWayLatencyMs = msg.oneWayLatencyMs ?? 0;
        const anchorServerTimeMs =
          msg.hostServerTimeMs !== undefined && Math.abs(now - msg.hostServerTimeMs) <= 2_500
            ? Math.min(now, Math.max(0, now - 2_000, msg.hostServerTimeMs))
            : Math.max(0, now - oneWayLatencyMs);
        sql.exec(
          `UPDATE room_meta
           SET base_position_ms = ?, anchor_server_time_ms = ?, scheduled_start_at_ms = 0, barrier_active = 0, updated_at_ms = ?
           WHERE id = 1`,
          clampedPos,
          anchorServerTimeMs,
          now,
        );
        sql.exec("UPDATE participants SET last_seen_ms = ? WHERE participant_id = ?", now, sender.participant_id);
        await this.syncAlarm(this.loadMeta()!, queue);
        this.broadcast({
          type: "PLAYBACK_ANCHOR_SYNC",
          trackId: currentTrack.id,
          basePositionMs: clampedPos,
          anchorServerTimeMs,
          playbackRate: meta.playback_rate ?? 1,
          playbackStateVersion: currentPlaybackVersion,
          serverTimeMs: now,
        }, undefined, msg.requestId);
        return;
      }

      case "UPDATE_PERMISSIONS": {
        if (meta.host_id !== sender.participant_id) {
          this.sendError(ws, "host_only", "Only the host can update room permissions.", meta, now, msg.requestId);
          return;
        }
        if (msg.expectedStateVersion !== undefined && msg.expectedStateVersion !== meta.state_version) {
          this.sendError(ws, "stale_state_version", "State version conflict.", meta, now, msg.requestId);
          return;
        }
        const allowQueue = msg.allowParticipantQueue ?? (meta.allow_participant_queue !== 0);
        const allowSkip = false;
        const nextStateVersion = meta.state_version + 1;
        sql.exec(
          `UPDATE room_meta
           SET allow_participant_queue = ?, allow_participant_skip = ?, state_version = ?, updated_at_ms = ?
           WHERE id = 1`,
          allowQueue ? 1 : 0,
          allowSkip ? 1 : 0,
          nextStateVersion,
          now,
        );
        const permissions: RoomPermissions = {
          allowParticipantQueue: allowQueue,
          allowParticipantSkip: allowSkip,
        };
        this.broadcast({
          type: "PERMISSIONS_UPDATED",
          permissions,
          stateVersion: nextStateVersion,
          actorParticipantId: sender.participant_id,
          serverTimeMs: now,
        }, undefined, msg.requestId);
        return;
      }

      case "REMOVE_FROM_QUEUE": {
        if (meta.host_id !== sender.participant_id && sender.role !== "cohost") {
          this.sendError(ws, "host_only", "Only the host or a co-host can edit the queue.", meta, now, msg.requestId);
          return;
        }
        if (msg.expectedQueueVersion !== undefined && msg.expectedQueueVersion !== meta.queue_version) {
          this.sendError(ws, "stale_queue_version", "Queue version conflict.", meta, now, msg.requestId);
          return;
        }
        const queue = this.loadQueue();
        const removedIdx = queue.findIndex((item) => item.itemId === msg.itemId);
        if (removedIdx === -1) {
          this.sendError(ws, "target_not_found", "Queue item not found.", meta, now, msg.requestId);
          return;
        }
        queue.splice(removedIdx, 1);
        this.replaceQueue(queue);

        let nextIndex = meta.current_index;
        let nextPlaying = meta.is_playing === 1;
        let nextPos = meta.base_position_ms;
        let nextAnchor = meta.anchor_server_time_ms;
        let trackChanged = false;

        if (removedIdx < meta.current_index) {
          nextIndex = meta.current_index - 1;
        } else if (removedIdx === meta.current_index) {
          trackChanged = true;
          sql.exec("DELETE FROM skip_votes");
          nextPos = 0;
          nextAnchor = now;
          if (removedIdx < queue.length) {
            nextIndex = removedIdx;
          } else {
            nextIndex = -1;
            nextPlaying = false;
          }
        }

        const nextQueueVersion = meta.queue_version + 1;
        const nextStateVersion = meta.state_version + 1;
        if (trackChanged) {
          sql.exec("DELETE FROM ready_barrier");
        }
        sql.exec(
          `UPDATE room_meta
           SET current_index = ?, is_playing = ?, base_position_ms = ?, anchor_server_time_ms = ?,
               scheduled_start_at_ms = CASE WHEN ? = 1 THEN 0 ELSE scheduled_start_at_ms END,
               barrier_active = CASE WHEN ? = 1 THEN 0 ELSE barrier_active END,
               queue_version = ?, state_version = ?, updated_at_ms = ?
           WHERE id = 1`,
          nextIndex,
          nextPlaying ? 1 : 0,
          nextPos,
          nextAnchor,
          trackChanged ? 1 : 0,
          trackChanged ? 1 : 0,
          nextQueueVersion,
          nextStateVersion,
          now,
        );
        sql.exec("UPDATE participants SET last_seen_ms = ? WHERE participant_id = ?", now, sender.participant_id);
        const currentTrack = nextIndex >= 0 && nextIndex < queue.length ? queue[nextIndex].track : null;
        await this.syncAlarm(this.loadMeta()!, queue);

        this.broadcast({
          type: "QUEUE_UPDATED",
          queue,
          currentIndex: nextIndex,
          currentTrack,
          queueVersion: nextQueueVersion,
          stateVersion: nextStateVersion,
          actorParticipantId: sender.participant_id,
          serverTimeMs: now,
        }, undefined, msg.requestId);

        if (trackChanged) {
          const updated = this.loadMeta()!;
          const connectedIds = this.connectedParticipantIds();
          this.broadcast({
            type: "TRACK_CHANGED",
            currentIndex: nextIndex,
            currentTrack,
            playback: this.buildPlayback(updated, connectedIds, []),
            stateVersion: nextStateVersion,
            actorParticipantId: sender.participant_id,
            reason: "queue_removed",
            serverTimeMs: now,
          }, undefined, msg.requestId);
        }
        return;
      }

      case "REORDER_QUEUE": {
        if (meta.host_id !== sender.participant_id && sender.role !== "cohost") {
          this.sendError(ws, "host_only", "Only the host or a co-host can edit the queue.", meta, now, msg.requestId);
          return;
        }
        if (msg.expectedQueueVersion !== undefined && msg.expectedQueueVersion !== meta.queue_version) {
          this.sendError(ws, "stale_queue_version", "Queue version conflict.", meta, now, msg.requestId);
          return;
        }
        const queue = this.loadQueue();
        if (msg.fromIndex >= queue.length || msg.toIndex >= queue.length) {
          this.sendError(ws, "invalid_index", "Reorder index out of range.", meta, now, msg.requestId);
          return;
        }
        const playingItemId = meta.current_index >= 0 && meta.current_index < queue.length ? queue[meta.current_index].itemId : null;
        if (msg.fromIndex !== msg.toIndex) {
          const [moved] = queue.splice(msg.fromIndex, 1);
          queue.splice(msg.toIndex, 0, moved);
          this.replaceQueue(queue);
        }
        const nextIndex = playingItemId ? queue.findIndex((item) => item.itemId === playingItemId) : meta.current_index;
        const nextQueueVersion = meta.queue_version + 1;
        const nextStateVersion = meta.state_version + 1;
        sql.exec(
          "UPDATE room_meta SET current_index = ?, queue_version = ?, state_version = ?, updated_at_ms = ? WHERE id = 1",
          nextIndex,
          nextQueueVersion,
          nextStateVersion,
          now,
        );
        sql.exec("UPDATE participants SET last_seen_ms = ? WHERE participant_id = ?", now, sender.participant_id);
        await this.syncAlarm(this.loadMeta()!, queue);
        this.broadcast({
          type: "QUEUE_UPDATED",
          queue,
          currentIndex: nextIndex,
          currentTrack: nextIndex >= 0 ? queue[nextIndex].track : null,
          queueVersion: nextQueueVersion,
          stateVersion: nextStateVersion,
          actorParticipantId: sender.participant_id,
          serverTimeMs: now,
        }, undefined, msg.requestId);
        return;
      }

      case "VOTE_SKIP": {
        if (meta.host_id !== sender.participant_id && sender.role !== "cohost") {
          this.sendError(ws, "host_only", "Only the host or a co-host can skip the current track.", meta, now, msg.requestId);
          return;
        }
        if (msg.expectedStateVersion !== undefined && msg.expectedStateVersion !== meta.state_version) {
          this.sendError(ws, "stale_state_version", "State version conflict.", meta, now, msg.requestId);
          return;
        }
        const queue = this.loadQueue();
        if (meta.current_index < 0 || meta.current_index >= queue.length) {
          this.sendError(ws, "invalid_index", "No active track to skip.", meta, now, msg.requestId);
          return;
        }
        if (msg.trackIndex !== undefined && msg.trackIndex !== meta.current_index) {
          this.sendError(ws, "stale_state_version", "Track changed before skip vote applied.", meta, now, msg.requestId);
          return;
        }

        await this.advanceTrackAutomatically(meta, queue, now, sender.participant_id, msg.requestId);
        return;
      }

      case "TRANSFER_HOST": {
        if (meta.host_id !== sender.participant_id) {
          this.sendError(ws, "host_only", "Only the host can transfer host ownership.", meta, now, msg.requestId);
          return;
        }
        if (msg.expectedStateVersion !== undefined && msg.expectedStateVersion !== meta.state_version) {
          this.sendError(ws, "stale_state_version", "State version conflict.", meta, now, msg.requestId);
          return;
        }
        if (msg.targetParticipantId === sender.participant_id) {
          this.sendError(ws, "invalid_message", "Target participant is already the host.", meta, now, msg.requestId);
          return;
        }
        const target = this.findParticipantById(msg.targetParticipantId);
        if (!target) {
          this.sendError(ws, "target_not_found", "Target participant not found.", meta, now, msg.requestId);
          return;
        }
        const connectedIds = this.connectedParticipantIds();
        if (!connectedIds.has(target.participant_id)) {
          this.sendError(ws, "target_not_found", "Target participant must be connected to become host.", meta, now, msg.requestId);
          return;
        }

        const nextStateVersion = meta.state_version + 1;
        sql.exec("UPDATE participants SET role = 'participant' WHERE participant_id = ?", sender.participant_id);
        sql.exec("UPDATE participants SET role = 'host', last_seen_ms = ? WHERE participant_id = ?", now, target.participant_id);
        sql.exec(
          "UPDATE room_meta SET host_id = ?, host_grace_deadline_ms = NULL, state_version = ?, updated_at_ms = ? WHERE id = 1",
          target.participant_id,
          nextStateVersion,
          now,
        );
        await this.syncAlarm(this.loadMeta()!);
        this.broadcast({
          type: "HOST_CHANGED",
          previousHostId: sender.participant_id,
          hostId: target.participant_id,
          participants: this.buildParticipants(connectedIds),
          reason: "transfer",
          stateVersion: nextStateVersion,
          hostGraceDeadlineMs: null,
          serverTimeMs: now,
        }, undefined, msg.requestId);
        return;
      }

      case "SET_COHOST": {
        if (meta.host_id !== sender.participant_id) {
          this.sendError(ws, "host_only", "Only the host can manage co-hosts.", meta, now, msg.requestId);
          return;
        }
        if (msg.expectedStateVersion !== undefined && msg.expectedStateVersion !== meta.state_version) {
          this.sendError(ws, "stale_state_version", "State version conflict.", meta, now, msg.requestId);
          return;
        }
        if (msg.targetParticipantId === sender.participant_id) {
          this.sendError(ws, "invalid_message", "The host cannot change their own role.", meta, now, msg.requestId);
          return;
        }
        const target = this.findParticipantById(msg.targetParticipantId);
        if (!target) {
          this.sendError(ws, "target_not_found", "Participant not found.", meta, now, msg.requestId);
          return;
        }
        const role: ParticipantRole = msg.enabled ? "cohost" : "participant";
        if (target.role === role) return;
        const nextStateVersion = meta.state_version + 1;
        sql.exec("UPDATE participants SET role = ?, last_seen_ms = ? WHERE participant_id = ?", role, now, target.participant_id);
        sql.exec("UPDATE room_meta SET state_version = ?, updated_at_ms = ? WHERE id = 1", nextStateVersion, now);
        const participants = this.buildParticipants(this.connectedParticipantIds());
        this.broadcast({
          type: "PARTICIPANT_ROLE_UPDATED",
          targetParticipantId: target.participant_id,
          role,
          participants,
          stateVersion: nextStateVersion,
          serverTimeMs: now,
        }, undefined, msg.requestId);
        return;
      }

      case "KICK_PARTICIPANT": {
        if (meta.host_id !== sender.participant_id) {
          this.sendError(ws, "host_only", "Only the host can kick participants.", meta, now, msg.requestId);
          return;
        }
        if (msg.expectedStateVersion !== undefined && msg.expectedStateVersion !== meta.state_version) {
          this.sendError(ws, "stale_state_version", "State version conflict.", meta, now, msg.requestId);
          return;
        }
        if (msg.targetParticipantId === sender.participant_id) {
          this.sendError(ws, "invalid_message", "Host cannot kick themselves.", meta, now, msg.requestId);
          return;
        }
        const target = this.findParticipantById(msg.targetParticipantId);
        if (!target) {
          this.sendError(ws, "target_not_found", "Target participant not found.", meta, now, msg.requestId);
          return;
        }
        await this.removeParticipant(target.participant_id, "kicked", now);
        return;
      }

      case "CLOSE_ROOM": {
        if (meta.host_id !== sender.participant_id) {
          this.sendError(ws, "host_only", "Only the host can close the room.", meta, now, msg.requestId);
          return;
        }
        sql.exec("UPDATE room_meta SET status = 'closed', updated_at_ms = ? WHERE id = 1", now);
        this.broadcast({
          type: "ROOM_CLOSED",
          roomCode: meta.room_code,
          reason: "host_closed",
          serverTimeMs: now,
        }, undefined, msg.requestId);
        for (const { ws: roomSocket, attachment } of this.activeSockets()) {
          roomSocket.serializeAttachment({ ...attachment, replacedOrRemoved: true });
          try {
            roomSocket.close(1000, "Jam closed by host");
          } catch {}
        }
        await this.ctx.storage.deleteAll();
        return;
      }

      case "LEAVE_ROOM": {
        await this.removeParticipant(sender.participant_id, "left", now);
        return;
      }
    }
  }

  private async removeParticipant(
    participantId: string,
    reason: "left" | "kicked",
    nowMs: number,
  ): Promise<void> {
    const meta = this.loadMeta();
    if (!meta || meta.status !== "active") return;
    const sql = this.ctx.storage.sql;

    for (const { ws, attachment } of this.activeSockets()) {
      if (attachment.participantId === participantId) {
        if (reason === "kicked") {
          this.sendError(ws, "forbidden", "You have been removed from the room.", meta, nowMs);
        }
        ws.serializeAttachment({ ...attachment, replacedOrRemoved: true });
        try {
          ws.close(reason === "kicked" ? 4003 : 1000, reason === "kicked" ? "Kicked by host" : "Left room");
        } catch {}
      }
    }

    sql.exec("DELETE FROM skip_votes WHERE participant_id = ?", participantId);
    sql.exec("DELETE FROM ready_barrier WHERE participant_id = ?", participantId);
    sql.exec("DELETE FROM participants WHERE participant_id = ?", participantId);

    const connectedIds = this.connectedParticipantIds();
    const isEmpty = connectedIds.size === 0;
    let nextStateVersion = meta.state_version + 1;
    let nextHostId = meta.host_id;
    let promotedHostId: string | null = null;
    const previousHostId = meta.host_id;

    if (meta.host_id === participantId) {
      const candidate = this.loadParticipantRows().find((row) => connectedIds.has(row.participant_id));
      if (candidate) {
        promotedHostId = candidate.participant_id;
        nextHostId = candidate.participant_id;
        sql.exec("UPDATE participants SET role = 'host' WHERE participant_id = ?", promotedHostId);
      }
    }

    const nextCleanupDeadline = isEmpty ? nowMs + this.emptyCleanupMs : null;
    sql.exec(
      `UPDATE room_meta
       SET host_id = ?, host_grace_deadline_ms = NULL, cleanup_deadline_ms = ?,
           state_version = ?, updated_at_ms = ?
       WHERE id = 1`,
      nextHostId,
      nextCleanupDeadline,
      nextStateVersion,
      nowMs,
    );

    await this.syncAlarm(this.loadMeta()!);
    const participants = this.buildParticipants(connectedIds);

    this.broadcast({
      type: "PARTICIPANT_LEFT",
      participantId,
      reason,
      participants,
      stateVersion: nextStateVersion,
      hostGraceDeadlineMs: null,
      cleanupDeadlineMs: nextCleanupDeadline,
      serverTimeMs: nowMs,
    });

    if (promotedHostId) {
      nextStateVersion += 1;
      sql.exec("UPDATE room_meta SET state_version = ? WHERE id = 1", nextStateVersion);
      this.broadcast({
        type: "HOST_CHANGED",
        previousHostId,
        hostId: promotedHostId,
        participants: this.buildParticipants(connectedIds),
        reason: "transfer",
        stateVersion: nextStateVersion,
        hostGraceDeadlineMs: null,
        serverTimeMs: nowMs,
      });
    }
    if ((meta.barrier_active ?? 0) === 1) {
      await this.tryReleaseReadyBarrier(this.loadMeta()!, this.loadQueue(), nowMs);
    }
  }

  private async handleSocketClosed(ws: WebSocket): Promise<void> {
    this.ensureSchema();
    const att = ws.deserializeAttachment() as SocketAttachment | null;
    if (!att || att.replacedOrRemoved) return;
    ws.serializeAttachment({ ...att, replacedOrRemoved: true });

    const meta = this.loadMeta();
    if (!meta || meta.status !== "active") return;
    const now = Date.now();
    const sql = this.ctx.storage.sql;

    const connectedIds = this.connectedParticipantIds(ws);
    if (connectedIds.has(att.participantId)) {
      return;
    }

    sql.exec("DELETE FROM skip_votes WHERE participant_id = ?", att.participantId);
    sql.exec("DELETE FROM ready_barrier WHERE participant_id = ?", att.participantId);

    const isEmpty = connectedIds.size === 0;
    const nextCleanupDeadline = isEmpty ? now + this.emptyCleanupMs : null;
    let nextGraceDeadline = meta.host_grace_deadline_ms;

    if (isEmpty) {
      nextGraceDeadline = null;
    } else if (att.participantId === meta.host_id && nextGraceDeadline === null) {
      nextGraceDeadline = now + this.hostGraceMs;
    }

    const nextStateVersion = meta.state_version + 1;
    sql.exec(
      `UPDATE room_meta
       SET host_grace_deadline_ms = ?, cleanup_deadline_ms = ?, state_version = ?, updated_at_ms = ?
       WHERE id = 1`,
      nextGraceDeadline,
      nextCleanupDeadline,
      nextStateVersion,
      now,
    );

    await this.syncAlarm(this.loadMeta()!);
    this.broadcast(
      {
        type: "PARTICIPANT_LEFT",
        participantId: att.participantId,
        reason: "disconnected",
        participants: this.buildParticipants(connectedIds),
        stateVersion: nextStateVersion,
        hostGraceDeadlineMs: nextGraceDeadline,
        cleanupDeadlineMs: nextCleanupDeadline,
        serverTimeMs: now,
      },
      ws,
    );
    if ((meta.barrier_active ?? 0) === 1) {
      await this.tryReleaseReadyBarrier(this.loadMeta()!, this.loadQueue(), now);
    }
  }

  override async webSocketClose(ws: WebSocket): Promise<void> {
    await this.handleSocketClosed(ws);
  }

  override async webSocketError(ws: WebSocket): Promise<void> {
    await this.handleSocketClosed(ws);
  }

  override async alarm(): Promise<void> {
    this.ensureSchema();
    let meta = this.loadMeta();
    if (!meta || meta.status !== "active") return;

    const now = Date.now();
    const sql = this.ctx.storage.sql;
    const connectedIds = this.connectedParticipantIds();
    const initialQueue = this.loadQueue();
    const initialTrackEndAtMs = this.computeTrackEndDeadlineMs(meta, initialQueue);

    const graceDueOrEarliest =
      meta.host_grace_deadline_ms !== null &&
      (now >= meta.host_grace_deadline_ms ||
        initialTrackEndAtMs === null ||
        meta.host_grace_deadline_ms <= initialTrackEndAtMs);

    if (graceDueOrEarliest && meta.host_grace_deadline_ms !== null) {
      if (!connectedIds.has(meta.host_id)) {
        const candidate = this.loadParticipantRows().find((row) => connectedIds.has(row.participant_id));
        if (candidate) {
          const previousHostId = meta.host_id;
          const nextStateVersion = meta.state_version + 1;
          sql.exec("UPDATE participants SET role = 'participant' WHERE participant_id = ?", previousHostId);
          sql.exec("UPDATE participants SET role = 'host', last_seen_ms = ? WHERE participant_id = ?", now, candidate.participant_id);
          sql.exec(
            `UPDATE room_meta
             SET host_id = ?, host_grace_deadline_ms = NULL, cleanup_deadline_ms = NULL,
                 state_version = ?, updated_at_ms = ?
             WHERE id = 1`,
            candidate.participant_id,
            nextStateVersion,
            now,
          );
          this.broadcast({
            type: "HOST_CHANGED",
            previousHostId,
            hostId: candidate.participant_id,
            participants: this.buildParticipants(connectedIds),
            reason: "grace_expired",
            stateVersion: nextStateVersion,
            hostGraceDeadlineMs: null,
            serverTimeMs: now,
          });
          meta = this.loadMeta()!;
          if (initialTrackEndAtMs !== null && now >= initialTrackEndAtMs - 250) {
            await this.advanceTrackAutomatically(meta, initialQueue, now, "system");
            return;
          }
          await this.syncAlarm(meta, initialQueue);
          return;
        }
      }
      // Clear expired grace if host already returned or no connected candidates remain.
      const fallbackCleanup = connectedIds.size === 0 ? now + this.emptyCleanupMs : null;
      sql.exec(
        "UPDATE room_meta SET host_grace_deadline_ms = NULL, cleanup_deadline_ms = ?, updated_at_ms = ? WHERE id = 1",
        fallbackCleanup,
        now,
      );
      meta = this.loadMeta()!;
      if (initialTrackEndAtMs !== null && now >= initialTrackEndAtMs - 250) {
        await this.advanceTrackAutomatically(meta, initialQueue, now, "system");
        return;
      }
      await this.syncAlarm(meta, initialQueue);
      return;
    }

    const cleanupDueOrEarliest =
      meta.cleanup_deadline_ms !== null &&
      connectedIds.size === 0 &&
      (now >= meta.cleanup_deadline_ms ||
        initialTrackEndAtMs === null ||
        meta.cleanup_deadline_ms <= initialTrackEndAtMs);

    if (cleanupDueOrEarliest && meta.cleanup_deadline_ms !== null && connectedIds.size === 0) {
      sql.exec("UPDATE room_meta SET status = 'closed', updated_at_ms = ? WHERE id = 1", now);
      this.broadcast({
        type: "ROOM_CLOSED",
        roomCode: meta.room_code,
        reason: "empty_expired",
        serverTimeMs: now,
      });
      await this.ctx.storage.deleteAll();
      return;
    }

    if (initialTrackEndAtMs !== null) {
      await this.advanceTrackAutomatically(meta, initialQueue, now, "system");
      return;
    }

    await this.syncAlarm(meta, initialQueue);
  }
}
