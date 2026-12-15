import type { Firestore } from 'firebase-admin/firestore';
import { Timestamp } from 'firebase-admin/firestore';

export interface RateLimit { max: number; windowSeconds: number }

export const LIMITS = {
  sosCreate: { max: 5, windowSeconds: 3600 },
  donorSearch: { max: 20, windowSeconds: 3600 },
  donorContact: { max: 5, windowSeconds: 86400 },
  dataExport: { max: 3, windowSeconds: 86400 },
} satisfies Record<string, RateLimit>;

/**
 * Sliding-window counter stored in a server-only collection. Returns true if
 * the action is allowed and records it.
 */
export async function consumeRateLimit(
  db: Firestore, uid: string, action: keyof typeof LIMITS, now = Date.now(),
): Promise<boolean> {
  const limit = LIMITS[action];
  const ref = db.doc(`rateLimits/${uid}_${action}`);
  return db.runTransaction(async (tx) => {
    const snap = await tx.get(ref);
    const windowStart = now - limit.windowSeconds * 1000;
    const hits: number[] = ((snap.get('hits') as number[] | undefined) ?? []).filter((t) => t > windowStart);
    if (hits.length >= limit.max) return false;
    hits.push(now);
    tx.set(ref, { hits, expireAt: Timestamp.fromMillis(now + limit.windowSeconds * 1000) });
    return true;
  });
}
