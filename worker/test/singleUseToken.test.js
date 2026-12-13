"use strict";

// One token, one login.
//
// Her words on 13 December: "نسخه بتتفتح بتوكن والتوكن بيتولد من لوحة الادمن وبيكون صالح لتسجيل
// دخول مرة وحدة ولو العميل سجل خروج بيحتاج توكين جديد". This is that rule, route by route.
//
// What would have to break for these tests to fail: a token opening the app twice, a logout that
// leaves the session alive, a logged-out phone still reporting itself active, the admin list leaking
// a live session, or a licence that predates single-use tokens being locked out by the change.

const test = require("node:test");
const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const { makeD1 } = require("./helpers/d1.js");
const api = require("../src/index.js");
const adminAuth = require("../src/adminAuth.js");

const ADMIN_TOKEN = "ADM-TEST-SINGLE-USE-0001";
const CHANNEL_KEY = crypto.randomBytes(32).toString("base64");
const { privateKey } = crypto.generateKeyPairSync("ec", { namedCurve: "P-256" });
const SIGNING_KEY = privateKey.export({ type: "pkcs8", format: "pem" }).toString();

function env() {
  return {
    DB: makeD1(),
    LICENSE_SIGNING_KEY: SIGNING_KEY,
    ADMIN_TOKEN_HMAC: adminAuth.buildHmacSecret({ token: ADMIN_TOKEN }),
    CHANNEL_SECRET_KEY: CHANNEL_KEY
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
  return { status: response.status, body: text ? JSON.parse(text) : null };
}

async function issue(target, requestId) {
  const opened = await call(target, "POST", "/v1/admin/session", { adminToken: ADMIN_TOKEN });
  const auth = { "x-hisn-session": opened.body.session };
  const issued = await call(
    target,
    "POST",
    "/v1/admin/license/issue",
    { label: "عميل", durationDays: 30, requestId },
    auth
  );
  assert.equal(issued.status, 200);
  return { token: issued.body.token, tokenHash: issued.body.tokenHash, auth };
}

const DEVICE_A = "DEV-1111-2222-3333";
const DEVICE_B = "DEV-4444-5555-6666";

test("a token opens the app once, and a second login with it is refused in words she can act on", async () => {
  const target = env();
  const { token } = await issue(target, "req-single-0001");

  const first = await call(target, "POST", "/v1/license/activate", { token, deviceId: DEVICE_A });
  assert.equal(first.status, 200);
  assert.equal(first.body.ok, true);
  assert.match(first.body.session, /^[a-f0-9]{32,64}$/);

  const second = await call(target, "POST", "/v1/license/activate", { token, deviceId: DEVICE_A });
  assert.equal(second.status, 409);
  assert.equal(second.body.ok, false);
  assert.match(second.body.error, /توكين جديد/);

  const other = await call(target, "POST", "/v1/license/activate", { token, deviceId: DEVICE_B });
  assert.equal(other.status, 403);
});

test("logout ends the session, and the same token cannot come back", async () => {
  const target = env();
  const { token } = await issue(target, "req-single-0002");

  const first = await call(target, "POST", "/v1/license/activate", { token, deviceId: DEVICE_A });
  const session = first.body.session;

  const live = await call(target, "POST", "/v1/license/status", { token, deviceId: DEVICE_A });
  assert.equal(live.body.status, "active");

  const out = await call(target, "POST", "/v1/license/logout", { token, session });
  assert.equal(out.status, 200);
  assert.equal(out.body.ended, true);

  const locked = await call(target, "POST", "/v1/license/status", { token, deviceId: DEVICE_A });
  assert.equal(locked.body.status, "locked");

  const again = await call(target, "POST", "/v1/license/activate", { token, deviceId: DEVICE_A });
  assert.equal(again.status, 409);
});

test("logging out twice is not an error", async () => {
  const target = env();
  const { token } = await issue(target, "req-single-0003");
  const first = await call(target, "POST", "/v1/license/activate", { token, deviceId: DEVICE_A });

  const one = await call(target, "POST", "/v1/license/logout", { token, session: first.body.session });
  const two = await call(target, "POST", "/v1/license/logout", { token, session: first.body.session });
  assert.equal(one.status, 200);
  assert.equal(two.status, 200);
  assert.equal(two.body.ok, true);
});

test("a logout with the wrong session changes nothing", async () => {
  const target = env();
  const { token } = await issue(target, "req-single-0004");
  await call(target, "POST", "/v1/license/activate", { token, deviceId: DEVICE_A });

  const wrong = await call(target, "POST", "/v1/license/logout", {
    token,
    session: "0".repeat(48)
  });
  assert.equal(wrong.status, 200);
  assert.equal(wrong.body.ended, false);

  const still = await call(target, "POST", "/v1/license/status", { token, deviceId: DEVICE_A });
  assert.equal(still.body.status, "active");
});

test("the admin list shows the token was used and never leaks the live session", async () => {
  const target = env();
  const { token, auth } = await issue(target, "req-single-0005");
  await call(target, "POST", "/v1/license/activate", { token, deviceId: DEVICE_A });

  const list = await call(target, "POST", "/v1/admin/licenses/list", { limit: 10 }, auth);
  assert.equal(list.status, 200);
  const row = list.body.items[0];
  assert.ok(row.firstUsedAtMs > 0, "the panel must see that the token was used");
  assert.equal(row.sessionId, undefined, "the live session must never reach the admin app");
  assert.equal(row.token, undefined);
});

test("a licence that predates single-use tokens keeps working", async () => {
  const target = env();
  const { token, tokenHash } = await issue(target, "req-single-0006");
  // The shape of a licence bound before this change: no firstUsedAtMs at all.
  await target.DB.prepare(
    `UPDATE docs SET body = json_set(body, '$.boundDeviceId', ?, '$.updatedAtMs', ?) WHERE doc_id = ?`
  )
    .bind(DEVICE_A, Date.now(), tokenHash)
    .run();

  const status = await call(target, "POST", "/v1/license/status", { token, deviceId: DEVICE_A });
  assert.equal(status.body.status, "active");

  const activated = await call(target, "POST", "/v1/license/activate", { token, deviceId: DEVICE_A });
  assert.equal(activated.status, 200, "an existing customer must not be locked out by the new rule");
  assert.match(activated.body.session, /^[a-f0-9]{32,64}$/);
});
