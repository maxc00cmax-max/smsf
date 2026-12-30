"use strict";

// The D1 store, exercised against real SQLite.
//
// These tests run the same statements the Worker runs on D1: the JSON paths, the conditional
// insert that guards licence issuance, and the conditional bind that stops two phones claiming
// one licence. A fake store would prove the handlers work against a fake; this proves the SQL
// itself does what the handlers expect.

const test = require("node:test");
const assert = require("node:assert/strict");
const { makeD1 } = require("./helpers/d1.js");
const { createStore, TABLE } = require("../src/db.js");

function fresh() {
  return createStore(makeD1());
}

test("a document round-trips, and a missing one reports itself missing", async () => {
  const db = fresh();
  const missing = await db.collection("licenses").doc("nope").get();
  assert.equal(missing.exists, false);
  assert.equal(missing.data(), null);

  await db.collection("licenses").doc("abc").set({ label: "shop", expiresAtMs: 5 });
  const found = await db.collection("licenses").doc("abc").get();
  assert.equal(found.exists, true);
  assert.equal(found.data().label, "shop");
});

test("set replaces, merge keeps, update patches, delete removes", async () => {
  const db = fresh();
  const ref = db.collection("licenses").doc("abc");
  await ref.set({ a: 1, b: 2 });
  await ref.set({ b: 3 }, { merge: true });
  assert.deepEqual((await ref.get()).data(), { a: 1, b: 3 });
  await ref.set({ c: 4 });
  assert.deepEqual((await ref.get()).data(), { c: 4 });
  await ref.update({ d: 5 });
  assert.deepEqual((await ref.get()).data(), { c: 4, d: 5 });
  await ref.delete();
  assert.equal((await ref.get()).exists, false);
});

test("a Date written into a document is stored as an ISO string, which is what the cron prunes on", async () => {
  const db = fresh();
  await db.collection("admin_sessions").doc("s1").set({ expireAt: new Date("2026-01-01T00:00:00.000Z") });
  const stored = await db.collection("admin_sessions").doc("s1").get();
  assert.equal(stored.data().expireAt, "2026-01-01T00:00:00.000Z");
});

test("where finds a document by one field, and only in its own collection", async () => {
  const db = fresh();
  await db.collection("licenses").doc("a").set({ requestId: "req-1" });
  await db.collection("licenses").doc("b").set({ requestId: "req-2" });
  await db.collection("other").doc("c").set({ requestId: "req-1" });
  const found = await db.collection("licenses").where("requestId", "==", "req-1").limit(1).get();
  assert.equal(found.docs.length, 1);
  assert.equal(found.docs[0].id, "a");
  const none = await db.collection("licenses").where("requestId", "==", "req-9").limit(1).get();
  assert.equal(none.empty, true);
});

test("orderBy and limit return the newest licences first", async () => {
  const db = fresh();
  for (const [id, at] of [["old", 100], ["new", 300], ["mid", 200]]) {
    await db.collection("licenses").doc(id).set({ createdAtMs: at });
  }
  const listed = await db.collection("licenses").orderBy("createdAtMs", "desc").limit(2).get();
  assert.deepEqual(listed.docs.map((d) => d.id), ["new", "mid"]);
});

test("insertIfAbsent lets exactly one caller create the marker", async () => {
  const db = fresh();
  const results = await Promise.all([
    db.insertIfAbsent("license_requests", "req-1", { token: "first" }),
    db.insertIfAbsent("license_requests", "req-1", { token: "second" })
  ]);
  assert.equal(results.filter(Boolean).length, 1);
  const stored = await db.collection("license_requests").doc("req-1").get();
  assert.equal(stored.data().token, results[0] ? "first" : "second");
});

test("the first device binds the licence and the second is refused", async () => {
  const db = fresh();
  await db.collection("licenses").doc("h").set({ status: "active", boundDeviceId: "" });
  assert.equal(await db.bindDeviceIfUnbound("licenses", "h", "DEV-AAAA-BBBB-CCCC", 1000), true);
  assert.equal(await db.bindDeviceIfUnbound("licenses", "h", "DEV-DDDD-EEEE-FFFF", 2000), false);
  const stored = await db.collection("licenses").doc("h").get();
  assert.equal(stored.data().boundDeviceId, "DEV-AAAA-BBBB-CCCC");
});

test("pruning removes only documents whose expireAt has passed", async () => {
  const db = fresh();
  const now = Date.parse("2026-06-01T00:00:00.000Z");
  await db.collection("admin_sessions").doc("gone").set({ expireAt: new Date(now - 1000) });
  await db.collection("admin_sessions").doc("live").set({ expireAt: new Date(now + 60_000) });
  await db.collection("audit_log").doc("no-ttl").set({ action: "x" });
  const removed = await db.pruneExpired(now);
  assert.equal(removed, 1);
  assert.equal((await db.collection("admin_sessions").doc("gone").get()).exists, false);
  assert.equal((await db.collection("admin_sessions").doc("live").get()).exists, true);
  assert.equal((await db.collection("audit_log").doc("no-ttl").get()).exists, true);
});

test("a store without a database binding refuses to be built", () => {
  assert.throws(() => createStore(null), /missing_d1_binding/);
});

test("the table the store uses is the one the schema creates", () => {
  assert.equal(TABLE, "docs");
});

test("update merges dotted paths safely without replacing siblings or allowing prototype pollution", async () => {
  const db = fresh();
  const ref = db.collection("licenses").doc("tg1");
  await ref.set({
    status: "active",
    telegram: { botUsername: "my_bot", chatId: "123", status: "active" }
  });
  await ref.update({
    "telegram.lastFetchAtMs": 5555,
    "telegram.lastFetchDeviceId": "DEV-AAAA-BBBB-CCCC",
    "__proto__.polluted": true,
    "constructor.prototype.polluted": true,
    updatedAtMs: 5555
  });
  const after = (await ref.get()).data();
  assert.equal(after.telegram.botUsername, "my_bot");
  assert.equal(after.telegram.chatId, "123");
  assert.equal(after.telegram.lastFetchAtMs, 5555);
  assert.equal(after.telegram.lastFetchDeviceId, "DEV-AAAA-BBBB-CCCC");
  assert.equal(after.updatedAtMs, 5555);
  assert.equal(Object.prototype.hasOwnProperty.call(after, "telegram.lastFetchAtMs"), false);
  assert.equal(({}).polluted, undefined);
});

test("incrementThrottleFailure counts concurrently and resets after the window expires", async () => {
  const db = fresh();
  const now = 1_700_000_000_000;
  const windowMs = 60_000;
  const counts = await Promise.all([
    db.incrementThrottleFailure("admin_auth_throttle", "src-1", now, windowMs),
    db.incrementThrottleFailure("admin_auth_throttle", "src-1", now, windowMs),
    db.incrementThrottleFailure("admin_auth_throttle", "src-1", now, windowMs)
  ]);
  assert.deepEqual(counts.sort((a, b) => a - b), [1, 2, 3]);
  const reset = await db.incrementThrottleFailure("admin_auth_throttle", "src-1", now + windowMs + 1, windowMs);
  assert.equal(reset, 1);
});
