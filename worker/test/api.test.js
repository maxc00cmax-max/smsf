"use strict";

// The whole Worker, route by route, against real SQLite and a real signing key.
//
// This is the test that says the port is the same product: an admin opens a session with the
// admin token, issues a licence, the app asks for its status, activates on a device, is refused
// on a second device, and stops working when the licence is revoked. Every assertion is on the
// HTTP status and the JSON body the Android app parses, because that is the contract.

const test = require("node:test");
const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const { makeD1 } = require("./helpers/d1.js");
const api = require("../src/index.js");
const adminAuth = require("../src/adminAuth.js");
const licenseToken = require("../src/licenseToken.js");

const ADMIN_TOKEN = "ADM-TEST-9F2C-TOKEN-0001";
const CHANNEL_KEY = crypto.randomBytes(32).toString("base64");

const { privateKey, publicKey } = crypto.generateKeyPairSync("ec", { namedCurve: "P-256" });
const SIGNING_KEY = privateKey.export({ type: "pkcs8", format: "pem" }).toString();
const PUBLIC_PEM = publicKey.export({ type: "spki", format: "pem" }).toString();

function env(overrides = {}) {
  return {
    DB: makeD1(),
    LICENSE_SIGNING_KEY: SIGNING_KEY,
    ADMIN_TOKEN_HMAC: adminAuth.buildHmacSecret({ token: ADMIN_TOKEN }),
    CHANNEL_SECRET_KEY: CHANNEL_KEY,
    ...overrides
  };
}

async function call(target, method, path, body, headers = {}) {
  const request = new Request(`https://api.example.com${path}`, {
    method,
    headers: { "content-type": "application/json", ...headers },
    body: method === "GET" ? undefined : JSON.stringify(body || {})
  });
  const response = await api.handleRequest(request, target);
  const text = await response.text();
  let parsed = null;
  try {
    parsed = text ? JSON.parse(text) : null;
  } catch {
    parsed = text;
  }
  return { status: response.status, body: parsed, headers: response.headers };
}

async function openSession(target) {
  const out = await call(target, "POST", "/v1/admin/session", { adminToken: ADMIN_TOKEN });
  assert.equal(out.status, 200);
  return out.body.session;
}

const DEVICE_A = "DEV-AAAA-BBBB-CCCC";
const DEVICE_B = "DEV-DDDD-EEEE-FFFF";
const REQUEST_ID = "req-test-0001";

test("the support config is served before anyone is licensed", async () => {
  const target = env();
  const out = await call(target, "GET", "/v1/support");
  assert.equal(out.status, 200);
  assert.deepEqual(out.body.support, {
    telegramUrl: "",
    buttonTitle: "دعم تليجرام",
    helperMessage: "",
    enabled: false
  });
  assert.equal(out.headers.get("cache-control"), "no-store");
  assert.equal(out.headers.get("x-content-type-options"), "nosniff");
});

test("an unknown route answers 404 in the app's shape", async () => {
  const out = await call(env(), "POST", "/v1/nope", {});
  assert.equal(out.status, 404);
  assert.equal(out.body.ok, false);
  assert.equal(typeof out.body.error, "string");
});

test("the admin session needs the right token and nothing else", async () => {
  const target = env();
  const wrong = await call(target, "POST", "/v1/admin/session", { adminToken: "ADM-WRONG-0000-0000" });
  assert.equal(wrong.status, 401);
  assert.equal(wrong.body.ok, false);

  const right = await call(target, "POST", "/v1/admin/session", { adminToken: ADMIN_TOKEN });
  assert.equal(right.status, 200);
  assert.equal(typeof right.body.session, "string");
  assert.ok(right.body.expiresAtMs > Date.now());
});

test("an admin route without a session is refused", async () => {
  const out = await call(env(), "POST", "/v1/admin/license/issue", {
    label: "shop",
    durationDays: 30,
    requestId: REQUEST_ID
  });
  assert.equal(out.status, 401);
});

test("issue, status, activate, revoke: the whole licence lifecycle", async () => {
  const target = env();
  const session = await openSession(target);
  const auth = { "x-hisn-session": session };

  const issued = await call(target, "POST", "/v1/admin/license/issue", {
    label: "متجر تجريبي",
    durationDays: 30,
    requestId: REQUEST_ID
  }, auth);
  assert.equal(issued.status, 200);
  assert.equal(issued.body.ok, true);
  const token = issued.body.token;
  assert.ok(token.startsWith("HF1."));
  assert.equal(issued.body.tokenHash.length, 64);
  assert.equal(issued.body.deviceBound, false);

  // The signature must verify against the key pair the Worker signed with.
  const verified = licenseToken.verifyLicenseToken(token, PUBLIC_PEM, Date.now());
  assert.equal(verified.valid, true, `token did not verify: ${verified.reason}`);

  const status = await call(target, "POST", "/v1/license/status", { token, deviceId: DEVICE_A });
  assert.equal(status.status, 200);
  assert.equal(status.body.status, "active");
  assert.equal(status.body.channels.telegram.configured, false);

  const activated = await call(target, "POST", "/v1/license/activate", { token, deviceId: DEVICE_A });
  assert.equal(activated.status, 200);
  assert.equal(activated.body.ok, true);
  assert.equal(activated.body.license.status, "active");

  // A second phone cannot take the same licence.
  const stolen = await call(target, "POST", "/v1/license/activate", { token, deviceId: DEVICE_B });
  assert.equal(stolen.status, 403);
  assert.equal(stolen.body.ok, false);

  // The same phone activating again is refused: a token is good for one login, and a second one
  // needs a new token from the panel. This assertion used to expect 200 and was changed with the
  // single-use rule she asked for on 13 December.
  const again = await call(target, "POST", "/v1/license/activate", { token, deviceId: DEVICE_A });
  assert.equal(again.status, 409);
  assert.match(again.body.error, /\u062a\u0648\u0643\u064a\u0646 \u062c\u062f\u064a\u062f/);

  const revoked = await call(target, "POST", "/v1/admin/license/revoke", {
    tokenHash: issued.body.tokenHash,
    status: "revoked"
  }, auth);
  assert.equal(revoked.status, 200);

  const afterRevoke = await call(target, "POST", "/v1/license/status", { token, deviceId: DEVICE_A });
  assert.equal(afterRevoke.body.status, "revoked");
  const activateAfterRevoke = await call(target, "POST", "/v1/license/activate", { token, deviceId: DEVICE_A });
  assert.equal(activateAfterRevoke.status, 403);
});

test("a retried issue returns the same licence instead of a second one", async () => {
  const target = env();
  const session = await openSession(target);
  const auth = { "x-hisn-session": session };
  const body = { label: "متجر", durationDays: 30, requestId: "req-test-0002" };

  const first = await call(target, "POST", "/v1/admin/license/issue", body, auth);
  const second = await call(target, "POST", "/v1/admin/license/issue", body, auth);
  assert.equal(second.status, 200);
  assert.equal(second.body.token, first.body.token);
  assert.equal(second.body.duplicate, true);

  const listed = await call(target, "POST", "/v1/admin/licenses/list", {}, auth);
  assert.equal(listed.status, 200);
  assert.equal(listed.body.items.length, 1);
  assert.equal(listed.body.items[0].token, undefined, "the list must never re-serve the token");
});

test("the licence list is paged instead of cut at a hundred", async () => {
  const target = env();
  const session = await openSession(target);
  const auth = { "x-hisn-session": session };
  for (let i = 0; i < 3; i += 1) {
    await call(target, "POST", "/v1/admin/license/issue", {
      label: `متجر ${i}`,
      durationDays: 30,
      requestId: `req-page-${i}`
    }, auth);
  }

  const first = await call(target, "POST", "/v1/admin/licenses/list", { limit: 2, offset: 0 }, auth);
  assert.equal(first.status, 200);
  assert.equal(first.body.items.length, 2);
  assert.equal(first.body.hasMore, true);
  assert.equal(first.body.offset, 0);

  const second = await call(target, "POST", "/v1/admin/licenses/list", { limit: 2, offset: 2 }, auth);
  assert.equal(second.body.items.length, 1);
  assert.equal(second.body.hasMore, false);

  const clamped = await call(target, "POST", "/v1/admin/licenses/list", { limit: 5000, offset: 0 }, auth);
  assert.equal(clamped.body.limit, 100);
});

test("an unlicensed or malformed token is answered the way the app expects", async () => {
  const target = env();
  const unknown = await call(target, "POST", "/v1/license/activate", {
    token: `HF1.${"A".repeat(60)}`,
    deviceId: DEVICE_A
  });
  assert.equal(unknown.status, 404);

  const bad = await call(target, "POST", "/v1/license/activate", { token: "nope", deviceId: DEVICE_A });
  assert.equal(bad.status, 400);

  const noToken = await call(target, "POST", "/v1/license/status", { token: "", deviceId: DEVICE_A });
  assert.equal(noToken.status, 200);
  assert.equal(noToken.body.status, "locked");
});

test("issuing without a signing key answers 503, not a broken token", async () => {
  const target = env({ LICENSE_SIGNING_KEY: "" });
  const session = await openSession(target);
  const out = await call(target, "POST", "/v1/admin/license/issue", {
    label: "متجر",
    durationDays: 30,
    requestId: "req-test-0003"
  }, { "x-hisn-session": session });
  assert.equal(out.status, 503);
  assert.equal(out.body.ok, false);
});

test("the public routes are rate limited per caller, and one caller cannot exhaust another's", async () => {
  const target = env();
  let limited = 0;
  for (let i = 0; i < 61; i++) {
    const out = await call(target, "GET", "/v1/support", null, { "cf-connecting-ip": "203.0.113.9" });
    if (out.status === 429) limited++;
  }
  assert.equal(limited, 1, "the 61st request from one address is refused");
  const other = await call(target, "GET", "/v1/support", null, { "cf-connecting-ip": "198.51.100.4" });
  assert.equal(other.status, 200);
});

test("a missing database binding answers 500 rather than crashing", async () => {
  const out = await call(env({ DB: undefined }), "GET", "/v1/support");
  assert.equal(out.status, 500);
  assert.equal(out.body.ok, false);
});

test("the daily cron prunes expired documents", async () => {
  const target = env();
  const store = require("../src/db.js").createStore(target.DB);
  await store.collection("admin_sessions").doc("old").set({ expireAt: new Date(Date.now() - 1000) });
  const out = await api.handleScheduled(target);
  assert.equal(out.removed, 1);
});
