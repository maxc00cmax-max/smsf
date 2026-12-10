"use strict";

// Licence token signing, server side.
//
// The Android app used to carry the ECDSA private key (PBKDF2 + AES-GCM) and sign licences
// itself. It now verifies only: this module holds the one place a token is created, and the
// private key lives in Secret Manager (LICENSE_SIGNING_KEY), never in a build.
//
// Wire format is unchanged so every installed app keeps verifying what it already trusts:
//   "HF1." + base64url( uint16 sigLen | payload(30) | DER ECDSA signature )
//   payload = version(1) | flags(1) | deviceHash(8) | issuedSec(8 BE) | expiresSec(8 BE) | nonce(4)

const crypto = require("node:crypto");

const TOKEN_PREFIX = "HF1.";
const PROTOCOL_VERSION = 1;
const PAYLOAD_SIZE = 30;
const SIGNATURE_ALGO = "sha256";
const DAY_MS = 86_400_000;
const MIN_DURATION_DAYS = 1;
const MAX_DURATION_DAYS = 3650;
const ANY_DEVICE = "ANY-DEVICE";

class LicenseTokenError extends Error {
  constructor(code, message) {
    super(message);
    this.name = "LicenseTokenError";
    this.code = code;
  }
}

// Mirrors DeviceFingerprintProvider.normalizeDeviceId in the app: same order of edits, so the
// hash the server signs is the hash the phone recomputes.
function normalizeDeviceId(input) {
  const raw = String(input || "").trim();
  const cleaned = raw
    .toUpperCase()
    .replace(/^DEV-/, "")
    .replace(/-/g, "")
    .replace(/ /g, "")
    .replace(/O/g, "0")
    .replace(/I/g, "1")
    .replace(/L/g, "1");
  if (cleaned.length === 12) {
    return `DEV-${cleaned.slice(0, 4)}-${cleaned.slice(4, 8)}-${cleaned.slice(8, 12)}`;
  }
  return raw.toUpperCase();
}

function deviceHash8(deviceId) {
  return crypto
    .createHash("sha256")
    .update(normalizeDeviceId(deviceId), "utf8")
    .digest()
    .subarray(0, 8);
}

function buildPayload({ deviceBound, deviceHash, issuedSec, expiresSec, nonce }) {
  if (!Buffer.isBuffer(deviceHash) || deviceHash.length !== 8) {
    throw new LicenseTokenError("bad_device_hash", "device hash must be 8 bytes");
  }
  if (!Buffer.isBuffer(nonce) || nonce.length !== 4) {
    throw new LicenseTokenError("bad_nonce", "nonce must be 4 bytes");
  }
  const buf = Buffer.alloc(PAYLOAD_SIZE);
  let at = 0;
  buf.writeUInt8(PROTOCOL_VERSION, at);
  at += 1;
  buf.writeUInt8(deviceBound ? 0x01 : 0x00, at);
  at += 1;
  deviceHash.copy(buf, at);
  at += 8;
  buf.writeBigInt64BE(BigInt(issuedSec), at);
  at += 8;
  buf.writeBigInt64BE(BigInt(expiresSec), at);
  at += 8;
  nonce.copy(buf, at);
  return buf;
}

function encodePacket(payload, signature) {
  if (signature.length > 0xffff) {
    throw new LicenseTokenError("bad_signature", "signature too long");
  }
  const packet = Buffer.alloc(2 + payload.length + signature.length);
  packet.writeUInt16BE(signature.length, 0);
  payload.copy(packet, 2);
  signature.copy(packet, 2 + payload.length);
  return `${TOKEN_PREFIX}${packet.toString("base64url")}`;
}

function tokenHashHex(token) {
  return crypto.createHash("sha256").update(String(token), "utf8").digest("hex");
}

function previewToken(token) {
  const text = String(token);
  return text.length > 14 ? `${text.slice(0, 8)}...${text.slice(-4)}` : text;
}

function validateIssueRequest(body, nowMs) {
  const b = body || {};
  const label = typeof b.label === "string" ? b.label.trim().slice(0, 80) : "";
  const deviceBound = b.deviceBound === true;
  const durationDays = Number(b.durationDays);
  const requestId = typeof b.requestId === "string" ? b.requestId.trim() : "";
  const targetDeviceId = deviceBound
    ? normalizeDeviceId(typeof b.targetDeviceId === "string" ? b.targetDeviceId : "")
    : ANY_DEVICE;

  if (!label) {
    throw new LicenseTokenError("missing_label", "label is required");
  }
  if (!Number.isInteger(durationDays) || durationDays < MIN_DURATION_DAYS || durationDays > MAX_DURATION_DAYS) {
    throw new LicenseTokenError("bad_duration", "durationDays must be a whole number of days in range");
  }
  if (deviceBound && !/^DEV-[0-9A-Z]{4}-[0-9A-Z]{4}-[0-9A-Z]{4}$/.test(targetDeviceId)) {
    throw new LicenseTokenError("bad_device_id", "targetDeviceId must be a device id");
  }
  if (!/^[A-Za-z0-9_-]{8,64}$/.test(requestId)) {
    throw new LicenseTokenError("bad_request_id", "requestId must be 8-64 url-safe characters");
  }
  if (!Number.isFinite(nowMs)) {
    throw new LicenseTokenError("bad_clock", "clock is not usable");
  }
  return {
    label,
    deviceBound,
    targetDeviceId,
    durationDays,
    durationLabel: durationLabelFor(durationDays),
    requestId,
    issuedAtMs: Math.floor(nowMs / 1000) * 1000,
    expiresAtMs: Math.floor(nowMs / 1000) * 1000 + durationDays * DAY_MS
  };
}

function durationLabelFor(days) {
  if (days % 365 === 0) return days === 365 ? "سنة" : `${days / 365} سنة`;
  if (days % 30 === 0) return days === 30 ? "شهر" : `${days / 30} شهر`;
  return `${days} يوم`;
}

function signLicenseToken({ privateKeyPem, deviceBound, targetDeviceId, issuedAtMs, durationDays, nonce }) {
  if (!privateKeyPem || typeof privateKeyPem !== "string") {
    throw new LicenseTokenError("missing_signing_key", "LICENSE_SIGNING_KEY is not configured");
  }
  if (!Number.isInteger(durationDays) || durationDays < MIN_DURATION_DAYS || durationDays > MAX_DURATION_DAYS) {
    throw new LicenseTokenError("bad_duration", "durationDays must be a whole number of days in range");
  }
  const issuedSec = Math.floor(issuedAtMs / 1000);
  const expiresSec = issuedSec + durationDays * (DAY_MS / 1000);
  const deviceHash = deviceBound ? deviceHash8(targetDeviceId) : Buffer.alloc(8);
  const nonceBytes = nonce || crypto.randomBytes(4);

  const payload = buildPayload({
    deviceBound,
    deviceHash,
    issuedSec,
    expiresSec,
    nonce: nonceBytes
  });
  const signature = crypto.sign(SIGNATURE_ALGO, payload, {
    key: privateKeyPem,
    dsaEncoding: "der"
  });
  const token = encodePacket(payload, signature);
  return {
    token,
    tokenHash: tokenHashHex(token),
    tokenPreview: previewToken(token),
    issuedAtMs: issuedSec * 1000,
    expiresAtMs: expiresSec * 1000,
    deviceBound,
    targetDeviceId: deviceBound ? normalizeDeviceId(targetDeviceId) : ANY_DEVICE
  };
}

function parseLicenseToken(token) {
  const text = String(token || "");
  const at = text.indexOf(TOKEN_PREFIX);
  if (at < 0) return null;
  const body = text.slice(at + TOKEN_PREFIX.length);
  let packet;
  try {
    packet = Buffer.from(body, "base64url");
  } catch {
    return null;
  }
  if (packet.length < 2 + PAYLOAD_SIZE + 8) return null;
  const sigLen = packet.readUInt16BE(0);
  if (packet.length !== 2 + PAYLOAD_SIZE + sigLen) return null;
  const payload = packet.subarray(2, 2 + PAYLOAD_SIZE);
  const signature = packet.subarray(2 + PAYLOAD_SIZE);
  return {
    payload,
    signature,
    version: payload.readUInt8(0),
    flags: payload.readUInt8(1),
    deviceBound: (payload.readUInt8(1) & 0x01) !== 0,
    deviceHash: payload.subarray(2, 10),
    issuedSec: Number(payload.readBigInt64BE(10)),
    expiresSec: Number(payload.readBigInt64BE(18)),
    nonce: payload.subarray(26, 30)
  };
}

function verifyLicenseToken(token, publicKeyPem, nowMs) {
  const parsed = parseLicenseToken(token);
  if (!parsed) return { valid: false, reason: "format" };
  if (parsed.version !== PROTOCOL_VERSION) return { valid: false, reason: "version" };
  const sigOk = crypto.verify(SIGNATURE_ALGO, parsed.payload, publicKeyPem, parsed.signature);
  if (!sigOk) return { valid: false, reason: "signature" };
  if (nowMs !== undefined && Math.floor(nowMs / 1000) >= parsed.expiresSec) {
    return { valid: false, reason: "expired", expiresAtMs: parsed.expiresSec * 1000 };
  }
  return {
    valid: true,
    issuedAtMs: parsed.issuedSec * 1000,
    expiresAtMs: parsed.expiresSec * 1000,
    deviceBound: parsed.deviceBound,
    deviceHashHex: parsed.deviceHash.toString("hex").toUpperCase()
  };
}

module.exports = {
  TOKEN_PREFIX,
  PROTOCOL_VERSION,
  PAYLOAD_SIZE,
  ANY_DEVICE,
  DAY_MS,
  MIN_DURATION_DAYS,
  MAX_DURATION_DAYS,
  LicenseTokenError,
  normalizeDeviceId,
  deviceHash8,
  buildPayload,
  durationLabelFor,
  validateIssueRequest,
  signLicenseToken,
  parseLicenseToken,
  verifyLicenseToken,
  tokenHashHex,
  previewToken
};
