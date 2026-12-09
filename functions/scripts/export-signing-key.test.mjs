"use strict";

// The migration that moves the signing key out of the app is a one-shot script that has to be
// right the first time: if it prints the wrong key the deployment is broken, and if it prints a
// key for a wrong token the operator would ship a signing key nobody can match. So it is run here
// against a blob built the way the old build built it.

import test from "node:test";
import assert from "node:assert/strict";
import crypto from "node:crypto";
import { execFileSync } from "node:child_process";
import { mkdtempSync, writeFileSync, readFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const script = join(here, "export-signing-key.mjs");
const AAD = "HSN-ADMIN-ECDSA-P256-V1";

function buildFixture(token) {
  const { privateKey } = crypto.generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  const pkcs8 = privateKey.export({ type: "pkcs8", format: "der" });
  const salt = crypto.randomBytes(16);
  const iv = crypto.randomBytes(12);
  const key = crypto.pbkdf2Sync(token, salt, 65000, 32, "sha256");
  const cipher = crypto.createCipheriv("aes-256-gcm", key, iv);
  cipher.setAAD(Buffer.from(AAD, "utf8"));
  const sealed = Buffer.concat([cipher.update(pkcs8), cipher.final(), cipher.getAuthTag()]);
  const pub = crypto.createPublicKey(privateKey).export({ type: "spki", format: "der" });
  const mask = crypto.randomBytes(pub.length);
  const xored = Buffer.alloc(pub.length);
  for (let i = 0; i < pub.length; i++) xored[i] = mask[i] ^ pub[i];

  const source = [
    "package com.example.security",
    "class OfflineTokenEngine {",
    "    companion object {",
    `        private const val PUB_MASK_HEX =\n            "${mask.toString("hex")}"`,
    `        private const val PUB_XOR_HEX =\n            "${xored.toString("hex")}"`,
    `        private const val ADMIN_SALT_HEX = "${salt.toString("hex")}"`,
    `        private const val ADMIN_IV_HEX = "${iv.toString("hex")}"`,
    `        private const val ADMIN_CT_HEX =\n            "${sealed.toString("hex")}"`,
    "    }",
    "}",
    ""
  ].join("\n");

  const dir = mkdtempSync(join(tmpdir(), "hisn-key-"));
  const path = join(dir, "OfflineTokenEngine.kt");
  writeFileSync(path, source);
  return {
    path,
    expectedPem: privateKey.export({ type: "pkcs8", format: "pem" })
  };
}

function run({ sourcePath, token }) {
  return execFileSync("node", [script, "--source-file", sourcePath], {
    input: `${token}\n`,
    encoding: "utf8",
    stdio: ["pipe", "pipe", "pipe"]
  });
}

test("the script recovers exactly the key the app used to hold", () => {
  const token = "ADMSHIELD-SCRIPT-TEST-TOKEN";
  const fixture = buildFixture(token);
  const pem = run({ sourcePath: fixture.path, token });
  assert.equal(pem, fixture.expectedPem);
  assert.ok(pem.includes("BEGIN PRIVATE KEY"));
});

test("a token with different dashes and spacing still works", () => {
  const token = "ADM-SHIELD-0000-1111";
  const fixture = buildFixture("ADMSHIELD00001111");
  const pem = run({ sourcePath: fixture.path, token });
  assert.equal(pem, fixture.expectedPem);
});

test("the wrong token prints nothing and fails", () => {
  const fixture = buildFixture("ADMSHIELD-RIGHT-TOKEN");
  assert.throws(
    () => run({ sourcePath: fixture.path, token: "ADMSHIELD-WRONG-TOKEN" }),
    (err) => {
      assert.notEqual(err.status, 0);
      assert.equal(String(err.stdout || ""), "");
      return true;
    }
  );
});

test("a blob whose public key does not match the private key is refused", () => {
  const token = "ADMSHIELD-MISMATCHED-KEYS";
  const fixture = buildFixture(token);
  const source = readFileSync(fixture.path, "utf8").replace(
    /private const val PUB_XOR_HEX =\n\s+"[0-9a-f]+"/,
    `private const val PUB_XOR_HEX =\n            "${"ab".repeat(91)}"`
  );
  writeFileSync(fixture.path, source);
  assert.throws(
    () => run({ sourcePath: fixture.path, token }),
    (err) => {
      assert.notEqual(err.status, 0);
      assert.match(String(err.stderr || ""), /does not match/);
      return true;
    }
  );
});
