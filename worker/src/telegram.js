// Telegram channel support for Hisn Al-Rasayel.
// Kept free of firebase-admin imports so every function here is unit testable in plain Node.
const crypto = require("node:crypto");

const BOT_TOKEN_REGEX = /^\d{6,12}:[A-Za-z0-9_-]{30,60}$/;
const MAX_MESSAGE_CHARS = 4000;
const ALLOWED_CHAT_TYPES = new Set(["private", "group", "supergroup", "channel"]);
const TELEGRAM_API_BASE = "https://api.telegram.org";

// ---------------------------------------------------------------- bot token

function normalizeBotToken(raw) {
  return typeof raw === "string" ? raw.trim() : "";
}

function isValidBotToken(raw) {
  const token = normalizeBotToken(raw);
  return BOT_TOKEN_REGEX.test(token);
}

function maskBotToken(raw) {
  const token = normalizeBotToken(raw);
  if (!token) return "";
  const sep = token.indexOf(":");
  if (sep <= 0) return "****";
  return `${token.slice(0, sep)}:****${token.slice(-4)}`;
}

function botIdFromToken(raw) {
  const token = normalizeBotToken(raw);
  const sep = token.indexOf(":");
  return sep > 0 ? token.slice(0, sep) : "";
}

// ---------------------------------------------------------------- secrets at rest

function decodeChannelKey(rawKey) {
  if (!rawKey) return null;
  const trimmed = String(rawKey).trim();
  if (!trimmed) return null;
  let buf;
  try {
    buf = Buffer.from(trimmed, "base64");
  } catch {
    return null;
  }
  if (buf.length !== 32) return null;
  return buf;
}

function encryptSecret(plaintext, key) {
  if (!key || key.length !== 32) throw new Error("channel key missing");
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv("aes-256-gcm", key, iv);
  const ciphertext = Buffer.concat([cipher.update(String(plaintext), "utf8"), cipher.final()]);
  const tag = cipher.getAuthTag();
  return ["v1", iv.toString("base64url"), tag.toString("base64url"), ciphertext.toString("base64url")].join(".");
}

function decryptSecret(blob, key) {
  if (!key || key.length !== 32) return null;
  const parts = String(blob || "").split(".");
  if (parts.length !== 4 || parts[0] !== "v1") return null;
  try {
    const iv = Buffer.from(parts[1], "base64url");
    const tag = Buffer.from(parts[2], "base64url");
    const ciphertext = Buffer.from(parts[3], "base64url");
    if (iv.length !== 12 || tag.length !== 16) return null;
    const decipher = crypto.createDecipheriv("aes-256-gcm", key, iv);
    decipher.setAuthTag(tag);
    return Buffer.concat([decipher.update(ciphertext), decipher.final()]).toString("utf8");
  } catch {
    return null;
  }
}

// ---------------------------------------------------------------- message shaping

function formatForwardedMessage({ section, sender, body, includeHeader = true, isNotification = false }) {
  const text = String(body || "").trim();
  if (!text) return "";
  if (!includeHeader) return text;
  const label = String(section || (isNotification ? "notification" : "SMS")).trim() || "SMS";
  const from = String(sender || "").trim() || "unknown";
  return `[${label} | ${from}]\n${text}`;
}

// Splits on newline boundaries when possible, never inside a surrogate pair, never over the limit.
function chunkMessage(text, limit = MAX_MESSAGE_CHARS) {
  const source = String(text || "");
  const max = Math.max(1, Math.min(Number(limit) || MAX_MESSAGE_CHARS, MAX_MESSAGE_CHARS));
  if (source.length === 0) return [];
  const chunks = [];
  let cursor = 0;
  while (cursor < source.length) {
    let end = Math.min(cursor + max, source.length);
    if (end < source.length) {
      const lastNewline = source.lastIndexOf("\n", end - 1);
      if (lastNewline > cursor + Math.floor(max / 2)) {
        end = lastNewline + 1;
      } else {
        const code = source.charCodeAt(end - 1);
        if (code >= 0xd800 && code <= 0xdbff) end -= 1;
      }
    }
    if (end <= cursor) end = Math.min(cursor + max, source.length);
    chunks.push(source.slice(cursor, end));
    cursor = end;
  }
  return chunks;
}

// ---------------------------------------------------------------- error mapping

function mapTelegramError(httpStatus, body) {
  const payload = body && typeof body === "object" ? body : {};
  const description = String(payload.description || "").toLowerCase();
  const status = Number(httpStatus) || 0;
  const retryAfterSec = Number(payload.parameters && payload.parameters.retry_after);

  if (status === 429) {
    return {
      kind: "retry",
      retryAfterMs: Math.max(1, Number.isFinite(retryAfterSec) ? retryAfterSec : 5) * 1000,
      reason: "rate_limited"
    };
  }
  if (status === 401) return { kind: "credential_invalid", reason: "token_rejected" };
  if (status === 403) {
    const reason = description.includes("blocked")
      ? "bot_blocked"
      : description.includes("not a member") || description.includes("kicked") || description.includes("chat not found")
        ? "bot_not_in_chat"
        : "forbidden";
    return { kind: "credential_invalid", reason };
  }
  if (status === 400) {
    const reason = description.includes("chat not found")
      ? "chat_not_found"
      : description.includes("too long")
        ? "too_long"
        : description.includes("chat_id is empty")
          ? "chat_missing"
          : "bad_request";
    return { kind: "rejected", reason };
  }
  if (status >= 500) return { kind: "retry", retryAfterMs: 30000, reason: "server_error" };
  if (status === 0) return { kind: "retry", retryAfterMs: 60000, reason: "network" };
  return { kind: "rejected", reason: "unexpected_status" };
}

// ---------------------------------------------------------------- transport

async function callTelegram(botToken, method, payload, options = {}) {
  const fetchImpl = options.fetchImpl || globalThis.fetch;
  const timeoutMs = Number(options.timeoutMs) || 15000;
  const token = normalizeBotToken(botToken);
  if (!isValidBotToken(token)) {
    return { ok: false, httpStatus: 0, body: null, error: { kind: "credential_invalid", reason: "token_rejected" } };
  }
  const url = `${TELEGRAM_API_BASE}/bot${token}/${method}`;
  const controller = typeof AbortController === "function" ? new AbortController() : null;
  const timer = controller ? setTimeout(() => controller.abort(), timeoutMs) : null;
  try {
    const init = { method: "POST", headers: { "Content-Type": "application/json" } };
    if (payload !== undefined && payload !== null) init.body = JSON.stringify(payload);
    if (controller) init.signal = controller.signal;
    const response = await fetchImpl(url, init);
    let body = null;
    try {
      body = await response.json();
    } catch {
      body = null;
    }
    const httpStatus = response.status;
    const ok = httpStatus === 200 && body && body.ok === true;
    return {
      ok,
      httpStatus,
      body,
      error: ok ? null : mapTelegramError(httpStatus, body)
    };
  } catch (err) {
    return {
      ok: false,
      httpStatus: 0,
      body: null,
      error: { kind: "retry", retryAfterMs: 60000, reason: "network" }
    };
  } finally {
    if (timer) clearTimeout(timer);
  }
}

async function getBotIdentity(botToken, options = {}) {
  const res = await callTelegram(botToken, "getMe", undefined, options);
  if (!res.ok) return { ok: false, error: res.error };
  const result = res.body.result || {};
  return {
    ok: true,
    botId: String(result.id || ""),
    username: String(result.username || ""),
    firstName: String(result.first_name || ""),
    canJoinGroups: result.can_join_groups === true,
    canReadAllGroupMessages: result.can_read_all_group_messages === true
  };
}

async function sendTelegramMessage({ botToken, chatId, text, fetchImpl, timeoutMs } = {}) {
  const chat = String(chatId || "").trim();
  if (!chat) return { ok: false, kind: "rejected", reason: "chat_missing", sentChunks: 0 };
  const chunks = chunkMessage(text);
  if (chunks.length === 0) return { ok: false, kind: "rejected", reason: "empty_text", sentChunks: 0 };

  let sent = 0;
  for (const chunk of chunks) {
    const res = await callTelegram(
      botToken,
      "sendMessage",
      { chat_id: chat, text: chunk, disable_web_page_preview: true },
      { fetchImpl, timeoutMs }
    );
    if (!res.ok) {
      const error = res.error || { kind: "rejected", reason: "unknown" };
      return {
        ok: false,
        kind: sent > 0 ? "partial" : error.kind,
        reason: error.reason,
        retryAfterMs: error.retryAfterMs,
        sentChunks: sent,
        totalChunks: chunks.length
      };
    }
    sent += 1;
  }
  return { ok: true, sentChunks: sent, totalChunks: chunks.length, messageIds: [] };
}

// ---------------------------------------------------------------- chat capture

function startCodeForLicense(tokenHash) {
  const hex = String(tokenHash || "").replace(/[^a-f0-9]/gi, "").toLowerCase();
  if (hex.length < 10) return "";
  return `h${hex.slice(0, 10)}`;
}

function buildStartLink(botUsername, code) {
  const username = String(botUsername || "").trim().replace(/^@/, "");
  if (!username) return "";
  const base = `https://t.me/${username}`;
  return code ? `${base}?start=${encodeURIComponent(code)}` : base;
}

// Reads one getUpdates page and returns every distinct chat that talked to the bot.
function collectChatCandidates(updates, options = {}) {
  const list = Array.isArray(updates) ? updates : [];
  const expectedCode = String(options.code || "").trim();
  const sinceMs = Number(options.sinceMs || 0);
  const seen = new Map();
  for (const update of list) {
    const message = update && (update.message || update.channel_post);
    if (!message || !message.chat) continue;
    const chat = message.chat;
    if (!ALLOWED_CHAT_TYPES.has(chat.type)) continue;

    const text = String(message.text || message.caption || "");
    // A private chat has to prove it followed this licence's start link. A group or channel
    // has no deep link, so it proves itself by being active after the bot was attached to this
    // licence: an old group message sitting in the update window is not a destination choice.
    if (expectedCode && chat.type === "private") {
      const match = /^\/start(?:\s+(\S+))?/.exec(text.trim());
      if (!match || String(match[1] || "").trim() !== expectedCode) continue;
    }
    if (chat.type !== "private" && !text.trim()) continue;

    const chatId = String(chat.id);
    const at = Number(message.date || 0) * 1000;
    if (sinceMs > 0 && at > 0 && at < sinceMs) continue;
    const previous = seen.get(chatId);
    if (previous && previous.at >= at) continue;
    seen.set(chatId, {
      chatId,
      type: chat.type,
      title: String(chat.title || [chat.first_name, chat.last_name].filter(Boolean).join(" ") || chat.username || "").trim(),
      username: String(chat.username || ""),
      lastText: text.slice(0, 120),
      at
    });
  }
  return Array.from(seen.values()).sort((a, b) => b.at - a.at);
}

async function fetchChatCandidates(botToken, options = {}) {
  const res = await callTelegram(
    botToken,
    "getUpdates",
    { limit: 100, allowed_updates: ["message", "channel_post"], timeout: 0 },
    options
  );
  if (!res.ok) {
    const description = String((res.body && res.body.description) || "").toLowerCase();
    if (res.httpStatus === 409 || description.includes("webhook")) {
      return { ok: false, kind: "webhook_active", candidates: [] };
    }
    return { ok: false, kind: (res.error && res.error.kind) || "rejected", reason: res.error && res.error.reason, candidates: [] };
  }
  const updates = res.body && res.body.result;
  return {
    ok: true,
    candidates: collectChatCandidates(updates, { code: options.code, sinceMs: options.sinceMs })
  };
}

// ---------------------------------------------------------------- access gating

// Licence validity and device binding only, without requiring a Telegram destination yet.
function evaluateLicenseOnly(license, deviceId, nowMs = Date.now()) {
  if (!license || typeof license !== "object") return { ok: false, status: 404, reason: "not_found" };
  if (license.status !== "active") return { ok: false, status: 403, reason: "revoked" };
  const expiresAtMs = Number(license.expiresAtMs || 0);
  if (Number.isFinite(expiresAtMs) && expiresAtMs > 0 && nowMs >= expiresAtMs) {
    return { ok: false, status: 403, reason: "expired" };
  }
  const device = String(deviceId || "").trim();
  const bound = String(license.boundDeviceId || "").trim();
  const target = String(license.targetDeviceId || "").trim();
  if (bound) {
    if (bound !== device) return { ok: false, status: 403, reason: "wrong_device" };
  } else if (license.deviceBound === true) {
    if (!device || (target && target !== device)) return { ok: false, status: 403, reason: "wrong_device" };
  }
  return { ok: true };
}

function evaluateChannelAccess(license, deviceId, nowMs = Date.now()) {
  const licenseCheck = evaluateLicenseOnly(license, deviceId, nowMs);
  if (!licenseCheck.ok) return licenseCheck;
  const telegram = license.telegram || null;
  if (!telegram || !telegram.tokenEnc || telegram.status === "disabled") {
    return { ok: false, status: 404, reason: "not_configured" };
  }
  if (!String(telegram.chatId || "").trim()) return { ok: false, status: 404, reason: "chat_missing" };
  return { ok: true };
}

// What the admin list is allowed to show about a license's Telegram binding.
function summarizeTelegramForAdmin(telegram) {
  if (!telegram || !telegram.tokenEnc) return { configured: false };
  return {
    configured: true,
    botUsername: String(telegram.botUsername || ""),
    botId: String(telegram.botId || ""),
    tokenMasked: String(telegram.tokenMasked || ""),
    chatId: String(telegram.chatId || ""),
    chatType: String(telegram.chatType || ""),
    chatTitle: String(telegram.chatTitle || ""),
    status: String(telegram.status || "active"),
    verifiedAtMs: Number(telegram.verifiedAtMs || 0),
    updatedAtMs: Number(telegram.updatedAtMs || 0),
    lastError: String(telegram.lastError || "")
  };
}

module.exports = {
  BOT_TOKEN_REGEX,
  MAX_MESSAGE_CHARS,
  ALLOWED_CHAT_TYPES,
  normalizeBotToken,
  isValidBotToken,
  maskBotToken,
  botIdFromToken,
  decodeChannelKey,
  encryptSecret,
  decryptSecret,
  formatForwardedMessage,
  chunkMessage,
  mapTelegramError,
  callTelegram,
  getBotIdentity,
  sendTelegramMessage,
  startCodeForLicense,
  buildStartLink,
  collectChatCandidates,
  fetchChatCandidates,
  evaluateLicenseOnly,
  evaluateChannelAccess,
  summarizeTelegramForAdmin
};
