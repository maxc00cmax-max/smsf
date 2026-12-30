"use strict";

// Admin authentication for the licensing API.
//
// The app used to prove it was the admin by signing every request with the ECDSA private key
// baked into the build. That key is gone from the app, so admin requests now carry a short-lived
// session instead: the admin types the Master Admin Token once, the server checks it, and hands
// back a session id that expires in 30 minutes. A leaked build holds nothing reusable: no key,
// no ciphertext, no session.
//
// The check is HMAC-SHA256, not PBKDF2. The admin token is a long random string, not a password
// a person chose, so there is no dictionary to slow down and no benefit in a work factor; what
// matters is that the server stores no copy of the token and that the comparison is constant
// time. The secret holds the key and the expected tag together, as "<keyHex>:<tagHex>", so the
// two can never be deployed out of step with each other. Rotating the token means replacing the
// one secret.

const crypto = require("node:crypto");

const SESSION_TTL_MS = 30 * 60_000;
const SESSION_COLLECTION = "admin_sessions";
const THROTTLE_COLLECTION = "admin_auth_throttle";
const FAILURE_WINDOW_MS = 10 * 60_000;
const MAX_FAILURES_PER_WINDOW = 10;
const HEX_32_BYTES = /^[0-9a-f]{64}$/;

// The admin token is typed by hand on a phone, so it is compared in one canonical shape:
// uppercase A-Z0-9 with Arabic-Indic digits mapped and every dash, space or invisible mark
// dropped. The app sends the same shape, so pasting the token with or without dashes works.
function normalizeAdminToken(raw) {
  const text = String(raw || "");
  let out = "";
  for (const ch of text) {
    const code = ch.codePointAt(0);
    if (code >= 0x0660 && code <= 0x0669) {
      out += String.fromCharCode(0x30 + (code - 0x0660));
    } else if (code >= 0x06f0 && code <= 0x06f9) {
      out += String.fromCharCode(0x30 + (code - 0x06f0));
    } else if (/[A-Za-z0-9]/.test(ch)) {
      out += ch.toUpperCase();
    }
  }
  return out;
}

function tagFor({ key, token }) {
  return crypto.createHmac("sha256", key).update(normalizeAdminToken(token), "utf8").digest();
}

// "keyHex:tagHex" - the only thing the server needs to keep.
function buildHmacSecret({ token, keyHex }) {
  const key = keyHex ? Buffer.from(keyHex, "hex") : crypto.randomBytes(32);
  const tag = tagFor({ key, token });
  return `${key.toString("hex")}:${tag.toString("hex")}`;
}

function parseHmacSecret(raw) {
  const parts = String(raw || "").trim().split(":");
  if (parts.length !== 2) return null;
  if (!HEX_32_BYTES.test(parts[0]) || !HEX_32_BYTES.test(parts[1])) return null;
  return { key: Buffer.from(parts[0], "hex"), tag: Buffer.from(parts[1], "hex") };
}

function verifyAdminToken({ secret, token }) {
  const parsed = parseHmacSecret(secret);
  if (!parsed) return { ok: false, reason: "verifier_missing" };
  const candidate = normalizeAdminToken(token);
  if (candidate.length < 8 || candidate.length > 256) return { ok: false, reason: "token_missing" };
  const actual = tagFor({ key: parsed.key, token: candidate });
  if (actual.length !== parsed.tag.length) return { ok: false, reason: "token_mismatch" };
  return crypto.timingSafeEqual(actual, parsed.tag) ? { ok: true } : { ok: false, reason: "token_mismatch" };
}

function sessionDocId(session) {
  return crypto.createHash("sha256").update(String(session), "utf8").digest("hex");
}

async function createSession({ db, nowMs = Date.now(), ttlMs = SESSION_TTL_MS, randomBytes = crypto.randomBytes }) {
  const session = randomBytes(32).toString("base64url");
  const expiresAtMs = nowMs + ttlMs;
  await db.collection(SESSION_COLLECTION).doc(sessionDocId(session)).set({
    createdAtMs: nowMs,
    expiresAtMs,
    expireAt: new Date(expiresAtMs)
  });
  return { session, expiresAtMs };
}

async function verifySession({ db, session, nowMs = Date.now() }) {
  const value = typeof session === "string" ? session.trim() : "";
  if (value.length < 20 || value.length > 128) return false;
  const snap = await db.collection(SESSION_COLLECTION).doc(sessionDocId(value)).get();
  if (!snap || !snap.exists) return false;
  const data = snap.data() || {};
  return Number(data.expiresAtMs) > nowMs;
}

async function revokeSession({ db, session }) {
  const value = typeof session === "string" ? session.trim() : "";
  if (!value) return;
  await db.collection(SESSION_COLLECTION).doc(sessionDocId(value)).delete();
}

// Per-source throttle so a stranger with the URL cannot sit there guessing tokens, and cannot
// lock the real admin out either: the counter is keyed by the caller, not globally.
function throttleDocId(source) {
  return crypto.createHash("sha256").update(`throttle|${String(source || "unknown")}`, "utf8").digest("hex");
}

async function checkThrottle({ db, source, nowMs = Date.now() }) {
  const snap = await db.collection(THROTTLE_COLLECTION).doc(throttleDocId(source)).get();
  if (!snap || !snap.exists) return { blocked: false, retryAfterMs: 0 };
  const data = snap.data() || {};
  const windowStartMs = Number(data.windowStartMs || 0);
  if (nowMs - windowStartMs > FAILURE_WINDOW_MS) return { blocked: false, retryAfterMs: 0 };
  const failures = Number(data.failures || 0);
  if (failures < MAX_FAILURES_PER_WINDOW) return { blocked: false, retryAfterMs: 0 };
  return { blocked: true, retryAfterMs: FAILURE_WINDOW_MS - (nowMs - windowStartMs) };
}

async function recordFailure({ db, source, nowMs = Date.now() }) {
  const id = throttleDocId(source);
  if (typeof db.incrementThrottleFailure === "function") {
    return db.incrementThrottleFailure(THROTTLE_COLLECTION, id, nowMs, FAILURE_WINDOW_MS);
  }
  const ref = db.collection(THROTTLE_COLLECTION).doc(id);
  const snap = await ref.get();
  const data = snap && snap.exists ? snap.data() || {} : {};
  const windowStartMs = Number(data.windowStartMs || 0);
  const withinWindow = nowMs - windowStartMs <= FAILURE_WINDOW_MS;
  const failures = withinWindow ? Number(data.failures || 0) + 1 : 1;
  await ref.set({
    windowStartMs: withinWindow ? windowStartMs : nowMs,
    failures,
    expireAt: new Date(nowMs + 2 * FAILURE_WINDOW_MS)
  });
  return failures;
}

async function clearFailures({ db, source }) {
  await db.collection(THROTTLE_COLLECTION).doc(throttleDocId(source)).delete();
}

module.exports = {
  SESSION_TTL_MS,
  SESSION_COLLECTION,
  THROTTLE_COLLECTION,
  FAILURE_WINDOW_MS,
  MAX_FAILURES_PER_WINDOW,
  normalizeAdminToken,
  tagFor,
  buildHmacSecret,
  parseHmacSecret,
  verifyAdminToken,
  createSession,
  verifySession,
  revokeSession,
  checkThrottle,
  recordFailure,
  clearFailures
};
