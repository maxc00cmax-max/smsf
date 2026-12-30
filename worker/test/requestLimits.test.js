"use strict";

// The worker backend as a subject: what a caller can make it do before it authenticates them.
//
// This round's finding was that a body was read and parsed before the rate limiter ran and with no
// cap at all, so one caller could make the worker buffer megabytes it would never use. The other
// finding was that the admin session route had no per-minute ceiling of its own.
//
// What would have to break for these tests to fail: an oversized body being accepted instead of
// refused with 413, a normal body being refused, or the public routes losing their per-minute
// ceiling.

const test = require("node:test");
const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const { makeD1 } = require("./helpers/d1.js");
const api = require("../src/index.js");
const adminAuth = require("../src/adminAuth.js");

const ADMIN_TOKEN = "ADM-TEST-LIMITS-0001";
const { privateKey } = crypto.generateKeyPairSync("ec", { namedCurve: "P-256" });
const SIGNING_KEY = privateKey.export({ type: "pkcs8", format: "pem" }).toString();

function env() {
  return {
    DB: makeD1(),
    LICENSE_SIGNING_KEY: SIGNING_KEY,
    ADMIN_TOKEN_HMAC: adminAuth.buildHmacSecret({ token: ADMIN_TOKEN }),
    CHANNEL_SECRET_KEY: crypto.randomBytes(32).toString("base64")
  };
}

async function call(target, method, path, body, headers = {}) {
  const request = new Request(`https://api.example.com${path}`, {
    method,
    headers: { "content-type": "application/json", ...headers },
    body: method === "GET" ? undefined : typeof body === "string" ? body : JSON.stringify(body || {})
  });
  const response = await api.handleRequest(request, target);
  const text = await response.text();
  let parsed = null;
  try {
    parsed = text ? JSON.parse(text) : null;
  } catch {
    parsed = text;
  }
  return { status: response.status, body: parsed };
}

test("an oversized body is refused before it is used", async () => {
  const target = env();
  const huge = JSON.stringify({ token: "HF1." + "A".repeat(20_000) });
  const out = await call(target, "POST", "/v1/license/activate", huge);
  assert.equal(out.status, 413);
  assert.equal(out.body.ok, false);
});

test("a normal body still reaches the route", async () => {
  const target = env();
  const out = await call(target, "POST", "/v1/license/activate", {
    token: "HF1.NOTAREALTOKEN0000000000000000",
    deviceId: "DEV-AAAA-BBBB-CCCC"
  });
  assert.equal(out.status, 404);
  assert.equal(out.body.ok, false);
});

test("the logout route has a per-minute ceiling of its own", async () => {
  const target = env();
  let last = null;
  for (let i = 0; i < 31; i += 1) {
    last = await call(target, "POST", "/v1/license/logout", { token: "HF1.X", session: "short" });
  }
  assert.equal(last.status, 429);
  assert.equal(last.body.ok, false);
});

test("the admin session route has a per-minute ceiling of its own", async () => {
  const target = env();
  // Wrong tokens hit the failure throttle after ten tries; the per-minute ceiling is what this
  // asserts, so the calls carry no token at all and never reach the throttle's failure path.
  let last = null;
  for (let i = 0; i < 31; i += 1) {
    last = await call(target, "POST", "/v1/admin/session", {});
  }
  assert.ok([400, 401, 429].includes(last.status), `unexpected status ${last.status}`);
  const limited = await call(target, "POST", "/v1/admin/session", {});
  assert.equal(limited.status, 429);
});

test("a multi-byte UTF-8 body exceeding 8 KB bytes is refused even when shorter than 8192 UTF-16 chars", async () => {
  const target = env();
  const arabic = "أ".repeat(5_000); // 5000 chars (< 8192), ~10000 UTF-8 bytes (> 8192)
  const out = await call(target, "POST", "/v1/license/activate", JSON.stringify({ token: arabic }));
  assert.equal(out.status, 413);
  assert.equal(out.body.ok, false);
});
