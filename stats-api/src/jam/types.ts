export const PROTOCOL_VERSION = 2;
export const ROOM_CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
export const ROOM_CODE_LENGTH = 6;
export const MAX_WS_MESSAGE_BYTES = 16_384;
export const MAX_HTTP_BODY_BYTES = 16_384;
export const MAX_QUEUE_ITEMS = 200;
export const MAX_ADD_TRACKS_BATCH = 50;

export type TrackSource = "spotify" | "youtube_music" | "local" | "addon";
export type ParticipantRole = "host" | "cohost" | "participant";
export type ParticipantPlaybackStatus = "ready" | "buffering" | "unavailable";
export type RoomStatus = "active" | "closed";

export interface JamTrack {
  id: string;
  source: TrackSource;
  title: string;
  artist: string;
  album?: string;
  durationMs: number;
  artworkUrl?: string;
}

export interface QueueItem {
  itemId: string;
  track: JamTrack;
  addedById: string;
  addedByName: string;
  addedAtMs: number;
}

export interface Participant {
  participantId: string;
  displayName: string;
  role: ParticipantRole;
  connected: boolean;
  joinedAtMs: number;
  lastSeenMs: number;
  playbackStatus?: ParticipantPlaybackStatus;
  statusTrackId?: string;
}

export interface RoomPermissions {
  allowParticipantQueue: boolean;
  allowParticipantSkip: boolean;
}

export interface PlaybackState {
  isPlaying: boolean;
  basePositionMs: number;
  anchorServerTimeMs: number;
  playbackRate: number;
  scheduledStartAtMs: number;
  barrierActive?: boolean;
  playbackStateVersion: number;
  playbackCommandId?: string;
  skipVotes: string[];
  skipVotesRequired: number;
}

export interface RoomLifecycle {
  status: RoomStatus;
  createdAtMs: number;
  updatedAtMs: number;
  hostGraceDeadlineMs: number | null;
  cleanupDeadlineMs: number | null;
  maxParticipants: number;
}

export interface RoomSnapshot {
  protocolVersion?: number;
  roomCode: string;
  hostId: string;
  participants: Participant[];
  currentTrack: JamTrack | null;
  playback: PlaybackState;
  queue: QueueItem[];
  currentIndex: number;
  stateVersion: number;
  playbackStateVersion?: number;
  queueVersion: number;
  seq?: number;
  serverTimeMs: number;
  permissions?: RoomPermissions;
  lifecycle: RoomLifecycle;
}

export type C2SMessage =
  | { type: "JOIN"; displayName?: string; requestId?: string }
  | { type: "PING"; clientTimeMs: number; requestId?: string }
  | { type: "SYNC_REQUEST"; clientTimeMs?: number; askHost?: boolean; requestId?: string }
  | {
      type: "PLAY";
      positionMs?: number;
      scheduledStartLeadMs?: number;
      expectedStateVersion?: number;
      expectedPlaybackStateVersion?: number;
      requestId?: string;
    }
  | {
      type: "PAUSE";
      positionMs?: number;
      expectedStateVersion?: number;
      expectedPlaybackStateVersion?: number;
      requestId?: string;
    }
  | {
      type: "SEEK";
      positionMs: number;
      expectedStateVersion?: number;
      expectedPlaybackStateVersion?: number;
      requestId?: string;
    }
  | {
      type: "TRACK_CHANGED";
      currentIndex: number;
      positionMs?: number;
      isPlaying?: boolean;
      scheduledStartLeadMs?: number;
      expectedStateVersion?: number;
      expectedPlaybackStateVersion?: number;
      requestId?: string;
    }
  | {
      type: "ADD_TO_QUEUE";
      tracks: JamTrack[];
      insertNext?: boolean;
      expectedQueueVersion?: number;
      requestId?: string;
    }
  | {
      type: "REMOVE_FROM_QUEUE";
      itemId: string;
      expectedQueueVersion?: number;
      requestId?: string;
    }
  | {
      type: "REORDER_QUEUE";
      fromIndex: number;
      toIndex: number;
      expectedQueueVersion?: number;
      requestId?: string;
    }
  | {
      type: "CLEAR_QUEUE";
      expectedQueueVersion?: number;
      requestId?: string;
    }
  | { type: "VOTE_SKIP"; trackIndex?: number; expectedStateVersion?: number; requestId?: string }
  | { type: "TRACK_ENDED_REPORT"; trackIndex: number; trackId: string; requestId?: string }
  | { type: "BUFFERING_STARTED"; trackId: string; requestId?: string }
  | { type: "BUFFERING_ENDED"; trackId: string; positionMs?: number; requestId?: string }
  | {
      type: "PLAYBACK_READY";
      trackId: string;
      playbackStateVersion: number;
      positionMs?: number;
      skipped?: boolean;
      rttMs?: number;
      requestId?: string;
    }
  | {
      type: "HOST_SYNC_BEACON";
      trackId: string;
      positionMs: number;
      oneWayLatencyMs?: number;
      hostServerTimeMs?: number;
      expectedPlaybackStateVersion?: number;
      requestId?: string;
    }
  | { type: "PLAYBACK_UNAVAILABLE"; trackId: string; reason?: string; requestId?: string }
  | {
      type: "UPDATE_PERMISSIONS";
      allowParticipantQueue?: boolean;
      allowParticipantSkip?: boolean;
      expectedStateVersion?: number;
      requestId?: string;
    }
  | { type: "CLOSE_ROOM"; requestId?: string }
  | {
      type: "TRANSFER_HOST";
      targetParticipantId: string;
      expectedStateVersion?: number;
      requestId?: string;
    }
  | {
      type: "SET_COHOST";
      targetParticipantId: string;
      enabled: boolean;
      expectedStateVersion?: number;
      requestId?: string;
    }
  | {
      type: "KICK_PARTICIPANT";
      targetParticipantId: string;
      expectedStateVersion?: number;
      requestId?: string;
    }
  | { type: "LEAVE_ROOM"; requestId?: string };

export type JamErrorCode =
  | "invalid_json"
  | "payload_too_large"
  | "invalid_message"
  | "unauthorized"
  | "forbidden"
  | "host_only"
  | "room_not_found"
  | "room_closed"
  | "room_full"
  | "stale_state_version"
  | "stale_queue_version"
  | "invalid_track"
  | "invalid_index"
  | "queue_limit_reached"
  | "rate_limited"
  | "target_not_found"
  | "token_expired";

export interface S2CEnvelope {
  protocolVersion?: number;
  sessionId?: string;
  seq?: number;
  requestId?: string;
}

export type S2CMessage = S2CEnvelope & (
  | {
      type: "ROOM_SNAPSHOT";
      room: RoomSnapshot;
      selfParticipantId: string;
      serverTimeMs: number;
    }
  | {
      type: "SYNC_RESPONSE";
      room: RoomSnapshot;
      selfParticipantId: string;
      clientTimeMs?: number;
      serverReceiveTimeMs?: number;
      serverTimeMs: number;
    }
  | {
      type: "PARTICIPANT_JOINED";
      participant: Participant;
      participants: Participant[];
      stateVersion: number;
      serverTimeMs: number;
    }
  | {
      type: "PARTICIPANT_RECONNECTED";
      participant: Participant;
      participants: Participant[];
      stateVersion: number;
      serverTimeMs: number;
    }
  | {
      type: "PARTICIPANT_LEFT";
      participantId: string;
      reason: "left" | "disconnected" | "kicked" | "grace_expired";
      participants: Participant[];
      stateVersion: number;
      hostGraceDeadlineMs: number | null;
      cleanupDeadlineMs: number | null;
      serverTimeMs: number;
    }
  | {
      type: "PARTICIPANT_STATUS_UPDATED";
      participantId: string;
      playbackStatus: ParticipantPlaybackStatus;
      statusTrackId?: string;
      participants: Participant[];
      serverTimeMs: number;
    }
  | {
      type: "PARTICIPANT_ROLE_UPDATED";
      targetParticipantId: string;
      role: ParticipantRole;
      participants: Participant[];
      stateVersion: number;
      serverTimeMs: number;
    }
  | {
      type: "PLAYBACK_UPDATED";
      playback: PlaybackState;
      currentIndex: number;
      currentTrack: JamTrack | null;
      stateVersion: number;
      playbackStateVersion?: number;
      actorParticipantId: string;
      serverTimeMs: number;
    }
  | {
      type: "PLAYBACK_ANCHOR_SYNC";
      trackId: string;
      basePositionMs: number;
      anchorServerTimeMs: number;
      playbackRate: number;
      playbackStateVersion: number;
      serverTimeMs: number;
    }
  | {
      type: "PLAYBACK_GO";
      trackId: string;
      playbackStateVersion: number;
      basePositionMs: number;
      anchorServerTimeMs: number;
      scheduledStartAtMs: number;
      playbackRate: number;
      readyParticipantIds: string[];
      serverTimeMs: number;
    }
  | {
      type: "TRACK_CHANGED";
      currentIndex: number;
      currentTrack: JamTrack | null;
      playback: PlaybackState;
      stateVersion: number;
      playbackStateVersion?: number;
      actorParticipantId: string;
      reason: "host" | "vote_skip" | "queue_removed" | "auto";
      serverTimeMs: number;
    }
  | {
      type: "QUEUE_UPDATED";
      queue: QueueItem[];
      currentIndex: number;
      currentTrack: JamTrack | null;
      queueVersion: number;
      stateVersion: number;
      actorParticipantId: string;
      serverTimeMs: number;
    }
  | {
      type: "QUEUE_CLEARED";
      queueVersion: number;
      stateVersion: number;
      actorParticipantId: string;
      serverTimeMs: number;
    }
  | {
      type: "PERMISSIONS_UPDATED";
      permissions: RoomPermissions;
      stateVersion: number;
      actorParticipantId: string;
      serverTimeMs: number;
    }
  | {
      type: "PONG";
      clientTimeMs: number;
      serverReceiveTimeMs?: number;
      serverTimeMs: number;
    }
  | {
      type: "HOST_PUBLISH_ANCHOR_REQUEST";
      requesterId: string;
      serverTimeMs: number;
    }
  | {
      type: "HOST_CHANGED";
      previousHostId: string;
      hostId: string;
      participants: Participant[];
      reason: "transfer" | "grace_expired";
      stateVersion: number;
      hostGraceDeadlineMs: null;
      serverTimeMs: number;
    }
  | {
      type: "ERROR";
      code: JamErrorCode;
      message: string;
      stateVersion?: number;
      queueVersion?: number;
      serverTimeMs: number;
    }
  | {
      type: "ROOM_CLOSED";
      roomCode: string;
      reason: "empty_expired" | "host_closed";
      serverTimeMs: number;
    }
);
