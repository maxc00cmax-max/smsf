const { test } = require("node:test");
const assert = require("node:assert/strict");
const rateLimit = require("../src/rateLimit.js");

function counterDb() {
  const store = new Map();
  return {
    store,
    collection: (name) => ({
      doc: (id) => ({
        get: async () => {
          const key = `${name}/${id}`;
          return { exists: store.has(key), data: () => store.get(key) };
        },
        set: async (value) => {
          const key = `${name}/${id}`;
          store.set(key, { ...(store.get(key) || {}), ...value });
        }
      })
    })
  };
}

test("allows requests up to the limit, then blocks with a retry hint", async () => {
  const db = counterDb();
  const nowMs = 1_700_000_000_000;
  const args = { db, scope: "/v1/license/status", source: "198.51.100.4", nowMs, limit: 3, windowMs: 60_000 };

  const first = await rateLimit.consume(args);
  const second = await rateLimit.consume(args);
  const third = await rateLimit.consume(args);
  const fourth = await rateLimit.consume(args);

  assert.equal(first.allowed, true);
  assert.equal(second.allowed, true);
  assert.equal(third.allowed, true);
  assert.equal(fourth.allowed, false);
  assert.ok(fourth.retryAfterMs > 0 && fourth.retryAfterMs <= 60_000);
});

test("each source and each route has its own budget", async () => {
  const db = counterDb();
  const nowMs = 1_700_000_000_000;
  const base = { db, nowMs, limit: 1, windowMs: 60_000 };

  assert.equal((await rateLimit.consume({ ...base, scope: "/a", source: "1.1.1.1" })).allowed, true);
  assert.equal((await rateLimit.consume({ ...base, scope: "/a", source: "1.1.1.1" })).allowed, false);
  assert.equal((await rateLimit.consume({ ...base, scope: "/b", source: "1.1.1.1" })).allowed, true);
  assert.equal((await rateLimit.consume({ ...base, scope: "/a", source: "2.2.2.2" })).allowed, true);
});

test("the window resets once the next minute starts", async () => {
  const db = counterDb();
  const start = 1_700_000_000_000;
  const args = { db, scope: "/a", source: "1.1.1.1", limit: 1, windowMs: 60_000 };

  assert.equal((await rateLimit.consume({ ...args, nowMs: start })).allowed, true);
  assert.equal((await rateLimit.consume({ ...args, nowMs: start + 1_000 })).allowed, false);
  assert.equal((await rateLimit.consume({ ...args, nowMs: start + 61_000 })).allowed, true);
});

test("a broken counter never blocks the request", async () => {
  const db = {
    collection: () => ({
      doc: () => ({
        get: async () => {
          throw new Error("firestore unavailable");
        },
        set: async () => {
          throw new Error("firestore unavailable");
        }
      })
    })
  };

  const out = await rateLimit.consume({ db, scope: "/a", source: "1.1.1.1", limit: 0 });
  assert.equal(out.allowed, true);
});

test("bucket ids are stable inside a window and change across windows", () => {
  const a = rateLimit.bucketDocId({ scope: "/a", source: "1.1.1.1", nowMs: 1_700_000_000_000, windowMs: 60_000 });
  const b = rateLimit.bucketDocId({ scope: "/a", source: "1.1.1.1", nowMs: 1_700_000_030_000, windowMs: 60_000 });
  const c = rateLimit.bucketDocId({ scope: "/a", source: "1.1.1.1", nowMs: 1_700_000_090_000, windowMs: 60_000 });

  assert.equal(a, b);
  assert.notEqual(b, c);
  assert.match(a, /^[a-f0-9]{64}$/);
});
