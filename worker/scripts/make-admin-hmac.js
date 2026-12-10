"use strict";

// Mints the ADMIN_TOKEN_HMAC secret for the Worker from the Master Admin Token.
//
// The token comes in on stdin so it never lands in your shell history or in the process list:
//
//   printf '%s' "$ADMIN_TOKEN" | node worker/scripts/make-admin-hmac.js | npx wrangler secret put ADMIN_TOKEN_HMAC
//
// What it prints is "<keyHex>:<tagHex>": a fresh 32-byte HMAC key and the tag for this token
// under that key. The server keeps the tag, never the token, and compares in constant time.
// Running it again mints a new key, which invalidates every session opened under the old one.

const { readFileSync } = require("node:fs");
const { join } = require("node:path");
const adminAuth = require(join(__dirname, "..", "src", "adminAuth.js"));

const token = readFileSync(0, "utf8").trim();
if (!token) {
  console.error("nothing on stdin: pipe the Master Admin Token in");
  process.exit(2);
}
const normalized = adminAuth.normalizeAdminToken(token);
if (normalized.length < 8) {
  console.error("that token is too short to be the admin token");
  process.exit(2);
}
process.stderr.write(`normalized token length: ${normalized.length}\n`);
process.stdout.write(adminAuth.buildHmacSecret({ token }));
