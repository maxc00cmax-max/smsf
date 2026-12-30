"use strict";

// The licence API, ported from the Firebase function of the same name. The routes, the request
// shapes, the error strings and the order of the checks are unchanged on purpose: the Android
// app in shops is compiled against exactly this contract, and the port must be invisible to it.
//
// What changed, and only this:
//   * the handler is a Worker fetch handler instead of an Express request/response pair;
//   * storage is D1 behind src/db.js instead of Firestore;
//   * the admin token is checked by HMAC (src/adminAuth.js) instead of a PBKDF2 verifier;
//   * the client address is Cloudflare's CF-Connecting-IP, which a caller cannot forge, instead
//     of the load balancer's req.ip.

const telegram = require("./telegram.js");
const channelApi = require("./channelApi.js");
const adminAuth = require("./adminAuth.js");
const licenseIssue = require("./licenseIssue.js");
const audit = require("./audit.js");
const rateLimit = require("./rateLimit.js");
const { createStore } = require("./db.js");

function sha256Hex(value) {
  return require("node:crypto").createHash("sha256").update(String(value).trim(), "utf8").digest("hex");
}

function readChannelKey(env) {
  return telegram.decodeChannelKey((env && env.CHANNEL_SECRET_KEY) || "");
}

// Every /v1/admin/* route except the session one needs a live admin session.
async function authorizeAdminRequest({ req, db }) {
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
  "/v1/license/logout": 30,
  "/v1/channel/credentials": 30,
  "/v1/channel/connect": 10,
  "/v1/admin/session": 30
};

// Cloudflare sets CF-Connecting-IP at the edge and overwrites anything the caller sent, so it is
// a real throttle key. X-Forwarded-For is caller-controlled and would let a script mint a fresh
// bucket on every request.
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
// routes, so reading it from the database on every call doubled the reads an anonymous caller
// could bill to the account. One minute of staleness on a support button is harmless.
const SUPPORT_CACHE_MS = 60_000;
let supportCache = null;

function invalidateSupportCache() {
  supportCache = null;
}

async function readSupportConfig({ db, nowMs = Date.now() } = {}) {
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

class ResponseBuilder {
  constructor() {
    this.statusCode = 200;
    this.headers = new Map([
      ["Cache-Control", "no-store"],
      ["X-Content-Type-Options", "nosniff"]
    ]);
    this.payload = null;
  }

  set(name, value) {
    this.headers.set(name, String(value));
    return this;
  }

  status(code) {
    this.statusCode = code;
    return this;
  }

  json(body) {
    this.payload = JSON.stringify(body);
    this.headers.set("Content-Type", "application/json; charset=utf-8");
    return this;
  }

  toResponse() {
    return new Response(this.payload === null ? "" : this.payload, {
      status: this.statusCode,
      headers: Object.fromEntries(this.headers)
    });
  }
}

/**
 * Every body this API accepts is a handful of short fields; the largest is a licence token. The cap
 * is therefore generous and still tiny, and it is checked before the body is buffered, because the
 * body is read before the rate limiter runs: an unbounded read would let one caller make the worker
 * buffer megabytes it will never use.
 */
const MAX_BODY_BYTES = 8 * 1024;
const UTF8_ENCODER = new TextEncoder();

/** @returns {{ok: boolean, body: object}} ok=false means the body was over the cap. */
async function readJsonBody(request) {
  if (request.method === "GET" || request.method === "HEAD") return { ok: true, body: {} };
  const declared = Number(request.headers.get("content-length") || 0);
  if (Number.isFinite(declared) && declared > MAX_BODY_BYTES) return { ok: false, body: {} };
  try {
    const text = await request.text();
    if (!text) return { ok: true, body: {} };
    if (UTF8_ENCODER.encode(text).length > MAX_BODY_BYTES) return { ok: false, body: {} };
    const parsed = JSON.parse(text);
    return { ok: true, body: parsed && typeof parsed === "object" ? parsed : {} };
  } catch {
    return { ok: true, body: {} };
  }
}

/** A session id for one login: opaque, unguessable, and never re-served to anyone. */
function randomSessionId() {
  const bytes = crypto.getRandomValues(new Uint8Array(24));
  return Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
}

async function route({ req, res, env, db }) {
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
    const support = await readSupportConfig({ db });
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
    const snap = await licRef.get();
    let result;
    if (!snap.exists) {
      result = { ok: false, status: 404, error: "التوكين غير مسجل على السيرفر" };
    } else {
      const lic = snap.data() || {};
      if (lic.status !== "active") {
        result = { ok: false, status: 403, error: "التوكين ملغي من السيرفر" };
      } else if (typeof lic.expiresAtMs === "number" && Date.now() >= lic.expiresAtMs) {
        result = { ok: false, status: 403, error: "التوكين منتهي الصلاحية" };
      } else if (lic.deviceBound && lic.targetDeviceId && lic.targetDeviceId !== deviceId) {
        result = { ok: false, status: 403, error: "التوكين مخصص لجهاز آخر" };
      } else if (lic.boundDeviceId && lic.boundDeviceId !== deviceId) {
        result = { ok: false, status: 403, error: "التوكين مستخدم على جهاز آخر" };
      } else if (typeof lic.firstUsedAtMs === "number" && lic.firstUsedAtMs > 0) {
        // One login per token: a spent token is refused in its own words, because the shop owner
        // has to know that a new token is what unblocks the customer.
        result = { ok: false, status: 409, error: "التوكين ده اتستخدم قبل كده وهو صالح لدخول واحد بس. اطلب توكين جديد من الأدمن." };
      } else {
        // One conditional statement instead of a transaction: two phones activating at the same
        // instant cannot both win, and the loser is refused with the words a second login gets.
        const session = randomSessionId();
        const consumed = await db.consumeLicenseTokenIfUnused(
          "licenses",
          hash,
          deviceId,
          session,
          Date.now()
        );
        if (consumed) {
          result = {
            ok: true,
            status: 200,
            session,
            license: {
              status: lic.status,
              expiresAtMs: lic.expiresAtMs,
              deviceBound: Boolean(lic.deviceBound)
            }
          };
        } else {
          const after = (await licRef.get()).data() || {};
          result =
            after.boundDeviceId && after.boundDeviceId !== deviceId
              ? { ok: false, status: 403, error: "التوكين مستخدم على جهاز آخر" }
              : { ok: false, status: 409, error: "التوكين ده اتستخدم قبل كده وهو صالح لدخول واحد بس. اطلب توكين جديد من الأدمن." };
        }
      }
    }
    const support = await readSupportConfig({ db });
    if (!result.ok) {
      return res.status(result.status).json({ ok: false, error: result.error, support });
    }
    return res.status(200).json({ ok: true, license: result.license, session: result.session, support });
  }

  // Logging out ends the session the token opened. The token stays spent, which is the rule she
  // asked for: after a logout the customer needs a new token from the panel.
  if (req.method === "POST" && path === "/v1/license/logout") {
    const body = req.body || {};
    const token = typeof body.token === "string" ? body.token.trim() : "";
    const session = typeof body.session === "string" ? body.session.trim() : "";
    if (!token.startsWith("HF1.") || token.length > 512 || !/^[a-f0-9]{32,64}$/.test(session)) {
      return res.status(400).json({ ok: false, error: "طلب تسجيل الخروج غير صالح" });
    }
    const ended = await db.endLicenseSession("licenses", sha256Hex(token), session, Date.now());
    // Idempotent on purpose: a phone that logs out twice, or whose first call timed out, must
    // not be told it failed to log out.
    return res.status(200).json({ ok: true, ended });
  }

  if (req.method === "POST" && path === "/v1/license/status") {
    const body = req.body || {};
    const token = typeof body.token === "string" ? body.token.trim() : "";
    const deviceId = typeof body.deviceId === "string" ? body.deviceId.trim().slice(0, 64) : "";
    const support = await readSupportConfig({ db });
    if (!token || token.length > 512) {
      return res.status(200).json({ status: "locked", support });
    }
    const snap = await db.collection("licenses").doc(sha256Hex(token)).get();
    if (!snap.exists) {
      return res.status(200).json({ status: "revoked", support });
    }
    const lic = snap.data() || {};
    if (lic.status !== "active" || (lic.boundDeviceId && (!deviceId || lic.boundDeviceId !== deviceId))) {
      return res.status(200).json({ status: "revoked", support });
    }
    if (typeof lic.expiresAtMs === "number" && Date.now() >= lic.expiresAtMs) {
      return res.status(200).json({ status: "expired", support, channels: channelApi.channelStatusForLicense(lic) });
    }
    // One login per token: once it has been used and its session has ended, the phone is locked
    // out until the panel issues a new token. Licences that predate single-use tokens have no
    // firstUsedAtMs and keep working as they did.
    if (typeof lic.firstUsedAtMs === "number" && lic.firstUsedAtMs > 0 && !lic.sessionId) {
      return res.status(200).json({ status: "locked", support });
    }
    return res.status(200).json({ status: "active", support, channels: channelApi.channelStatusForLicense(lic) });
  }

  // The app pulls its Telegram bot token and destination chat here, after activation.
  // Gated on the same licence rules as activation, and throttled per licence.
  if (req.method === "POST" && path === "/v1/channel/credentials") {
    const out = await channelApi.handleChannelCredentials({
      db,
      key: readChannelKey(env),
      body: req.body || {},
      now: Date.now()
    });
    return res.status(out.status).json(out.body);
  }

  // The shop finishes the Telegram connection from the app after pressing Start.
  if (req.method === "POST" && path === "/v1/channel/connect") {
    const out = await channelApi.handleChannelConnect({
      db,
      key: readChannelKey(env),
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
      secret: (env && env.ADMIN_TOKEN_HMAC) || "",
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
    const authCheck = await authorizeAdminRequest({ req, db });
    if (!authCheck.ok) {
      return res.status(authCheck.status).json({ ok: false, error: authCheck.error });
    }

    if (req.method === "POST" && path === "/v1/admin/license/issue") {
      // Signing, the idempotency marker and the audit trail live in licenseIssue.js so the
      // retry rules can be tested without the database.
      const out = await licenseIssue.handleLicenseIssue({
        db,
        body: req.body || {},
        nowMs: Date.now(),
        privateKeyPem: (env && env.LICENSE_SIGNING_KEY) || "",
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
      // Paged: the admin app asks for one page at a time, so a shop with more than a hundred
      // licences can still see the rest instead of a silent cut at the first hundred.
      const body = req.body || {};
      const limit = Math.min(Math.max(Math.floor(Number(body.limit) || 100), 1), 100);
      const offset = Math.min(Math.max(Math.floor(Number(body.offset) || 0), 0), 100_000);
      const snap = await db
        .collection("licenses")
        .orderBy("createdAtMs", "desc")
        .limit(limit + 1)
        .offset(offset)
        .get();
      // One row beyond the page tells us whether another page exists without a count query.
      const hasMore = snap.docs.length > limit;
      // Never ship the encrypted bot token or a raw token to the admin app.
      const items = snap.docs.slice(0, limit).map((doc) => {
        const data = doc.data() || {};
        const item = { ...data, telegram: telegram.summarizeTelegramForAdmin(data.telegram) };
        // The issued token is shown once, at issuance; the list never re-serves it.
        delete item.token;
        // The live session is a credential: the panel shows whether a token was used and
        // whether it is still logged in, never the session itself.
        delete item.sessionId;
        return item;
      });
      return res.status(200).json({ ok: true, items, limit, offset, hasMore });
    }

    // Telegram channel management. All four routes sit behind the signed-admin gate above.
    if (req.method === "POST" && path === "/v1/admin/telegram/set") {
      const out = await channelApi.handleAdminTelegramSet({
        db,
        key: readChannelKey(env),
        body: req.body || {},
        now: Date.now()
      });
      await auditAdminRoute({ req, db, action: "telegram_set", out });
      return res.status(out.status).json(out.body);
    }

    if (req.method === "POST" && path === "/v1/admin/telegram/capture") {
      const out = await channelApi.handleAdminTelegramCapture({
        db,
        key: readChannelKey(env),
        body: req.body || {},
        now: Date.now()
      });
      await auditAdminRoute({ req, db, action: "telegram_capture", out });
      return res.status(out.status).json(out.body);
    }

    if (req.method === "POST" && path === "/v1/admin/telegram/verify") {
      const out = await channelApi.handleAdminTelegramVerify({
        db,
        key: readChannelKey(env),
        body: req.body || {},
        now: Date.now()
      });
      await auditAdminRoute({ req, db, action: "telegram_verify", out });
      return res.status(out.status).json(out.body);
    }

    if (req.method === "POST" && path === "/v1/admin/telegram/clear") {
      const out = await channelApi.handleAdminTelegramClear({
        db,
        body: req.body || {},
        now: Date.now()
      });
      await auditAdminRoute({ req, db, action: "telegram_clear", out });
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
}

// One audit line per admin channel action, so a rebind or a wipe has an owner and a time.
async function auditAdminRoute({ req, db, action, out }) {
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

async function handleRequest(request, env) {
  const url = new URL(request.url);
  const res = new ResponseBuilder();
  // Declared before the try so the failure log below always has a route to name.
  let req = {
    method: request.method,
    path: url.pathname,
    ip: request.headers.get("cf-connecting-ip") || "",
    body: {},
    get: (name) => request.headers.get(name) || ""
  };
  try {
    const read = await readJsonBody(request);
    if (!read.ok) {
      return res.status(413).json({ ok: false, error: "الطلب أكبر من المسموح" }).toResponse();
    }
    req = { ...req, body: read.body };
    const db = createStore(env && env.DB);
    const out = await route({ req, res, env, db });
    return (out || res).toResponse();
  } catch (err) {
    // A silent 500 is impossible to diagnose: the shop sees "internal error" and the operator
    // sees nothing. Log the route and the message only - never the body, which can carry a
    // licence token - and answer with the same generic error the app already handles.
    console.error(`[api] ${req.method} ${req.path} failed: ${(err && err.message) || err}`);
    return new ResponseBuilder().status(500).json({ ok: false, error: "خطأ داخلي في السيرفر" }).toResponse();
  }
}

// Firestore expired old sessions, throttle counters, audit rows and request markers through TTL
// policies. D1 has none, so the daily cron deletes them here.
async function handleScheduled(env, nowMs = Date.now()) {
  const db = createStore(env && env.DB);
  const removed = await db.pruneExpired(nowMs);
  return { removed };
}

module.exports = { handleRequest, handleScheduled, route, PUBLIC_RATE_LIMITS, SUPPORT_CACHE_MS };
