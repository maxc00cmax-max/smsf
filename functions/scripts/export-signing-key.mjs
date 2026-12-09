#!/usr/bin/env node
// One-time migration: recovers the licence-signing private key from the blob that used to ship
// inside the app, so it can be moved into Secret Manager and deleted from the build.
//
//   git log --oneline | head          # pick a commit from before the key was removed
//   node scripts/export-signing-key.mjs --from-git <that-sha>
//   firebase functions:secrets:set LICENSE_SIGNING_KEY    # paste the PEM, then Ctrl-D
//
// The token is read from stdin and never written anywhere. The PEM goes to stdout so it can be
// piped straight into the secret; nothing here logs it, and it is not stored in a file.

import { createInterface } from "node:readline";
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import crypto from "node:crypto";
import { normalizeAdminToken } from "../adminAuth.js";

const AAD = "HSN-ADMIN-ECDSA-P256-V1";
const PBKDF2_ITERATIONS = 65000;
const SOURCE_PATH = "app/src/main/java/com/example/security/OfflineTokenEngine.kt";

function argValue(name) {
  const at = process.argv.indexOf(name);
  return at >= 0 ? process.argv[at + 1] : undefined;
}

function constantFrom(source, name) {
  const match = new RegExp(`const val ${name} =\\s*\\n?\\s*"([0-9a-fA-F]+)"`).exec(source);
  if (!match) throw new Error(`could not find ${name} in the app source`);
  return match[1];
}

async function readToken() {
  if (process.stdin.isTTY) {
    process.stderr.write("Paste the Master Admin Token, then press Ctrl+D:\n");
  }
  const lines = [];
  const rl = createInterface({ input: process.stdin, crlfDelay: Infinity });
  for await (const line of rl) lines.push(line);
  return lines.join("\n");
}

function decrypt({ token, saltHex, ivHex, ctHex }) {
  const key = crypto.pbkdf2Sync(token, Buffer.from(saltHex, "hex"), PBKDF2_ITERATIONS, 32, "sha256");
  const decipher = crypto.createDecipheriv("aes-256-gcm", key, Buffer.from(ivHex, "hex"));
  decipher.setAAD(Buffer.from(AAD, "utf8"));
  const sealed = Buffer.from(ctHex, "hex");
  decipher.setAuthTag(sealed.subarray(sealed.length - 16));
  return Buffer.concat([decipher.update(sealed.subarray(0, sealed.length - 16)), decipher.final()]);
}

const rev = argValue("--from-git");
const sourceFile = argValue("--source-file");
if (!rev && !sourceFile) {
  process.stderr.write(
    "usage: node scripts/export-signing-key.mjs --from-git <commit> [--source-file <path>]\n"
  );
  process.exit(2);
}

let source;
try {
  source = sourceFile
    ? readFileSync(sourceFile, "utf8")
    : execFileSync("git", ["show", `${rev}:${SOURCE_PATH}`], { encoding: "utf8" });
} catch (err) {
  process.stderr.write(`cannot read the app source: ${err.message}\n`);
  process.exit(2);
}

const saltHex = constantFrom(source, "ADMIN_SALT_HEX");
const ivHex = constantFrom(source, "ADMIN_IV_HEX");
const ctHex = constantFrom(source, "ADMIN_CT_HEX");
const mask = Buffer.from(constantFrom(source, "PUB_MASK_HEX"), "hex");
const xored = Buffer.from(constantFrom(source, "PUB_XOR_HEX"), "hex");
const expectedPub = Buffer.alloc(mask.length);
for (let i = 0; i < mask.length; i++) expectedPub[i] = mask[i] ^ xored[i];

const raw = await readToken();
const candidates = [...new Set([raw.trim(), normalizeAdminToken(raw)])].filter((c) => c.length >= 8);

let privateKeyPem = null;
for (const candidate of candidates) {
  try {
    const pkcs8 = decrypt({ token: candidate, saltHex, ivHex, ctHex });
    privateKeyPem = crypto
      .createPrivateKey({ key: pkcs8, format: "der", type: "pkcs8" })
      .export({ type: "pkcs8", format: "pem" });
    break;
  } catch {
    // wrong candidate, try the next
  }
}

if (!privateKeyPem) {
  process.stderr.write("The token did not decrypt the key. Nothing was printed.\n");
  process.exit(1);
}

const derivedPub = crypto
  .createPublicKey(crypto.createPrivateKey(privateKeyPem))
  .export({ type: "spki", format: "der" });
if (!derivedPub.equals(expectedPub)) {
  process.stderr.write("The recovered key does not match the public key in the app. Do not deploy it.\n");
  process.exit(1);
}

process.stderr.write(
  `Recovered the signing key and it matches the app's public key (${derivedPub.length}-byte SPKI).\n` +
    "The PEM is on stdout: pipe it into the secret, do not save it to a file or a chat.\n"
);
process.stdout.write(privateKeyPem);
