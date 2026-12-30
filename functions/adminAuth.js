"use strict";

// Admin authentication for the licensing API.
//
// The app used to prove it was the admin by signing every request with the ECDSA private key
// baked into the build. That key is gone from the app, so admin requests now carry a short-lived
// session instead: the admin types the Master Admin Token once, the server checks it against a
// PBKDF2 verifier held in Secret Manager (ADMIN_TOKEN_VERIFIER), and hands back a session id that
// expires in 30 minutes. A leaked build holds nothing reusable: no key, no ciphertext, no session.

const crypto = require("node:crypto");

const VERIFIER_PREFIX = "pbkdf2";
const DEFAULT_ITERATIONS = 210_000;
const MIN_ITERATIONS = 100_000;
const MAX_ITERATIONS = 2_000_000;
const SESSION_TTL_MS = 30 * 60_000;
const SESSION_COLLECTION = "admin_sessions";
const THROTTLE_COLLECTION = "admin_auth_throttle";
const FAILURE_WINDOW_MS = 10 * 60_000;
const MAX_FAILURES_PER_WINDOW = 10;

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

function hashToken({ token, saltHex, iterations }) {
  return crypto.pbkdf2Sync(String(token), Buffer.from(saltHex, "hex"), iterations, 32, "sha256");
}

// "pbkdf2$<iterations>$<saltHex>$<hashHex>" — the only thing the server needs to keep.
function buildVerifier({ token, iterations = DEFAULT_ITERATIONS, saltHex }) {
  const salt = saltHex ? Buffer.from(saltHex, "hex") : crypto.randomBytes(16);
  const hash = hashToken({ token: normalizeAdminToken(token), saltHex: salt.toString("hex"), iterations });
  return `${VERIFIER_PREFIX}$${iterations}$${salt.toString("hex")}$${hash.toString("hex")}`;
}

function parseVerifier(raw) {
  const parts = String(raw || "").trim().split("$");
  if (parts.length !== 4 || parts[0] !== VERIFIER_PREFIX) return null;
  const iterations = Number(parts[1]);
  if (!Number.isInteger(iterations) || iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS) return null;
  if (!/^[0-9a-f]{32,128}$/.test(parts[2])) return null;
  if (!/^[0-9a-f]{64}$/.test(parts[3])) return null;
  return { iterations, saltHex: parts[2], hashHex: parts[3] };
}

function verifyAdminToken({ verifier, token }) {
  const parsed = parseVerifier(verifier);
  if (!parsed) return { ok: false, reason: "verifier_missing" };
  const candidate = normalizeAdminToken(token);
  if (candidate.length < 8 || candidate.length > 256) return { ok: false, reason: "token_missing" };
  const actual = hashToken({ token: candidate, saltHex: parsed.saltHex, iterations: parsed.iterations });
  const expected = Buffer.from(parsed.hashHex, "hex");
  if (actual.length !== expected.length) return { ok: false, reason: "token_mismatch" };
  return crypto.timingSafeEqual(actual, expected) ? { ok: true } : { ok: false, reason: "token_mismatch" };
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
  const ref = db.collection(THROTTLE_COLLECTION).doc(throttleDocId(source));
  const apply = async (reader, writer) => {
    const snap = await reader(ref);
    const data = snap && snap.exists ? snap.data() || {} : {};
    const windowStartMs = Number(data.windowStartMs || 0);
    const withinWindow = nowMs - windowStartMs <= FAILURE_WINDOW_MS;
    const failures = withinWindow ? Number(data.failures || 0) + 1 : 1;
    await writer(ref, {
      windowStartMs: withinWindow ? windowStartMs : nowMs,
      failures,
      expireAt: new Date(nowMs + 2 * FAILURE_WINDOW_MS)
    });
    return failures;
  };
  if (typeof db.runTransaction === "function") {
    return db.runTransaction((tx) => apply((r) => tx.get(r), (r, d) => tx.set(r, d)));
  }
  return apply((r) => r.get(), (r, d) => r.set(d));
}

async function clearFailures({ db, source }) {
  await db.collection(THROTTLE_COLLECTION).doc(throttleDocId(source)).delete();
}

module.exports = {
  DEFAULT_ITERATIONS,
  MIN_ITERATIONS,
  SESSION_TTL_MS,
  SESSION_COLLECTION,
  THROTTLE_COLLECTION,
  FAILURE_WINDOW_MS,
  MAX_FAILURES_PER_WINDOW,
  normalizeAdminToken,
  hashToken,
  buildVerifier,
  parseVerifier,
  verifyAdminToken,
  createSession,
  verifySession,
  revokeSession,
  checkThrottle,
  recordFailure,
  clearFailures
};
