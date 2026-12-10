"use strict";

// The licence issue flow, extracted from index.js so the idempotency rules can be tested
// without Firebase. The route handler supplies db, the signing key and the audit recorder.
//
// Why a marker document: the first version looked for an existing licence with the same
// requestId and then created one. Two retries that arrived together both saw nothing, both
// signed, and because the token hash includes a random nonce they landed on two different
// documents: one shop order, two licences. The marker is keyed by requestId and created with a
// single conditional insert, so exactly one caller wins and the loser is answered with the
// winner's token. (On Firestore this was a transaction; D1 has none, and one statement that
// cannot interleave is the stronger form of the same guarantee.)

const licenseToken = require("./licenseToken.js");

const REQUEST_COLLECTION = "license_requests";
const REQUEST_RETENTION_MS = 30 * 24 * 60 * 60 * 1000;

function issuedBody(record) {
  return {
    ok: true,
    token: record.token,
    tokenHash: record.tokenHash,
    tokenPreview: record.tokenPreview,
    issuedAtMs: record.issuedAtMs,
    expiresAtMs: record.expiresAtMs,
    deviceBound: record.deviceBound === true,
    targetDeviceId: record.targetDeviceId || ""
  };
}

function duplicateBody(record) {
  return { ...issuedBody(record), duplicate: true };
}

// Licences issued before the marker existed carry requestId on the licence row itself.
// Keeping this lookup means a retry that started against the old code still lands on the
// same licence instead of issuing a second one.
async function findLegacyIssue(db, requestId) {
  try {
    const snap = await db.collection("licenses").where("requestId", "==", requestId).limit(1).get();
    if (!snap || snap.empty) return null;
    const data = (snap.docs[0] && snap.docs[0].data()) || {};
    return typeof data.token === "string" ? data : null;
  } catch {
    return null;
  }
}

async function handleLicenseIssue({
  db,
  body,
  nowMs = Date.now(),
  privateKeyPem,
  recordAudit,
  actor = {}
}) {
  let issue;
  try {
    issue = licenseToken.validateIssueRequest(body || {}, nowMs);
  } catch (err) {
    return {
      status: 400,
      body: { ok: false, error: "بيانات الترخيص غير صالحة", code: (err && err.code) || "invalid" }
    };
  }

  const requestRef = db.collection(REQUEST_COLLECTION).doc(issue.requestId);
  const seen = await requestRef.get().catch(() => null);
  if (seen && seen.exists) {
    const record = seen.data() || {};
    if (typeof record.token === "string") {
      return { status: 200, body: duplicateBody(record) };
    }
    return { status: 409, body: { ok: false, error: "الطلب مسجل مسبقاً" } };
  }

  const legacy = await findLegacyIssue(db, issue.requestId);
  if (legacy) return { status: 200, body: duplicateBody(legacy) };

  let signed;
  try {
    signed = licenseToken.signLicenseToken({
      privateKeyPem,
      deviceBound: issue.deviceBound,
      targetDeviceId: issue.targetDeviceId,
      issuedAtMs: issue.issuedAtMs,
      durationDays: issue.durationDays
    });
  } catch (err) {
    if (err && err.code === "missing_signing_key") {
      return { status: 503, body: { ok: false, error: "مفتاح التوقيع غير مهيأ على السيرفر" } };
    }
    throw err;
  }

  const record = {
    tokenHash: signed.tokenHash,
    tokenPreview: signed.tokenPreview,
    token: signed.token,
    requestId: issue.requestId,
    label: issue.label,
    targetDeviceId: signed.targetDeviceId,
    deviceBound: signed.deviceBound,
    durationLabel: issue.durationLabel,
    status: "active",
    issuedAtMs: signed.issuedAtMs,
    expiresAtMs: signed.expiresAtMs,
    boundDeviceId: "",
    createdAtMs: nowMs,
    updatedAtMs: nowMs
  };

  const marker = {
    tokenHash: signed.tokenHash,
    token: signed.token,
    tokenPreview: signed.tokenPreview,
    issuedAtMs: signed.issuedAtMs,
    expiresAtMs: signed.expiresAtMs,
    deviceBound: signed.deviceBound,
    targetDeviceId: signed.targetDeviceId,
    label: issue.label,
    requestId: issue.requestId,
    createdAtMs: nowMs,
    expireAt: new Date(nowMs + REQUEST_RETENTION_MS)
  };

  // The marker goes in first and is the guard. The licence is written only by the caller that
  // created it, so a loser cannot leave a second licence behind.
  const won = await db.insertIfAbsent(REQUEST_COLLECTION, issue.requestId, marker);
  if (!won) {
    const existing = (await requestRef.get()).data() || {};
    if (typeof existing.token === "string") {
      return { status: 200, body: duplicateBody(existing) };
    }
    return { status: 409, body: { ok: false, error: "الطلب مسجل مسبقاً" } };
  }
  await db.collection("licenses").doc(signed.tokenHash).set(record);

  if (typeof recordAudit === "function") {
    await recordAudit({
      action: "license_issue",
      session: actor.session,
      source: actor.source,
      target: signed.tokenHash,
      detail: {
        label: issue.label,
        durationDays: issue.durationDays,
        deviceBound: signed.deviceBound,
        targetDeviceId: signed.targetDeviceId
      },
      nowMs
    });
  }

  return { status: 200, body: issuedBody(record) };
}

module.exports = {
  REQUEST_COLLECTION,
  REQUEST_RETENTION_MS,
  findLegacyIssue,
  handleLicenseIssue
};
