#!/usr/bin/env node
// End-to-end check for a licence the deployed backend just issued: does the token actually
// verify against the public key compiled into the app?
//
//   echo 'HF1....' | node scripts/check-issued-token.mjs
//
// Exit 0 and a JSON line when the token is valid; exit 1 with the reason when it is not.
// The public key is read from the app source, so this checks the same key a phone uses.

import { createInterface } from "node:readline";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import crypto from "node:crypto";
import { verifyLicenseToken } from "../licenseToken.js";

const SOURCE_PATH = join(
  dirname(fileURLToPath(import.meta.url)),
  "..",
  "..",
  "app/src/main/java/com/example/security/OfflineTokenEngine.kt"
);

function constantFrom(source, name) {
  const match = new RegExp(`const val ${name} =\\s*\\n?\\s*"([0-9a-fA-F]+)"`).exec(source);
  if (!match) throw new Error(`could not find ${name} in ${SOURCE_PATH}`);
  return Buffer.from(match[1], "hex");
}

function appPublicKeyPem(source) {
  const mask = constantFrom(source, "PUB_MASK_HEX");
  const xored = constantFrom(source, "PUB_XOR_HEX");
  const der = Buffer.alloc(mask.length);
  for (let i = 0; i < mask.length; i++) der[i] = mask[i] ^ xored[i];
  return crypto.createPublicKey({ key: der, format: "der", type: "spki" }).export({
    type: "spki",
    format: "pem"
  });
}

async function readToken() {
  if (process.stdin.isTTY) process.stderr.write("Paste the HF1 token, then press Ctrl+D:\n");
  const lines = [];
  const rl = createInterface({ input: process.stdin, crlfDelay: Infinity });
  for await (const line of rl) lines.push(line);
  return lines.join("").trim();
}

const sourceArg = process.argv.indexOf("--app-source");
const source = readFileSync(sourceArg >= 0 ? process.argv[sourceArg + 1] : SOURCE_PATH, "utf8");
const token = await readToken();

if (!token.startsWith("HF1.")) {
  process.stderr.write("That is not an HF1 token.\n");
  process.exit(1);
}

const checked = verifyLicenseToken(token, appPublicKeyPem(source), Date.now());
if (!checked.valid) {
  process.stderr.write(`Token rejected: ${checked.reason}\n`);
  process.exit(1);
}

process.stdout.write(
  `${JSON.stringify({
    valid: true,
    issuedAt: new Date(checked.issuedAtMs).toISOString(),
    expiresAt: new Date(checked.expiresAtMs).toISOString(),
    deviceBound: checked.deviceBound,
    deviceHash: checked.deviceHashHex
  })}\n`
);
