const crypto = require("node:crypto");
const { onRequest } = require("firebase-functions/v2/https");
const { initializeApp } = require("firebase-admin/app");
const { getFirestore } = require("firebase-admin/firestore");
const telegram = require("./telegram.js");
const channelApi = require("./channelApi.js");
const adminAuth = require("./adminAuth.js");
const licenseIssue = require("./licenseIssue.js");
const audit = require("./audit.js");
const rateLimit = require("./rateLimit.js");

const DATABASE_ID = "ai-studio-android-e9ee36e3-1eb6-4d1d-a88a-b927da0c853b";
const app = initializeApp();
const db = getFirestore(app, DATABASE_ID);

function sha256Hex(value) {
  return crypto.createHash("sha256").update(String(value).trim(), "utf8").digest("hex");
}

// 32-byte AES-256-GCM key for channel secrets, set once per deployment:
//   firebase functions:secrets:set CHANNEL_SECRET_KEY
// without it the Telegram endpoints refuse to store or serve bot tokens.
function readChannelKey() {
  return telegram.decodeChannelKey(process.env.CHANNEL_SECRET_KEY || "");
}


// Every /v1/admin/* route except the session one needs a live admin session.
async function authorizeAdminRequest(req) {
  const session = req.get("x-hisn-session") || "";
  if (!session) {
    return { ok: false, status: 401, error: "افتح جلسة أدمن أولاً" };
  }
  const ok = await adminAuth.verifySession({ db, session, nowMs: Date.now() });
  if (ok) return { ok: true, mode: "session" };
  return { ok: false, status: 401, error: "انتهت الجلسة، أعد الدخول بكلمة مرور الأدمن" };
}

// Per-minute ceilings for the routes anyone can reach, keyed by path. The admin routes are not
// here: they need a live session, and the session endpoint has its own failure throttle.
const PUBLIC_RATE_LIMITS = {
  "/v1/support": 60,
  "/v1/license/activate": 30,
  "/v1/license/status": 60,
  "/v1/channel/credentials": 30,
  "/v1/channel/connect": 10
};

// Cloud Functions terminates TLS at Google's load balancer, which sets req.ip to the client
// address. X-Forwarded-For is caller-controlled, so using it as a throttle key would let a
// caller mint a fresh bucket on every request.
function clientSource(req) {
  const raw = typeof req.ip === "string" ? req.ip.trim() : "";
  return raw || "unknown";
}

function isValidTelegramUrl(url) {
  if (!url) return true;
  if (url.length > 200 || url.includes("..") || url.slice(8).includes("//")) {
    return false;
  }
  return /^https:\/\/(t\.me|telegram\.me)\/[A-Za-z0-9_/+-]{2,120}$/.test(url);
}

// Activation and the 6-hourly heartbeat both embed the support config, and both are public
// routes, so reading it from Firestore on every call doubled the reads an anonymous caller
// could bill to the project. One minute of staleness on a support button is harmless.
const SUPPORT_CACHE_MS = 60_000;
let supportCache = null;

function invalidateSupportCache() {
  supportCache = null;
}

async function readSupportConfig({ nowMs = Date.now() } = {}) {
  if (supportCache && nowMs - supportCache.atMs < SUPPORT_CACHE_MS) return supportCache.value;
  const snap = await db.collection("app_config").doc("support").get();
  let value;
  if (!snap.exists) {
    value = { telegramUrl: "", buttonTitle: "دعم تليجرام", helperMessage: "", enabled: false };
  } else {
    const d = snap.data() || {};
    value = {
      telegramUrl: typeof d.telegramUrl === "string" ? d.telegramUrl : "",
      buttonTitle: typeof d.buttonTitle === "string" ? d.buttonTitle : "دعم تليجرام",
      helperMessage: typeof d.helperMessage === "string" ? d.helperMessage : "",
      enabled: d.enabled === true
    };
  }
  supportCache = { value, atMs: nowMs };
  return value;
}

// CHANNEL_SECRET_KEY must be created before deploy:
//   firebase functions:secrets:set CHANNEL_SECRET_KEY   (32 random bytes, base64)
// It is the AES-256-GCM key that protects every customer's bot token at rest.
// ADMIN_TOKEN_VERIFIER is the PBKDF2 verifier for the Master Admin Token (scripts/make-admin-verifier.mjs).
// LICENSE_SIGNING_KEY is the ECDSA P-256 private key that signs licence tokens
// (see docs/licence-issuance.md for where it comes from and how to rotate it).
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

    const publicLimit = PUBLIC_RATE_LIMITS[path];
    if (publicLimit) {
      const gate = await rateLimit.consume({
        db,
        scope: path,
        source: clientSource(req),
        nowMs: Date.now(),
        limit: publicLimit
      });
      if (!gate.allowed) {
        res.set("Retry-After", String(Math.max(1, Math.ceil(gate.retryAfterMs / 1000))));
        return res.status(429).json({ ok: false, error: "طلبات كثيرة، أعد المحاولة بعد قليل" });
      }
    }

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
      const source = clientSource(req);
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
      await audit.record({
        db,
        action: "admin_session_open",
        source,
        nowMs: now,
        detail: { expiresAtMs: created.expiresAtMs }
      });
      return res.status(200).json({ ok: true, session: created.session, expiresAtMs: created.expiresAtMs });
    }

    // Every other /v1/admin/* endpoint needs a live admin session.
    if (path.startsWith("/v1/admin/")) {
      const authCheck = await authorizeAdminRequest(req);
      if (!authCheck.ok) {
        return res.status(authCheck.status).json({ ok: false, error: authCheck.error });
      }

      if (req.method === "POST" && path === "/v1/admin/license/issue") {
        // Signing, the idempotency marker and the audit trail live in licenseIssue.js so the
        // retry rules can be tested without Firebase.
        const out = await licenseIssue.handleLicenseIssue({
          db,
          body: req.body || {},
          nowMs: Date.now(),
          privateKeyPem: process.env.LICENSE_SIGNING_KEY || "",
          recordAudit: (entry) => audit.record({ db, ...entry }),
          actor: { session: req.get("x-hisn-session") || "", source: clientSource(req) }
        });
        return res.status(out.status).json(out.body);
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
        await audit.record({
          db,
          action: status === "delete" ? "license_delete" : `license_${status}`,
          session: req.get("x-hisn-session") || "",
          source: clientSource(req),
          target: tokenHash,
          nowMs: Date.now()
        });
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
        await auditAdminRoute(req, "telegram_set", out);
        return res.status(out.status).json(out.body);
      }

      if (req.method === "POST" && path === "/v1/admin/telegram/capture") {
        const out = await channelApi.handleAdminTelegramCapture({
          db,
          key: readChannelKey(),
          body: req.body || {},
          now: Date.now()
        });
        await auditAdminRoute(req, "telegram_capture", out);
        return res.status(out.status).json(out.body);
      }

      if (req.method === "POST" && path === "/v1/admin/telegram/verify") {
        const out = await channelApi.handleAdminTelegramVerify({
          db,
          key: readChannelKey(),
          body: req.body || {},
          now: Date.now()
        });
        await auditAdminRoute(req, "telegram_verify", out);
        return res.status(out.status).json(out.body);
      }

      if (req.method === "POST" && path === "/v1/admin/telegram/clear") {
        const out = await channelApi.handleAdminTelegramClear({
          db,
          body: req.body || {},
          now: Date.now()
        });
        await auditAdminRoute(req, "telegram_clear", out);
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
        invalidateSupportCache();
        await audit.record({
          db,
          action: "support_update",
          session: req.get("x-hisn-session") || "",
          source: clientSource(req),
          target: "app_config/support",
          detail: { enabled, hasUrl: Boolean(telegramUrl) },
          nowMs: Date.now()
        });
        return res.status(200).json({ ok: true, support: saved });
      }
    }

    return res.status(404).json({ ok: false, error: "المسار غير موجود" });
  } catch (err) {
    // A silent 500 is impossible to diagnose: the shop sees "internal error" and the operator
    // sees nothing. Log the route and the message only - never the body, which can carry a
    // licence token - and answer with the same generic error the app already handles.
    console.error(`[api] ${req.method} ${req.path} failed: ${(err && err.message) || err}`);
    return res.status(500).json({ ok: false, error: "خطأ داخلي في السيرفر" });
  }
});

// One audit line per admin channel action, so a rebind or a wipe has an owner and a time.
async function auditAdminRoute(req, action, out) {
  const body = req.body || {};
  await audit.record({
    db,
    action,
    session: req.get("x-hisn-session") || "",
    source: clientSource(req),
    target: typeof body.tokenHash === "string" ? body.tokenHash : "",
    detail: { status: (out && out.status) || 0, ok: Boolean(out && out.body && out.body.ok) },
    nowMs: Date.now()
  });
}
