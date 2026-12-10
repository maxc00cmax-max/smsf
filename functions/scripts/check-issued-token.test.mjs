"use strict";

// The end-to-end check is what tells an operator the deployed backend signs tokens the app
// accepts. If it ever passes a bad token, a broken release looks fine; so it is tested here.

import test from "node:test";
import assert from "node:assert/strict";
import crypto from "node:crypto";
import { execFileSync } from "node:child_process";
import { mkdtempSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { signLicenseToken } from "../licenseToken.js";

const here = dirname(fileURLToPath(import.meta.url));
const script = join(here, "check-issued-token.mjs");

function fixture() {
  const { privateKey, publicKey } = crypto.generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  const der = publicKey.export({ type: "spki", format: "der" });
  const mask = crypto.randomBytes(der.length);
  const xored = Buffer.alloc(der.length);
  for (let i = 0; i < der.length; i++) xored[i] = mask[i] ^ der[i];
  const source = [
    "package com.example.security",
    "class OfflineTokenEngine {",
    "    companion object {",
    `        private const val PUB_MASK_HEX =\n            "${mask.toString("hex")}"`,
    `        private const val PUB_XOR_HEX =\n            "${xored.toString("hex")}"`,
    "    }",
    "}",
    ""
  ].join("\n");
  const dir = mkdtempSync(join(tmpdir(), "hisn-check-"));
  const path = join(dir, "OfflineTokenEngine.kt");
  writeFileSync(path, source);
  return {
    path,
    privatePem: privateKey.export({ type: "pkcs8", format: "pem" })
  };
}

function run({ sourcePath, token }) {
  return execFileSync("node", [script, "--app-source", sourcePath], {
    input: `${token}\n`,
    encoding: "utf8",
    stdio: ["pipe", "pipe", "pipe"]
  });
}

test("a token the app's key signed passes and reports its dates", () => {
  const f = fixture();
  const issued = Date.now();
  const signed = signLicenseToken({
    privateKeyPem: f.privatePem,
    deviceBound: true,
    targetDeviceId: "DEV-ABCD-EFGH-JKMN",
    issuedAtMs: issued,
    durationDays: 30
  });
  const out = JSON.parse(run({ sourcePath: f.path, token: signed.token }));
  assert.equal(out.valid, true);
  assert.equal(out.deviceBound, true);
  assert.equal(out.expiresAt, new Date(Math.floor(issued / 1000) * 1000 + 30 * 86_400_000).toISOString());
});

test("a token signed by some other key is refused", () => {
  const f = fixture();
  const other = crypto.generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  const signed = signLicenseToken({
    privateKeyPem: other.privateKey.export({ type: "pkcs8", format: "pem" }),
    deviceBound: false,
    targetDeviceId: "ANY-DEVICE",
    issuedAtMs: Date.now(),
    durationDays: 30
  });
  assert.throws(
    () => run({ sourcePath: f.path, token: signed.token }),
    (err) => {
      assert.notEqual(err.status, 0);
      assert.match(String(err.stderr || ""), /signature/);
      return true;
    }
  );
});

test("something that is not a token is refused", () => {
  const f = fixture();
  assert.throws(
    () => run({ sourcePath: f.path, token: "hello" }),
    (err) => {
      assert.notEqual(err.status, 0);
      assert.match(String(err.stderr || ""), /not an HF1 token/);
      return true;
    }
  );
});
