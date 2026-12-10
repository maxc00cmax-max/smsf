"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const { readFileSync } = require("node:fs");
const { join } = require("node:path");
const licenseToken = require("../src/licenseToken.js");

const here = __dirname;

// The public key compiled into the Android app, read from the app source so this test cannot
// drift away from what phones actually trust.
const APP_SOURCE = join(here, "..", "..", "app", "src", "main", "java", "com", "example", "security", "OfflineTokenEngine.kt");

function appPublicKeyPem() {
  const source = readFileSync(APP_SOURCE, "utf8");
  const constant = (name) => {
    const match = new RegExp(`const val ${name} =\\s*\\n?\\s*"([0-9a-fA-F]+)"`).exec(source);
    assert.ok(match, `${name} is missing from OfflineTokenEngine.kt`);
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

function testKeyPair() {
  const { privateKey, publicKey } = crypto.generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  return {
    privatePem: privateKey.export({ type: "pkcs8", format: "pem" }),
    publicPem: publicKey.export({ type: "spki", format: "pem" })
  };
}

test("the public key compiled into the app is a usable P-256 key", () => {
  const key = crypto.createPublicKey({ key: appPublicKeyPem(), format: "pem" });
  assert.equal(key.asymmetricKeyType, "ec");
  assert.equal(key.asymmetricKeyDetails.namedCurve, "prime256v1");
});

test("a signed token verifies with the matching public key", () => {
  const { privatePem, publicPem } = testKeyPair();
  const issued = Date.now();
  const signed = licenseToken.signLicenseToken({
    privateKeyPem: privatePem,
    deviceBound: true,
    targetDeviceId: "DEV-ABCD-EFGH-JKMN",
    issuedAtMs: issued,
    durationDays: 30
  });
  const checked = licenseToken.verifyLicenseToken(signed.token, publicPem, issued + 1000);
  assert.equal(checked.valid, true);
  assert.equal(checked.deviceBound, true);
  assert.equal(checked.expiresAtMs, Math.floor(issued / 1000) * 1000 + 30 * 86_400_000);
});

test("a token signed by the wrong key is rejected", () => {
  const signing = testKeyPair();
  const other = testKeyPair();
  const signed = licenseToken.signLicenseToken({
    privateKeyPem: signing.privatePem,
    deviceBound: false,
    targetDeviceId: "ANY-DEVICE",
    issuedAtMs: Date.now(),
    durationDays: 7
  });
  assert.equal(licenseToken.verifyLicenseToken(signed.token, other.publicPem).reason, "signature");
});

test("an edited payload no longer verifies", () => {
  const { privatePem, publicPem } = testKeyPair();
  const signed = licenseToken.signLicenseToken({
    privateKeyPem: privatePem,
    deviceBound: true,
    targetDeviceId: "DEV-ABCD-EFGH-JKMN",
    issuedAtMs: Date.now(),
    durationDays: 365
  });
  const parsed = licenseToken.parseLicenseToken(signed.token);
  const payload = Buffer.from(parsed.payload);
  payload.writeBigInt64BE(BigInt(parsed.expiresSec + 86_400), 18);
  const forged = licenseToken
    .parseLicenseToken(signed.token)
    .signature.toString("base64url");
  const packet = Buffer.alloc(2 + payload.length + parsed.signature.length);
  packet.writeUInt16BE(parsed.signature.length, 0);
  payload.copy(packet, 2);
  parsed.signature.copy(packet, 2 + payload.length);
  assert.equal(forged.length > 0, true);
  const tampered = `HF1.${packet.toString("base64url")}`;
  assert.equal(licenseToken.verifyLicenseToken(tampered, publicPem).reason, "signature");
});

test("the wire format matches what the app parses byte for byte", () => {
  const { privatePem } = testKeyPair();
  const issued = 1_700_000_000_000;
  const nonce = Buffer.from([1, 2, 3, 4]);
  const signed = licenseToken.signLicenseToken({
    privateKeyPem: privatePem,
    deviceBound: true,
    targetDeviceId: "DEV-ABCD-EFGH-JKMN",
    issuedAtMs: issued,
    durationDays: 1,
    nonce
  });
  assert.ok(signed.token.startsWith("HF1."));
  assert.equal(/[=+/]/.test(signed.token.slice(4)), false, "base64url without padding");

  const packet = Buffer.from(signed.token.slice(4), "base64url");
  const sigLen = packet.readUInt16BE(0);
  assert.equal(packet.length, 2 + 30 + sigLen);
  assert.equal(packet.readUInt8(2), 1, "protocol version");
  assert.equal(packet.readUInt8(3), 0x01, "device-bound flag");
  assert.deepEqual(
    packet.subarray(4, 12),
    licenseToken.deviceHash8("DEV-ABCD-EFGH-JKMN"),
    "device hash at offset 2..10 of the payload"
  );
  assert.equal(Number(packet.readBigInt64BE(12)), 1_700_000_000, "issued seconds, big endian");
  assert.equal(Number(packet.readBigInt64BE(20)), 1_700_000_000 + 86_400, "expiry seconds");
  assert.deepEqual(packet.subarray(28, 32), nonce, "nonce is the last 4 payload bytes");
});

test("an unbound licence carries a zero device hash and ANY-DEVICE", () => {
  const { privatePem, publicPem } = testKeyPair();
  const signed = licenseToken.signLicenseToken({
    privateKeyPem: privatePem,
    deviceBound: false,
    targetDeviceId: "DEV-ABCD-EFGH-JKMN",
    issuedAtMs: Date.now(),
    durationDays: 30
  });
  const parsed = licenseToken.parseLicenseToken(signed.token);
  assert.deepEqual([...parsed.deviceHash], [0, 0, 0, 0, 0, 0, 0, 0]);
  assert.equal(signed.targetDeviceId, "ANY-DEVICE");
  assert.equal(licenseToken.verifyLicenseToken(signed.token, publicPem).deviceBound, false);
});

test("an expired token reports expiry and the app-side timestamp", () => {
  const { privatePem, publicPem } = testKeyPair();
  const issued = Date.now();
  const signed = licenseToken.signLicenseToken({
    privateKeyPem: privatePem,
    deviceBound: false,
    targetDeviceId: "ANY-DEVICE",
    issuedAtMs: issued,
    durationDays: 1
  });
  const checked = licenseToken.verifyLicenseToken(signed.token, publicPem, issued + 2 * 86_400_000);
  assert.equal(checked.valid, false);
  assert.equal(checked.reason, "expired");
});

test("device ids normalize the way the app normalizes them", () => {
  assert.equal(licenseToken.normalizeDeviceId("dev-abcd-efgh-jkmn"), "DEV-ABCD-EFGH-JKMN");
  assert.equal(licenseToken.normalizeDeviceId("  DEV-ABCD-EFGH-JKMN  "), "DEV-ABCD-EFGH-JKMN");
  // O -> 0, I -> 1, L -> 1, as DeviceFingerprintProvider does before hashing.
  assert.equal(licenseToken.normalizeDeviceId("DEV-ABCD-EFGH-JK0N"), "DEV-ABCD-EFGH-JK0N");
  assert.equal(licenseToken.normalizeDeviceId("DEV-ABCD-EFGH-JKON"), "DEV-ABCD-EFGH-JK0N");
  assert.equal(licenseToken.normalizeDeviceId("dev-abcd-efgh-jk1n"), "DEV-ABCD-EFGH-JK1N");
  assert.equal(licenseToken.normalizeDeviceId("DEV-ABCD-EFGH-JKLN"), "DEV-ABCD-EFGH-JK1N");
});

test("the device hash is the first 8 bytes of sha256 over the normalized id", () => {
  const expected = crypto
    .createHash("sha256")
    .update("DEV-ABCD-EFGH-JKMN", "utf8")
    .digest()
    .subarray(0, 8);
  assert.deepEqual(licenseToken.deviceHash8("dev-abcd-efgh-jkmn"), expected);
});

test("issue requests are validated before anything is signed", () => {
  const now = 1_700_000_000_000;
  const good = licenseToken.validateIssueRequest(
    { label: "عميل", deviceBound: true, targetDeviceId: "dev-abcd-efgh-jkmn", durationDays: 30, requestId: "req-12345678" },
    now
  );
  assert.equal(good.targetDeviceId, "DEV-ABCD-EFGH-JKMN");
  assert.equal(good.expiresAtMs, now + 30 * 86_400_000);
  assert.equal(good.durationLabel, "شهر");

  const cases = [
    [{ label: "", durationDays: 30, requestId: "req-12345678" }, "missing_label"],
    [{ label: "x", durationDays: 0, requestId: "req-12345678" }, "bad_duration"],
    [{ label: "x", durationDays: 3651, requestId: "req-12345678" }, "bad_duration"],
    [{ label: "x", durationDays: 1.5, requestId: "req-12345678" }, "bad_duration"],
    [{ label: "x", durationDays: 30, requestId: "short" }, "bad_request_id"],
    [{ label: "x", durationDays: 30, requestId: "req-12345678", deviceBound: true, targetDeviceId: "nope" }, "bad_device_id"]
  ];
  for (const [body, code] of cases) {
    assert.throws(() => licenseToken.validateIssueRequest(body, now), (err) => err.code === code);
  }
});

test("signing without a configured key is a clear error, not a crash", () => {
  assert.throws(
    () =>
      licenseToken.signLicenseToken({
        privateKeyPem: "",
        deviceBound: false,
        targetDeviceId: "ANY-DEVICE",
        issuedAtMs: Date.now(),
        durationDays: 30
      }),
    (err) => err.code === "missing_signing_key"
  );
});

test("token hash and preview match the values the app used to send", () => {
  const { privatePem } = testKeyPair();
  const signed = licenseToken.signLicenseToken({
    privateKeyPem: privatePem,
    deviceBound: false,
    targetDeviceId: "ANY-DEVICE",
    issuedAtMs: Date.now(),
    durationDays: 30
  });
  assert.equal(
    signed.tokenHash,
    crypto.createHash("sha256").update(signed.token, "utf8").digest("hex")
  );
  assert.equal(signed.tokenPreview, `${signed.token.slice(0, 8)}...${signed.token.slice(-4)}`);
});
