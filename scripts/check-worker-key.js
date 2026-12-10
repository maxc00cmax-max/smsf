"use strict";

// Proves that the signing key about to be deployed is the key phones already trust.
//
// It signs a throwaway token with the private key and verifies it against the public key
// compiled into OfflineTokenEngine.kt. If those two disagree, every licence the backend issues
// would be refused by every installed app, and that is much better found here than in a shop.
//
// Usage: node scripts/check-worker-key.js /path/to/private.pem
// Prints the app's key fingerprint and the verdict. Never prints the private key.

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

function main() {
  const keyPath = process.argv[2];
  if (!keyPath) {
    console.error("usage: node scripts/check-worker-key.js /path/to/private.pem");
    process.exit(2);
  }
  const privatePem = readFileSync(keyPath, "utf8").trim();
  const publicPem = appPublicKeyPem();
  const spki = crypto.createPublicKey(publicPem).export({ type: "spki", format: "der" });
  const fingerprint = crypto.createHash("sha256").update(spki).digest("hex");
  console.log("app public key fingerprint:", fingerprint);

  const signed = licenseToken.signLicenseToken({
    privateKeyPem: privatePem,
    deviceBound: false,
    targetDeviceId: "",
    issuedAtMs: Date.now(),
    durationDays: 30
  });
  const checked = licenseToken.verifyLicenseToken(signed.token, publicPem, Date.now());
  console.log("signed token verifies against the app key:", checked.valid, checked.valid ? "" : checked.reason);
  process.exit(checked.valid ? 0 : 1);
}

main();
