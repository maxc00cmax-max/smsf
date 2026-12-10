"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const adminAuth = require("../src/adminAuth.js");

// Minimal stand-in for the Firestore surface these helpers touch.
function fakeDb() {
  const docs = new Map();
  function refFor(path) {
    return {
      async get() {
        const value = docs.get(path);
        return { exists: Boolean(value), data: () => value };
      },
      async set(data) {
        docs.set(path, data);
      },
      async delete() {
        docs.delete(path);
      }
    };
  }
  return {
    docs,
    collection(name) {
      return { doc: (id) => refFor(`${name}/${id}`) };
    }
  };
}

const TOKEN = "ADMSHIELD-TEST-ONLY-TOKEN-1234";
const SECRET = adminAuth.buildHmacSecret({ token: TOKEN });

test("the secret never contains the token itself", () => {
  assert.equal(SECRET.includes(TOKEN), false);
  assert.equal(SECRET.includes(adminAuth.normalizeAdminToken(TOKEN)), false);
  assert.match(SECRET, /^[0-9a-f]{64}:[0-9a-f]{64}$/);
});

test("the right token verifies and a wrong one does not", () => {
  assert.equal(adminAuth.verifyAdminToken({ secret: SECRET, token: TOKEN }).ok, true);
  assert.equal(adminAuth.verifyAdminToken({ secret: SECRET, token: `${TOKEN}9` }).ok, false);
  assert.equal(adminAuth.verifyAdminToken({ secret: SECRET, token: "" }).reason, "token_missing");
});

test("dashes, spacing and Arabic digits do not change the answer", () => {
  const secret = adminAuth.buildHmacSecret({ token: "ADM-2026-0042" });
  assert.equal(adminAuth.verifyAdminToken({ secret, token: "adm20260042" }).ok, true);
  assert.equal(adminAuth.verifyAdminToken({ secret, token: "ADM 2026 0042" }).ok, true);
  assert.equal(adminAuth.verifyAdminToken({ secret, token: "ADM-٢٠٢٦-٠٠٤٢" }).ok, true);
});

test("a missing or malformed secret refuses instead of allowing", () => {
  assert.equal(adminAuth.verifyAdminToken({ secret: "", token: TOKEN }).reason, "verifier_missing");
  assert.equal(adminAuth.verifyAdminToken({ secret: "nonsense", token: TOKEN }).reason, "verifier_missing");
  assert.equal(
    adminAuth.verifyAdminToken({ secret: `${"a".repeat(64)}:${"b".repeat(64)}`, token: TOKEN }).reason,
    "token_mismatch",
    "a well formed secret for a different token must not allow the request"
  );
  assert.equal(adminAuth.parseHmacSecret("nonsense"), null);
  assert.equal(adminAuth.parseHmacSecret(`${"a".repeat(63)}:${"b".repeat(64)}`), null);
});

test("the tag is bound to the key, not only to the token", () => {
  const mine = adminAuth.buildHmacSecret({ token: TOKEN, keyHex: "22".repeat(32) });
  const other = adminAuth.buildHmacSecret({ token: TOKEN, keyHex: "11".repeat(32) });
  const swapped = `${mine.split(":")[0]}:${other.split(":")[1]}`;
  assert.equal(adminAuth.verifyAdminToken({ secret: mine, token: TOKEN }).ok, true);
  assert.equal(adminAuth.verifyAdminToken({ secret: swapped, token: TOKEN }).ok, false);
});

test("a session verifies until it expires and then stops", async () => {
  const db = fakeDb();
  const now = 1_700_000_000_000;
  const created = await adminAuth.createSession({ db, nowMs: now });
  assert.equal(await adminAuth.verifySession({ db, session: created.session, nowMs: now + 1000 }), true);
  assert.equal(
    await adminAuth.verifySession({ db, session: created.session, nowMs: created.expiresAtMs + 1 }),
    false
  );
  assert.equal(created.expiresAtMs, now + adminAuth.SESSION_TTL_MS);
});

test("the session store keeps a hash, not the session itself", async () => {
  const db = fakeDb();
  const created = await adminAuth.createSession({ db });
  assert.equal([...db.docs.keys()].some((key) => key.includes(created.session)), false);
  assert.equal(db.docs.size, 1);
});

test("an unknown or malformed session is refused", async () => {
  const db = fakeDb();
  assert.equal(await adminAuth.verifySession({ db, session: "x".repeat(43) }), false);
  assert.equal(await adminAuth.verifySession({ db, session: "" }), false);
  assert.equal(await adminAuth.verifySession({ db, session: null }), false);
});

test("a revoked session stops working", async () => {
  const db = fakeDb();
  const created = await adminAuth.createSession({ db });
  await adminAuth.revokeSession({ db, session: created.session });
  assert.equal(await adminAuth.verifySession({ db, session: created.session }), false);
});

test("one caller is throttled after repeated failures without touching another", async () => {
  const db = fakeDb();
  const now = 1_700_000_000_000;
  for (let i = 0; i < adminAuth.MAX_FAILURES_PER_WINDOW; i++) {
    assert.equal((await adminAuth.checkThrottle({ db, source: "1.2.3.4", nowMs: now })).blocked, false);
    await adminAuth.recordFailure({ db, source: "1.2.3.4", nowMs: now });
  }
  const blocked = await adminAuth.checkThrottle({ db, source: "1.2.3.4", nowMs: now + 1000 });
  assert.equal(blocked.blocked, true);
  assert.ok(blocked.retryAfterMs > 0);
  assert.equal((await adminAuth.checkThrottle({ db, source: "5.6.7.8", nowMs: now + 1000 })).blocked, false);
});

test("the throttle window expires and a success clears it", async () => {
  const db = fakeDb();
  const now = 1_700_000_000_000;
  for (let i = 0; i < adminAuth.MAX_FAILURES_PER_WINDOW; i++) {
    await adminAuth.recordFailure({ db, source: "1.2.3.4", nowMs: now });
  }
  assert.equal(
    (await adminAuth.checkThrottle({ db, source: "1.2.3.4", nowMs: now + adminAuth.FAILURE_WINDOW_MS + 1 })).blocked,
    false
  );
  await adminAuth.clearFailures({ db, source: "1.2.3.4" });
  assert.equal((await adminAuth.checkThrottle({ db, source: "1.2.3.4", nowMs: now })).blocked, false);
});

test("the normalized token is the same shape the app will send", () => {
  assert.equal(adminAuth.normalizeAdminToken("  adm-shield 12٣4 \u200f"), "ADMSHIELD1234");
  assert.equal(adminAuth.normalizeAdminToken("ADM\u2013SHIELD\u20141234"), "ADMSHIELD1234");
});
