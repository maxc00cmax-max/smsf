"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const adminAuth = require("./adminAuth.js");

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
const FAST = 100_000;

test("the verifier never contains the token itself", () => {
  const verifier = adminAuth.buildVerifier({ token: TOKEN, iterations: FAST });
  assert.ok(verifier.startsWith("pbkdf2$"));
  assert.equal(verifier.includes(TOKEN), false);
  assert.equal(verifier.includes(adminAuth.normalizeAdminToken(TOKEN)), false);
});

test("the right token verifies and a wrong one does not", () => {
  const verifier = adminAuth.buildVerifier({ token: TOKEN, iterations: FAST });
  assert.equal(adminAuth.verifyAdminToken({ verifier, token: TOKEN }).ok, true);
  assert.equal(adminAuth.verifyAdminToken({ verifier, token: `${TOKEN}9` }).ok, false);
  assert.equal(adminAuth.verifyAdminToken({ verifier, token: "" }).reason, "token_missing");
});

test("dashes, spacing and Arabic digits do not change the answer", () => {
  const verifier = adminAuth.buildVerifier({ token: "ADM-2026-0042", iterations: FAST });
  assert.equal(adminAuth.verifyAdminToken({ verifier, token: "adm20260042" }).ok, true);
  assert.equal(adminAuth.verifyAdminToken({ verifier, token: "ADM 2026 0042" }).ok, true);
  assert.equal(adminAuth.verifyAdminToken({ verifier, token: "ADM-٢٠٢٦-٠٠٤٢" }).ok, true);
});

test("a missing or malformed verifier refuses instead of allowing", () => {
  assert.equal(adminAuth.verifyAdminToken({ verifier: "", token: TOKEN }).reason, "verifier_missing");
  assert.equal(adminAuth.verifyAdminToken({ verifier: "pbkdf2$abc$00$00", token: TOKEN }).reason, "verifier_missing");
  assert.equal(
    adminAuth.verifyAdminToken({ verifier: `pbkdf2$1000$${"a".repeat(32)}$${"b".repeat(64)}`, token: TOKEN }).reason,
    "verifier_missing",
    "an iteration count below the floor is refused"
  );
  assert.equal(adminAuth.parseVerifier("nonsense"), null);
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

test("recordFailure uses runTransaction when available so concurrent failures never drop", async () => {
  const docs = new Map();
  let txChain = Promise.resolve();
  let txCalls = 0;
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
  const db = {
    collection(name) {
      return { doc: (id) => refFor(`${name}/${id}`) };
    },
    runTransaction(fn) {
      txCalls += 1;
      const run = txChain.then(() =>
        fn({
          get: (r) => r.get(),
          set: (r, d) => r.set(d)
        })
      );
      txChain = run.catch(() => {});
      return run;
    }
  };
  const now = 1_700_000_000_000;
  const counts = await Promise.all([
    adminAuth.recordFailure({ db, source: "9.9.9.9", nowMs: now }),
    adminAuth.recordFailure({ db, source: "9.9.9.9", nowMs: now }),
    adminAuth.recordFailure({ db, source: "9.9.9.9", nowMs: now })
  ]);
  assert.equal(txCalls, 3);
  assert.deepEqual(counts.sort((a, b) => a - b), [1, 2, 3]);
});
