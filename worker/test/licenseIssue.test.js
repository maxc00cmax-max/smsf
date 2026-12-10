const { test } = require("node:test");
const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const { handleLicenseIssue, REQUEST_COLLECTION } = require("../src/licenseIssue.js");
const licenseToken = require("../src/licenseToken.js");

function testKeyPem() {
  const { privateKey } = crypto.generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  return privateKey.export({ type: "pkcs8", format: "pem" }).toString();
}

const KEY_PEM = testKeyPem();
const REQUEST = { requestId: "req_12345678", label: "Shop A", durationDays: 30, deviceBound: false };

// A Firestore stand-in with just enough behaviour: document get/set/create/update, an
// equality query, and transactions that run one at a time (which is what the real database
// guarantees for the two documents this flow touches).
function fakeDb(seed = {}) {
  const store = new Map(Object.entries(seed));
  let queue = Promise.resolve();

  const doc = (id) => ({
    id,
    get: async () => ({ exists: store.has(id), data: () => store.get(id) }),
    set: async (value) => {
      store.set(id, { ...(store.get(id) || {}), ...value });
    },
    create: async (value) => {
      if (store.has(id)) {
        const err = new Error("ALREADY_EXISTS");
        err.code = 6;
        throw err;
      }
      store.set(id, value);
    },
    update: async (patch) => {
      store.set(id, { ...(store.get(id) || {}), ...patch });
    },
    delete: async () => {
      store.delete(id);
    }
  });

  const db = {
    store,
    doc: (path) => doc(path),
    collection: (name) => ({
      doc: (id) => doc(`${name}/${id}`),
      where: (field, op, value) => ({
        limit: () => ({
          get: async () => {
            assert.equal(op, "==");
            const docs = [...store.entries()]
              .filter(([key, row]) => key.startsWith(`${name}/`) && row && row[field] === value)
              .map(([key, row]) => ({ id: key, data: () => row }));
            return { empty: docs.length === 0, docs };
          }
        })
      })
    }),
    runTransaction: async (fn) => {
      const run = queue.then(() =>
        fn({
          get: (ref) => ref.get(),
          set: (ref, value) => ref.set(value),
          create: (ref, value) => ref.create(value),
          update: (ref, value) => ref.update(value)
        })
      );
      queue = run.then(
        () => undefined,
        () => undefined
      );
      return run;
    },
    // The D1 store's guard for the idempotency marker: one conditional insert, one winner.
    insertIfAbsent: async (collection, id, value) => {
      const key = `${collection}/${id}`;
      if (store.has(key)) return false;
      store.set(key, value);
      return true;
    }
  };
  return db;
}

function licenceDocs(db) {
  return [...db.store.entries()].filter(([key]) => key.startsWith("licenses/"));
}

test("issues a licence and records the request marker", async () => {
  const db = fakeDb();
  const out = await handleLicenseIssue({ db, body: REQUEST, privateKeyPem: KEY_PEM });

  assert.equal(out.status, 200);
  assert.equal(out.body.ok, true);
  assert.match(out.body.token, /^HF1\./);
  assert.equal(out.body.duplicate, undefined);
  assert.equal(licenceDocs(db).length, 1);

  const marker = db.store.get(`${REQUEST_COLLECTION}/${REQUEST.requestId}`);
  assert.ok(marker, "the request marker must exist");
  assert.equal(marker.token, out.body.token);
  assert.ok(marker.expireAt instanceof Date, "the marker must carry a TTL field");
});

test("a retry with the same requestId returns the same token and issues nothing new", async () => {
  const db = fakeDb();
  const first = await handleLicenseIssue({ db, body: REQUEST, privateKeyPem: KEY_PEM });
  const second = await handleLicenseIssue({ db, body: REQUEST, privateKeyPem: KEY_PEM });

  assert.equal(second.status, 200);
  assert.equal(second.body.duplicate, true);
  assert.equal(second.body.token, first.body.token);
  assert.equal(licenceDocs(db).length, 1);
});

test("two concurrent retries produce exactly one licence and one shared token", async () => {
  const db = fakeDb();
  const [a, b] = await Promise.all([
    handleLicenseIssue({ db, body: REQUEST, privateKeyPem: KEY_PEM }),
    handleLicenseIssue({ db, body: REQUEST, privateKeyPem: KEY_PEM })
  ]);

  assert.equal(a.status, 200);
  assert.equal(b.status, 200);
  assert.equal(a.body.token, b.body.token);
  assert.equal(licenceDocs(db).length, 1);
  // Exactly one of the two answers is the original; the other is the replay.
  const flags = [a.body.duplicate === true, b.body.duplicate === true].sort();
  assert.deepEqual(flags, [false, true]);
});

test("a licence issued before the marker existed is still treated as a duplicate", async () => {
  const legacyToken = "HF1.legacy-token-value-that-is-long-enough-to-pass";
  const legacyHash = licenseToken.tokenHashHex(legacyToken);
  const db = fakeDb({
    [`licenses/${legacyHash}`]: {
      token: legacyToken,
      tokenHash: legacyHash,
      tokenPreview: "HF1.lega...ough",
      requestId: REQUEST.requestId,
      status: "active",
      issuedAtMs: 1,
      expiresAtMs: 2,
      deviceBound: false,
      targetDeviceId: licenseToken.ANY_DEVICE
    }
  });

  const out = await handleLicenseIssue({ db, body: REQUEST, privateKeyPem: KEY_PEM });

  assert.equal(out.status, 200);
  assert.equal(out.body.duplicate, true);
  assert.equal(out.body.token, legacyToken);
  assert.equal(licenceDocs(db).length, 1, "no second licence may be created");
});

test("a malformed request is refused before anything is signed", async () => {
  const db = fakeDb();
  const out = await handleLicenseIssue({
    db,
    body: { ...REQUEST, durationDays: 0 },
    privateKeyPem: KEY_PEM
  });

  assert.equal(out.status, 400);
  assert.equal(out.body.ok, false);
  assert.equal(licenceDocs(db).length, 0);
});

test("a missing signing key answers 503 instead of a server error", async () => {
  const db = fakeDb();
  const out = await handleLicenseIssue({ db, body: REQUEST, privateKeyPem: "" });

  assert.equal(out.status, 503);
  assert.equal(licenceDocs(db).length, 0);
});

test("the audit record names the licence hash, never the token", async () => {
  const db = fakeDb();
  const calls = [];
  const out = await handleLicenseIssue({
    db,
    body: REQUEST,
    privateKeyPem: KEY_PEM,
    recordAudit: async (entry) => calls.push(entry),
    actor: { session: "session-value", source: "203.0.113.7" }
  });

  assert.equal(calls.length, 1);
  assert.equal(calls[0].action, "license_issue");
  assert.equal(calls[0].target, out.body.tokenHash);
  assert.equal(calls[0].session, "session-value");
  assert.equal(JSON.stringify(calls[0]).includes(out.body.token), false);
});

test("a duplicate request does not write a second audit entry", async () => {
  const db = fakeDb();
  const calls = [];
  const recordAudit = async (entry) => calls.push(entry);

  await handleLicenseIssue({ db, body: REQUEST, privateKeyPem: KEY_PEM, recordAudit });
  await handleLicenseIssue({ db, body: REQUEST, privateKeyPem: KEY_PEM, recordAudit });

  assert.equal(calls.length, 1);
});
