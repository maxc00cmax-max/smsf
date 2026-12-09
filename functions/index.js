const crypto = require("node:crypto");
const { onRequest } = require("firebase-functions/v2/https");
const { initializeApp } = require("firebase-admin/app");
const { getFirestore } = require("firebase-admin/firestore");
const telegram = require("./telegram.js");
const channelApi = require("./channelApi.js");
const adminAuth = require("./adminAuth.js");
const licenseToken = require("./licenseToken.js");

const DATABASE_ID = "ai-studio-android-e9ee36e3-1eb6-4d1d-a88a-b927da0c853b";
const ADMIN_PUB_MASK_HEX =
  "ad26b3f73472119053abe1cd7fcee8c6f4eee1b47fb7b0c04f66ec47373df72684681ca14966b6b0584b0c0e0744045944ab4f3d392b8c8aa4c162b796c03a0ebfcaf5dc5f88202326c24bd48c2709d0ed1973deb6ee08f9256d40";
const ADMIN_PUB_XOR_HEX =
  "9d7f83e432753b161b65dccf7ec8e0ec72a62f897cb6b7c30d66e876453d7424bacdb6241e46f61daadac8fb163bff192fe369536e22c4859693b61fdba5e5b67a25a6fd406426cd305a783fbcb5c31d373795e530779d5ec3fba9";

const app = initializeApp();
const db = getFirestore(app, DATABASE_ID);

function getAdminPublicKey() {
  const mask = Buffer.from(ADMIN_PUB_MASK_HEX, "hex");
  const xored = Buffer.from(ADMIN_PUB_XOR_HEX, "hex");
  const der = Buffer.alloc(mask.length);
  for (let i = 0; i < mask.length; i++) {
    der[i] = mask[i] ^ xored[i];
  }
  return crypto.createPublicKey({ key: der, format: "der", type: "spki" });
}

const ADMIN_PUBLIC_KEY = getAdminPublicKey();

function sha256Hex(value) {
  return crypto.createHash("sha256").update(String(value).trim(), "utf8").digest("hex");
}

// 32-byte AES-256-GCM key for channel secrets, set once per deployment:
//   firebase functions:secrets:set CHANNEL_SECRET_KEY
// without it the Telegram endpoints refuse to store or serve bot tokens.
function readChannelKey() {
  return telegram.decodeChannelKey(process.env.CHANNEL_SECRET_KEY || "");
}


function fromBase64Url(b64) {
  const norm = String(b64).replace(/-/g, "+").replace(/_/g, "/");
  const pad = norm.length % 4 === 0 ? "" : "=".repeat(4 - (norm.length % 4));
  return Buffer.from(norm + pad, "base64");
}

// Session first; the ECDSA path stays for builds that predate server-side signing and is
// removed once every admin phone runs a build that has no key in it.
async function authorizeAdminRequest(req) {
  const session = req.get("x-hisn-session") || "";
  if (session) {
    const ok = await adminAuth.verifySession({ db, session, nowMs: Date.now() });
    if (ok) return { ok: true, mode: "session" };
    return { ok: false, status: 401, error: "انتهت الجلسة، أعد الدخول بكلمة مرور الأدمن" };
  }
  return verifyLegacyAdminSignature(req);
}

async function verifyLegacyAdminSignature(req) {
  const tsHeader = req.get("x-hisn-timestamp") || "";
  const nonceHeader = req.get("x-hisn-nonce") || "";
  const sigHeader = req.get("x-hisn-signature") || "";

  if (
    !/^\d{10,15}$/.test(tsHeader) ||
    !/^[A-Za-z0-9_-]{16,64}$/.test(nonceHeader) ||
    !sigHeader ||
    sigHeader.length > 256
  ) {
    return { ok: false, status: 401, error: "بيانات التوثيق غير مكتملة" };
  }

  const tsMs = Number(tsHeader);
  const nowMs = Date.now();
  if (Math.abs(nowMs - tsMs) > 90_000) {
    return { ok: false, status: 401, error: "انتهت صلاحية توقيت الطلب" };
  }

  const rawBody = req.rawBody ? req.rawBody.toString("utf8") : JSON.stringify(req.body || {});
  if (rawBody.length > 64_000) {
    return { ok: false, status: 413, error: "حجم الطلب يتجاوز الحد المسموح" };
  }
  const bodyHash = sha256Hex(rawBody);
  const canonical = `${req.method.toUpperCase()}|${req.path}|${tsHeader}|${nonceHeader}|${bodyHash}`;

  let sigOk = false;
  try {
    sigOk = crypto.verify(
      "sha256",
      Buffer.from(canonical, "utf8"),
      ADMIN_PUBLIC_KEY,
      fromBase64Url(sigHeader)
    );
  } catch {
    sigOk = false;
  }
  if (!sigOk) {
    return { ok: false, status: 403, error: "توقيع الأدمن مرفوض" };
  }

  const nonceRef = db.collection("replay_nonces").doc(nonceHeader);
  try {
    await db.runTransaction(async (tx) => {
      const existing = await tx.get(nonceRef);
      if (existing.exists) {
        throw new Error("REPLAY");
      }
      tx.set(nonceRef, {
        expiresAtMs: nowMs + 180_000,
        expireAt: new Date(nowMs + 300_000)
      });
    });
  } catch {
    return { ok: false, status: 409, error: "طلب مكرر مرفوض" };
  }

  return { ok: true };
}

function isValidTelegramUrl(url) {
  if (!url) return true;
  if (url.length > 200 || url.includes("..") || url.slice(8).includes("//")) {
    return false;
  }
  return /^https:\/\/(t\.me|telegram\.me)\/[A-Za-z0-9_/+-]{2,120}$/.test(url);
}

async function readSupportConfig() {
  const snap = await db.collection("app_config").doc("support").get();
  if (!snap.exists) {
    return { telegramUrl: "", buttonTitle: "دعم تليجرام", helperMessage: "", enabled: false };
  }
  const d = snap.data() || {};
  return {
    telegramUrl: typeof d.telegramUrl === "string" ? d.telegramUrl : "",
    buttonTitle: typeof d.buttonTitle === "string" ? d.buttonTitle : "دعم تليجرام",
    helperMessage: typeof d.helperMessage === "string" ? d.helperMessage : "",
    enabled: d.enabled === true
  };
}

// CHANNEL_SECRET_KEY must be created before deploy:
//   firebase functions:secrets:set CHANNEL_SECRET_KEY   (32 random bytes, base64)
// It is the AES-256-GCM key that protects every customer's bot token at rest.
// ADMIN_TOKEN_VERIFIER is the PBKDF2 verifier for the Master Admin Token (scripts/make-admin-verifier.mjs).
// LICENSE_SIGNING_KEY is the ECDSA P-256 private key that signs licence tokens
// (scripts/export-signing-key.mjs pulls it out of the old build once).
exports.api = onRequest({
  region: "us-central1",
  cors: false,
  maxInstances: 20,
  secrets: ["CHANNEL_SECRET_KEY", "ADMIN_TOKEN_VERIFIER", "LICENSE_SIGNING_KEY"]
}, async (req, res) => {
  res.set("Cache-Control", "no-store");
  res.set("X-Content-Type-Options", "nosniff");

  try {
    const path = req.path || "/";

    if (req.method === "GET" && path === "/v1/support") {
      const support = await readSupportConfig();
      return res.status(200).json({ support });
    }

    if (req.method === "POST" && path === "/v1/license/activate") {
      const body = req.body || {};
      const token = typeof body.token === "string" ? body.token.trim() : "";
      const deviceId = typeof body.deviceId === "string" ? body.deviceId.trim().slice(0, 64) : "";
      if (
        !token.startsWith("HF1.") ||
        token.length < 32 ||
        token.length > 512 ||
        !/^[A-Z0-9-]{8,64}$/.test(deviceId)
      ) {
        return res.status(400).json({ ok: false, error: "صيغة التوكين أو الجهاز غير صالحة" });
      }
      const hash = sha256Hex(token);
      const licRef = db.collection("licenses").doc(hash);
      const result = await db.runTransaction(async (tx) => {
        const snap = await tx.get(licRef);
        if (!snap.exists) {
          return { ok: false, status: 404, error: "التوكين غير مسجل على السيرفر" };
        }
        const lic = snap.data();
        if (lic.status !== "active") {
          return { ok: false, status: 403, error: "التوكين ملغي من السيرفر" };
        }
        if (typeof lic.expiresAtMs === "number" && Date.now() >= lic.expiresAtMs) {
          return { ok: false, status: 403, error: "التوكين منتهي الصلاحية" };
        }
        if (lic.deviceBound && lic.targetDeviceId && lic.targetDeviceId !== deviceId) {
          return { ok: false, status: 403, error: "التوكين مخصص لجهاز آخر" };
        }
        if (lic.boundDeviceId && lic.boundDeviceId !== deviceId) {
          return { ok: false, status: 403, error: "التوكين مستخدم على جهاز آخر" };
        }
        if (!lic.boundDeviceId) {
          tx.update(licRef, { boundDeviceId: deviceId, updatedAtMs: Date.now() });
        }
        return {
          ok: true,
          status: 200,
          license: {
            status: lic.status,
            expiresAtMs: lic.expiresAtMs,
            deviceBound: Boolean(lic.deviceBound)
          }
        };
      });
      const support = await readSupportConfig();
      if (!result.ok) {
        return res.status(result.status).json({ ok: false, error: result.error, support });
      }
      return res.status(200).json({ ok: true, license: result.license, support });
    }

    if (req.method === "POST" && path === "/v1/license/status") {
      const body = req.body || {};
      const token = typeof body.token === "string" ? body.token.trim() : "";
      const deviceId = typeof body.deviceId === "string" ? body.deviceId.trim().slice(0, 64) : "";
      const support = await readSupportConfig();
      if (!token || token.length > 512) {
        return res.status(200).json({ status: "locked", support });
      }
      const snap = await db.collection("licenses").doc(sha256Hex(token)).get();
      if (!snap.exists) {
        return res.status(200).json({ status: "revoked", support });
      }
      const lic = snap.data();
      if (lic.status !== "active" || (lic.boundDeviceId && (!deviceId || lic.boundDeviceId !== deviceId))) {
        return res.status(200).json({ status: "revoked", support });
      }
      if (typeof lic.expiresAtMs === "number" && Date.now() >= lic.expiresAtMs) {
        return res.status(200).json({ status: "expired", support, channels: channelApi.channelStatusForLicense(lic) });
      }
      return res.status(200).json({ status: "active", support, channels: channelApi.channelStatusForLicense(lic) });
    }

    // The app pulls its Telegram bot token and destination chat here, after activation.
    // Gated on the same licence rules as activation, and throttled per licence.
    if (req.method === "POST" && path === "/v1/channel/credentials") {
      const out = await channelApi.handleChannelCredentials({
        db,
        key: readChannelKey(),
        body: req.body || {},
        now: Date.now()
      });
      return res.status(out.status).json(out.body);
    }

    // The shop finishes the Telegram connection from the app after pressing Start.
    if (req.method === "POST" && path === "/v1/channel/connect") {
      const out = await channelApi.handleChannelConnect({
        db,
        key: readChannelKey(),
        body: req.body || {},
        now: Date.now()
      });
      return res.status(out.status).json(out.body);
    }
    // The admin exchanges the Master Admin Token for a 30-minute session. The token itself
    // never travels on any other request, and nothing reusable is stored in the app.
    if (req.method === "POST" && path === "/v1/admin/session") {
      const source = req.ip || req.get("x-forwarded-for") || "unknown";
      const now = Date.now();
      const throttle = await adminAuth.checkThrottle({ db, source, nowMs: now });
      if (throttle.blocked) {
        res.set("Retry-After", String(Math.ceil(throttle.retryAfterMs / 1000)));
        return res.status(429).json({ ok: false, error: "محاولات كثيرة، انتظر قليلاً" });
      }
      const body = req.body || {};
      const checked = adminAuth.verifyAdminToken({
        verifier: process.env.ADMIN_TOKEN_VERIFIER || "",
        token: typeof body.adminToken === "string" ? body.adminToken : ""
      });
      if (!checked.ok) {
        await adminAuth.recordFailure({ db, source, nowMs: now });
        return res.status(401).json({ ok: false, error: "كلمة مرور الأدمن غير صحيحة" });
      }
      await adminAuth.clearFailures({ db, source });
      const created = await adminAuth.createSession({ db, nowMs: now });
      return res.status(200).json({ ok: true, session: created.session, expiresAtMs: created.expiresAtMs });
    }

    // Every other /v1/admin/* endpoint needs a live session, or the legacy ECDSA request
    // signature that pre-session builds still send.
    if (path.startsWith("/v1/admin/")) {
      const authCheck = await authorizeAdminRequest(req);
      if (!authCheck.ok) {
        return res.status(authCheck.status).json({ ok: false, error: authCheck.error });
      }

      if (req.method === "POST" && path === "/v1/admin/license/issue") {
        const b = req.body || {};
        const now = Date.now();

        // Legacy: a build that still signs on the phone posts the token hash for the record only.
        if (typeof b.tokenHash === "string" && !b.requestId) {
          const tokenHash = /^[a-f0-9]{64}$/.test(b.tokenHash) ? b.tokenHash : "";
          const label = typeof b.label === "string" ? b.label.trim().slice(0, 80) : "";
          const deviceBound = Boolean(b.deviceBound);
          const targetDeviceId = deviceBound
            ? (typeof b.targetDeviceId === "string" ? b.targetDeviceId.trim().slice(0, 64) : "")
            : "ANY-DEVICE";
          const durationLabel = typeof b.durationLabel === "string" ? b.durationLabel.trim().slice(0, 40) : "";
          const tokenPreview = typeof b.tokenPreview === "string" ? b.tokenPreview.trim().slice(0, 24) : "";
          const expiresAtMs = Number(b.expiresAtMs || 0);
          const maxExpiry = now + 10 * 365 * 86_400_000;
          if (
            !tokenHash ||
            !label ||
            !durationLabel ||
            (deviceBound && !/^[A-Z0-9-]{8,64}$/.test(targetDeviceId)) ||
            !Number.isFinite(expiresAtMs) ||
            expiresAtMs <= now + 30_000 ||
            expiresAtMs > maxExpiry
          ) {
            return res.status(400).json({ ok: false, error: "بيانات الترخيص غير صالحة" });
          }
          try {
            await db.collection("licenses").doc(tokenHash).create({
              tokenHash,
              tokenPreview,
              label,
              targetDeviceId,
              deviceBound,
              durationLabel,
              status: "active",
              expiresAtMs,
              boundDeviceId: "",
              createdAtMs: now,
              updatedAtMs: now
            });
          } catch (err) {
            if (err && (err.code === 6 || String(err.message).includes("ALREADY_EXISTS"))) {
              return res.status(409).json({ ok: false, error: "الترخيص مسجل مسبقاً" });
            }
            throw err;
          }
          return res.status(200).json({ ok: true });
        }

        // Current: the server signs the token. requestId makes a retry idempotent, so a dropped
        // response cannot leave the shop with two licences for one order.
        let issue;
        try {
          issue = licenseToken.validateIssueRequest(b, now);
        } catch (err) {
          return res.status(400).json({ ok: false, error: "بيانات الترخيص غير صالحة", code: err.code || "invalid" });
        }

        const existing = await db.collection("licenses").where("requestId", "==", issue.requestId).limit(1).get();
        if (!existing.empty) {
          const data = existing.docs[0].data() || {};
          if (typeof data.token === "string") {
            return res.status(200).json({
              ok: true,
              duplicate: true,
              token: data.token,
              tokenHash: data.tokenHash,
              tokenPreview: data.tokenPreview,
              issuedAtMs: data.issuedAtMs,
              expiresAtMs: data.expiresAtMs,
              deviceBound: data.deviceBound,
              targetDeviceId: data.targetDeviceId
            });
          }
          return res.status(409).json({ ok: false, error: "الطلب مسجل مسبقاً" });
        }

        let signed;
        try {
          signed = licenseToken.signLicenseToken({
            privateKeyPem: process.env.LICENSE_SIGNING_KEY || "",
            deviceBound: issue.deviceBound,
            targetDeviceId: issue.targetDeviceId,
            issuedAtMs: issue.issuedAtMs,
            durationDays: issue.durationDays
          });
        } catch (err) {
          if (err && err.code === "missing_signing_key") {
            return res.status(503).json({ ok: false, error: "مفتاح التوقيع غير مهيأ على السيرفر" });
          }
          throw err;
        }

        try {
          await db.collection("licenses").doc(signed.tokenHash).create({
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
            createdAtMs: now,
            updatedAtMs: now
          });
        } catch (err) {
          if (err && (err.code === 6 || String(err.message).includes("ALREADY_EXISTS"))) {
            return res.status(409).json({ ok: false, error: "الترخيص مسجل مسبقاً" });
          }
          throw err;
        }

        return res.status(200).json({
          ok: true,
          token: signed.token,
          tokenHash: signed.tokenHash,
          tokenPreview: signed.tokenPreview,
          issuedAtMs: signed.issuedAtMs,
          expiresAtMs: signed.expiresAtMs,
          deviceBound: signed.deviceBound,
          targetDeviceId: signed.targetDeviceId
        });
      }

      if (req.method === "POST" && path === "/v1/admin/license/revoke") {
        const b = req.body || {};
        const tokenHash = typeof b.tokenHash === "string" && /^[a-f0-9]{64}$/.test(b.tokenHash) ? b.tokenHash : "";
        const status = b.status === "active" ? "active" : b.status === "delete" ? "delete" : "revoked";
        if (!tokenHash) return res.status(400).json({ ok: false, error: "معرف التوكين مفقود" });
        const ref = db.collection("licenses").doc(tokenHash);
        if (status === "delete") {
          await ref.delete();
        } else {
          const snap = await ref.get();
          if (!snap.exists) {
            return res.status(404).json({ ok: false, error: "الترخيص غير موجود" });
          }
          await ref.update({ status, updatedAtMs: Date.now() });
        }
        return res.status(200).json({ ok: true });
      }

      if (req.method === "POST" && path === "/v1/admin/licenses/list") {
        const snap = await db.collection("licenses").orderBy("createdAtMs", "desc").limit(100).get();
        // Never ship the encrypted bot token or a raw token to the admin app.
        const items = snap.docs.map((doc) => {
          const data = doc.data() || {};
          const item = { ...data, telegram: telegram.summarizeTelegramForAdmin(data.telegram) };
          // The issued token is shown once, at issuance; the list never re-serves it.
          delete item.token;
          return item;
        });
        return res.status(200).json({ ok: true, items });
      }

      // Telegram channel management. All four routes sit behind the signed-admin gate above.
      if (req.method === "POST" && path === "/v1/admin/telegram/set") {
        const out = await channelApi.handleAdminTelegramSet({
          db,
          key: readChannelKey(),
          body: req.body || {},
          now: Date.now()
        });
        return res.status(out.status).json(out.body);
      }

      if (req.method === "POST" && path === "/v1/admin/telegram/capture") {
        const out = await channelApi.handleAdminTelegramCapture({
          db,
          key: readChannelKey(),
          body: req.body || {},
          now: Date.now()
        });
        return res.status(out.status).json(out.body);
      }

      if (req.method === "POST" && path === "/v1/admin/telegram/verify") {
        const out = await channelApi.handleAdminTelegramVerify({
          db,
          key: readChannelKey(),
          body: req.body || {},
          now: Date.now()
        });
        return res.status(out.status).json(out.body);
      }

      if (req.method === "POST" && path === "/v1/admin/telegram/clear") {
        const out = await channelApi.handleAdminTelegramClear({
          db,
          body: req.body || {},
          now: Date.now()
        });
        return res.status(out.status).json(out.body);
      }

      if (req.method === "POST" && path === "/v1/admin/support") {
        const b = req.body || {};
        const telegramUrl = typeof b.telegramUrl === "string" ? b.telegramUrl.trim() : "";
        const buttonTitle = typeof b.buttonTitle === "string" ? b.buttonTitle.trim().slice(0, 60) : "دعم تليجرام";
        const helperMessage = typeof b.helperMessage === "string" ? b.helperMessage.trim().slice(0, 120) : "";
        const enabled = Boolean(b.enabled);
        if (!isValidTelegramUrl(telegramUrl) || (enabled && !telegramUrl)) {
          return res.status(400).json({ ok: false, error: "رابط تليجرام غير صالح" });
        }
        const saved = {
          telegramUrl,
          buttonTitle: buttonTitle || "دعم تليجرام",
          helperMessage,
          enabled,
          updatedAtMs: Date.now()
        };
        await db.collection("app_config").doc("support").set(saved);
        return res.status(200).json({ ok: true, support: saved });
      }
    }

    return res.status(404).json({ ok: false, error: "المسار غير موجود" });
  } catch {
    return res.status(500).json({ ok: false, error: "خطأ داخلي في السيرفر" });
  }
});
