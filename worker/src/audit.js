"use strict";

// Who changed what, on the server, for the actions that move money-adjacent state:
// issuing a licence, revoking one, rebinding a bot, changing the support button, opening an
// admin session. The app never reads this collection; it exists so that "a licence appeared
// for a shop nobody sold one to" has an answer.
//
// The actor is a truncated hash of the session id, never the session itself and never the
// admin token: the log must be useless to whoever steals it.

const crypto = require("node:crypto");

const COLLECTION = "audit_log";
const ACTOR_PREFIX_LENGTH = 12;
const MAX_ACTION = 64;
const MAX_TARGET = 128;
const RETENTION_MS = 180 * 24 * 60 * 60 * 1000;

function actorFingerprint(session) {
  const value = typeof session === "string" ? session.trim() : "";
  if (!value) return "";
  return crypto
    .createHash("sha256")
    .update(`audit-actor|${value}`, "utf8")
    .digest("hex")
    .slice(0, ACTOR_PREFIX_LENGTH);
}

function buildEntry({ action, session, source, target, detail, nowMs }) {
  return {
    action: String(action || "").trim().slice(0, MAX_ACTION),
    atMs: nowMs,
    actor: actorFingerprint(session),
    source: String(source || "").slice(0, 64),
    target: String(target || "").slice(0, MAX_TARGET),
    detail: detail && typeof detail === "object" ? detail : {},
    expireAt: new Date(nowMs + RETENTION_MS)
  };
}

async function record({ db, action, session, source, target, detail, nowMs = Date.now() }) {
  const entry = buildEntry({ action, session, source, target, detail, nowMs });
  if (!db || !entry.action) return entry;
  try {
    await db
      .collection(COLLECTION)
      .doc(crypto.randomBytes(12).toString("hex"))
      .set(entry);
  } catch {
    // An audit write failure must not fail the operator's action; the action itself is
    // already committed by the time this runs, so throwing here would report a false failure.
  }
  return entry;
}

module.exports = {
  COLLECTION,
  ACTOR_PREFIX_LENGTH,
  RETENTION_MS,
  actorFingerprint,
  buildEntry,
  record
};
