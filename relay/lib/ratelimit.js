'use strict';

/**
 * Fixed-window counters held in memory.
 *
 * Deliberately simple: the point is to blunt brute-force against reader tokens
 * and to cap the damage a stolen device secret can do, not to meter traffic.
 * A restart clears the counters, which is acceptable for both goals.
 */
class RateLimiter {
  constructor() {
    this.buckets = new Map();
  }

  /**
   * @returns {{allowed: boolean, remaining: number, resetIn: number}}
   */
  check(key, limit, windowSeconds) {
    const now = Date.now();
    const windowMs = windowSeconds * 1000;
    let bucket = this.buckets.get(key);

    if (!bucket || bucket.resetAt <= now) {
      bucket = { count: 0, resetAt: now + windowMs };
      this.buckets.set(key, bucket);
    }

    bucket.count += 1;
    const resetIn = Math.ceil((bucket.resetAt - now) / 1000);

    return {
      allowed: bucket.count <= limit,
      remaining: Math.max(0, limit - bucket.count),
      resetIn,
    };
  }

  /** Drop expired buckets so a flood of unique IPs can't grow this forever. */
  sweep() {
    const now = Date.now();
    for (const [key, bucket] of this.buckets) {
      if (bucket.resetAt <= now) this.buckets.delete(key);
    }
  }
}

module.exports = { RateLimiter };
