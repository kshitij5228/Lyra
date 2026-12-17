import { DurableObject } from "cloudflare:workers";
import type { Env } from "../env.ts";
import { RateLimiter } from "../tracker.ts";

function parsePositiveInt(raw: string | undefined, fallback: number): number {
  const n = Number.parseInt(raw ?? "", 10);
  return Number.isFinite(n) && n > 0 ? n : fallback;
}

/**
 * Per-IP Durable Object rate limiter for HTTP Jam room creation and join endpoints.
 * Holds sliding/fixed minute counters in DO memory so Cloudflare Workers isolates
 * enforce consistent per-IP limits without SQLite row write overhead.
 */
export class JamLimiter extends DurableObject<Env> {
  private readonly createLimiter: RateLimiter;
  private readonly joinLimiter: RateLimiter;

  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
    this.createLimiter = new RateLimiter(60_000, parsePositiveInt(env.JAM_CREATE_PER_MINUTE, 10), 1_000);
    this.joinLimiter = new RateLimiter(60_000, parsePositiveInt(env.JAM_JOIN_PER_MINUTE, 30), 1_000);
  }

  async consumeCreate(key: string): Promise<boolean> {
    return this.createLimiter.allow(key, Date.now());
  }

  async consumeJoin(key: string): Promise<boolean> {
    return this.joinLimiter.allow(key, Date.now());
  }
}
