const { test } = require("node:test");
const assert = require("node:assert/strict");
const audit = require("../src/audit.js");

function recordingDb() {
  const writes = [];
  return {
    writes,
    collection: (name) => ({
      doc: (id) => ({
        set: async (value) => {
          writes.push({ collection: name, id, value });
        }
      })
    })
  };
}

test("the actor fingerprint is stable, truncated, and not the session", () => {
  const one = audit.actorFingerprint("session-abc");
  const two = audit.actorFingerprint("session-abc");
  const other = audit.actorFingerprint("session-abd");

  assert.equal(one, two);
  assert.notEqual(one, other);
  assert.equal(one.length, audit.ACTOR_PREFIX_LENGTH);
  assert.equal(one.includes("session-abc"), false);
  assert.equal(audit.actorFingerprint(""), "");
});

test("an entry carries what happened, never a secret", () => {
  const entry = audit.buildEntry({
    action: "license_issue",
    session: "session-abc",
    source: "203.0.113.7",
    target: "a".repeat(64),
    detail: { label: "Shop A" },
    nowMs: 1_700_000_000_000
  });

  assert.equal(entry.action, "license_issue");
  assert.equal(entry.target.length, 64);
  assert.deepEqual(entry.detail, { label: "Shop A" });
  assert.ok(entry.expireAt instanceof Date);
  assert.equal(JSON.stringify(entry).includes("session-abc"), false);
});

test("recording writes one document with a random id", async () => {
  const db = recordingDb();
  await audit.record({ db, action: "license_revoke", session: "s", target: "hash", nowMs: 5 });
  await audit.record({ db, action: "license_revoke", session: "s", target: "hash", nowMs: 5 });

  assert.equal(db.writes.length, 2);
  assert.equal(db.writes[0].collection, "audit_log");
  assert.match(db.writes[0].id, /^[a-f0-9]{24}$/);
  assert.notEqual(db.writes[0].id, db.writes[1].id);
});

test("a failed audit write never throws at the caller", async () => {
  const db = {
    collection: () => ({
      doc: () => ({
        set: async () => {
          throw new Error("quota exceeded");
        }
      })
    })
  };

  await assert.doesNotReject(() => audit.record({ db, action: "license_issue" }));
});

test("an empty action is not written", async () => {
  const db = recordingDb();
  await audit.record({ db, action: "", session: "s" });
  assert.equal(db.writes.length, 0);
});
