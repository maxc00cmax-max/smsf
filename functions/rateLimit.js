"use strict";

// Fixed-window request limiting for the public (unauthenticated) licence endpoints.
//
// Every public route costs Firestore reads, and two of them also call Telegram. Without a
// limit, one caller with a script can turn the shop's backend into a bill and a rate-limited
// Telegram bot. The counter is deliberately approximate: a read then an increment can lose a
// concurrent increment, which is fine for abuse control (it is not billing) and costs one
// document read and one write instead of a transaction round trip.
//
// A limiter failure must never take the API down: if Firestore is slow or unhappy the request
// is allowed through, because the route's own licence and session checks are the real gate.

const crypto = require("node:crypto");

const COLLECTION = "api_rate_limits";
const DEFAULT_WINDOW_MS = 60_000;
const DEFAULT_LIMIT = 60;

function bucketDocId({ scope, source, nowMs, windowMs }) {
  const windowIndex = Math.floor(nowMs / windowMs);
  return crypto
    .createHash("sha256")
    .update(`${scope}|${source}|${windowIndex}`, "utf8")
    .digest("hex");
}

function retryAfterMs(nowMs, windowMs) {
  return windowMs - (nowMs % windowMs);
}

async function consume({
  db,
  scope,
  source,
  nowMs = Date.now(),
  limit = DEFAULT_LIMIT,
  windowMs = DEFAULT_WINDOW_MS
}) {
  const allowedResult = { allowed: true, retryAfterMs: 0, remaining: limit };
  if (!db || !scope) return allowedResult;
  const ref = db.collection(COLLECTION).doc(
    bucketDocId({ scope, source: source || "unknown", nowMs, windowMs })
  );
  try {
    const snap = await ref.get();
    const used = snap && snap.exists ? Number((snap.data() || {}).count || 0) : 0;
    if (used >= limit) {
      return { allowed: false, retryAfterMs: retryAfterMs(nowMs, windowMs), remaining: 0 };
    }
    await ref.set(
      {
        scope: String(scope),
        count: used + 1,
        windowStartMs: nowMs - (nowMs % windowMs),
        expireAt: new Date(nowMs - (nowMs % windowMs) + 2 * windowMs)
      },
      { merge: true }
    );
    return { allowed: true, retryAfterMs: 0, remaining: Math.max(0, limit - used - 1) };
  } catch {
    // Never fail closed on the limiter itself; the route still authenticates its caller.
    return allowedResult;
  }
}

module.exports = {
  COLLECTION,
  DEFAULT_WINDOW_MS,
  DEFAULT_LIMIT,
  bucketDocId,
  retryAfterMs,
  consume
};
