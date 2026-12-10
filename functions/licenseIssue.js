"use strict";

// The licence issue flow, extracted from index.js so the idempotency rules can be tested
// without Firebase. The route handler supplies db, the signing key and the audit recorder.
//
// Why a marker document: the first version looked for an existing licence with the same
// requestId and then created one. Two retries that arrived together both saw nothing, both
// signed, and because the token hash includes a random nonce they landed on two different
// documents: one shop order, two licences. The marker is keyed by requestId inside a
// transaction, so exactly one caller wins and the loser is answered with the winner's token.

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

  let outcome;
  try {
    outcome = await db.runTransaction(async (tx) => {
      const marker = await tx.get(requestRef);
      if (marker && marker.exists) {
        const existing = marker.data() || {};
        return {
          kind: typeof existing.token === "string" ? "duplicate" : "conflict",
          record: existing
        };
      }
      const licenceRef = db.collection("licenses").doc(signed.tokenHash);
      tx.create(licenceRef, record);
      tx.set(requestRef, {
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
      });
      return { kind: "created", record };
    });
  } catch (err) {
    if (err && (err.code === 6 || String(err.message || "").includes("ALREADY_EXISTS"))) {
      return { status: 409, body: { ok: false, error: "الترخيص مسجل مسبقاً" } };
    }
    throw err;
  }

  if (outcome.kind === "duplicate") return { status: 200, body: duplicateBody(outcome.record) };
  if (outcome.kind === "conflict") {
    return { status: 409, body: { ok: false, error: "الطلب مسجل مسبقاً" } };
  }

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
