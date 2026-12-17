import type { LiveCounter } from "./index.ts";
import type { JamLimiter } from "./jam/limiter.ts";
import type { JamRoom } from "./jam/room.ts";

export interface Env {
  LIVE: DurableObjectNamespace<LiveCounter>;
  JAM_ROOMS: DurableObjectNamespace<JamRoom>;
  JAM_LIMITER: DurableObjectNamespace<JamLimiter>;

  PRESENCE_INTERVAL_SEC?: string;
  PRESENCE_GRACE_SEC?: string;
  PRESENCE_MAX_ENTRIES?: string;
  PRESENCE_PINGS_PER_MINUTE?: string;
  PRESENCE_RATE_LIMIT_MAX_IPS?: string;
  ALLOWED_ORIGINS?: string;
  HASH_SECRET?: string;

  /** Disabled by default for LYRA; set to "true" only if legacy stats must be served. */
  ENABLE_LEGACY_PRESENCE?: string;

  /** HMAC-SHA256 secret used to sign Jam participant tokens and WS tickets. */
  JAM_TOKEN_SECRET?: string;
  /** Must remain unset/"false" in production. Allows ephemeral CSPRNG secret in local dev/tests. */
  ALLOW_EPHEMERAL_DEV_SECRET?: string;

  JAM_MAX_PARTICIPANTS?: string;
  JAM_MAX_QUEUE_ITEMS?: string;
  JAM_HOST_GRACE_MS?: string;
  JAM_EMPTY_CLEANUP_MS?: string;
  JAM_TOKEN_TTL_SEC?: string;
  JAM_WS_TICKET_TTL_SEC?: string;
  JAM_CREATE_PER_MINUTE?: string;
  JAM_JOIN_PER_MINUTE?: string;
  JAM_WS_MSG_PER_10SEC?: string;
}
