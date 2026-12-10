"use strict";

// The "checking it worked" sequence from docs/worker-backend.md, against a deployed URL.
//
// It talks to the real backend exactly as the Android app does, and verifies the issued token
// against the public key compiled into the app, so a pass means a shop's phone would accept the
// licence. It issues two licences and revokes both; that is what makes it a real check.
//
// Usage: node scripts/check-worker.js <base-url> <admin-token>
//   or:  ADMIN_TOKEN=... node scripts/check-worker.js <base-url>
// Never prints the admin token.

const crypto = require("node:crypto");
const { readFileSync } = require("node:fs");
const { join } = require("node:path");
const licenseToken = require(join(__dirname, "..", "worker", "src", "licenseToken.js"));

const APP_SOURCE = join(
  __dirname,
  "..",
  "app",
  "src",
  "main",
  "java",
  "com",
  "example",
  "security",
  "OfflineTokenEngine.kt"
);

function appPublicKeyPem() {
  const source = readFileSync(APP_SOURCE, "utf8");
  const constant = (name) => {
    const match = new RegExp(`const val ${name} =\\s*\\n?\\s*"([0-9a-fA-F]+)"`).exec(source);
    if (!match) throw new Error(`${name} is missing from OfflineTokenEngine.kt`);
    return Buffer.from(match[1], "hex");
  };
  const mask = constant("PUB_MASK_HEX");
  const xored = constant("PUB_XOR_HEX");
  const der = Buffer.alloc(mask.length);
  for (let i = 0; i < mask.length; i++) der[i] = mask[i] ^ xored[i];
  return crypto.createPublicKey({ key: der, format: "der", type: "spki" }).export({
    type: "spki",
    format: "pem"
  });
}

const BASE = (process.argv[2] || "").replace(/\/+$/, "");
const ADMIN_TOKEN = process.argv[3] || process.env.ADMIN_TOKEN || "";

if (!BASE || !ADMIN_TOKEN) {
  console.error("usage: node scripts/check-worker.js <base-url> <admin-token>");
  process.exit(2);
}

async function post(path, body, headers = {}) {
  const response = await fetch(`${BASE}${path}`, {
    method: "POST",
    headers: { "content-type": "application/json", ...headers },
    body: JSON.stringify(body)
  });
  let json = null;
  try {
    json = await response.json();
  } catch {
    json = null;
  }
  return { status: response.status, body: json };
}

let failures = 0;
function check(name, condition, detail) {
  const ok = Boolean(condition);
  if (!ok) failures++;
  console.log(`${ok ? "PASS" : "FAIL"}  ${name}${detail === undefined ? "" : `  (${detail})`}`);
}

async function main() {
  const deviceA = "DEV-E2E1-AAAA-BBBB";
  const deviceB = "DEV-E2E2-CCCC-DDDD";
  const requestId = `check-${Date.now().toString(36)}`;
  const label = "اختبار الإصدار";

  const supportResponse = await fetch(`${BASE}/v1/support`);
  const support = { status: supportResponse.status, body: await supportResponse.json() };
  check(
    "the support route answers with the app's shape",
    support.status === 200 && support.body && support.body.support && support.body.support.enabled === false,
    `status ${support.status}`
  );

  const badSession = await post("/v1/admin/session", { adminToken: "definitely-wrong-token" });
  check("a wrong admin token is refused", badSession.status === 401, `status ${badSession.status}`);

  const session = await post("/v1/admin/session", { adminToken: ADMIN_TOKEN });
  check("the real admin token opens a session", session.status === 200 && Boolean(session.body.session), `status ${session.status}`);
  if (!session.body || !session.body.session) {
    console.log("cannot continue without a session");
    process.exit(1);
  }
  const auth = { "x-hisn-session": session.body.session };

  const noSession = await post("/v1/admin/license/issue", { label, durationDays: 30, requestId });
  check("issuing without a session is refused", noSession.status === 401, `status ${noSession.status}`);

  const issued = await post("/v1/admin/license/issue", { label, durationDays: 30, requestId }, auth);
  check("a licence is issued", issued.status === 200 && typeof issued.body.token === "string", `status ${issued.status}`);
  const token = issued.body.token;
  if (!token) process.exit(1);

  const verified = licenseToken.verifyLicenseToken(token, appPublicKeyPem(), Date.now());
  check("the token verifies against the key compiled into the app", verified.valid === true, verified.reason || "valid");

  const statusActive = await post("/v1/license/status", { token, deviceId: deviceA });
  check("status answers active", statusActive.status === 200 && statusActive.body.status === "active", statusActive.body.status);

  const activated = await post("/v1/license/activate", { token, deviceId: deviceA });
  check("the phone activates", activated.status === 200 && activated.body.ok === true, `status ${activated.status}`);

  const stolen = await post("/v1/license/activate", { token, deviceId: deviceB });
  check("a second phone is refused", stolen.status === 403, `status ${stolen.status}`);

  const duplicate = await post("/v1/admin/license/issue", { label, durationDays: 30, requestId }, auth);
  check(
    "a retried issue returns the same licence",
    duplicate.body && duplicate.body.token === token && duplicate.body.duplicate === true,
    `status ${duplicate.status}`
  );

  const listed = await post("/v1/admin/licenses/list", {}, auth);
  const items = (listed.body && listed.body.items) || [];
  const item = items.find((row) => row.tokenHash === issued.body.tokenHash);
  check("the licence appears in the admin list", Boolean(item), `items ${items.length}`);
  check("the list never re-serves the token", item ? item.token === undefined : false);

  const revoked = await post("/v1/admin/license/revoke", { tokenHash: issued.body.tokenHash, status: "revoked" }, auth);
  check("revoking answers ok", revoked.status === 200 && revoked.body.ok === true, `status ${revoked.status}`);

  const statusAfter = await post("/v1/license/status", { token, deviceId: deviceA });
  check("status flips to revoked", statusAfter.body && statusAfter.body.status === "revoked", statusAfter.body && statusAfter.body.status);

  const activateAfter = await post("/v1/license/activate", { token, deviceId: deviceA });
  check("an activation after revocation is refused", activateAfter.status === 403, `status ${activateAfter.status}`);

  console.log(failures === 0 ? "\nALL CHECKS PASSED" : `\n${failures} CHECK(S) FAILED`);
  process.exit(failures === 0 ? 0 : 1);
}

main().catch((err) => {
  console.error("verification crashed:", (err && err.message) || err);
  process.exit(1);
});
