// Request handlers for the Telegram channel.
// Every handler takes its dependencies (db, key, fetch) so it can be exercised without Firebase.
const crypto = require("node:crypto");
const telegram = require("./telegram.js");

const TOKEN_HASH_REGEX = /^[a-f0-9]{64}$/;

function sha256Hex(value) {
  return crypto.createHash("sha256").update(String(value).trim(), "utf8").digest("hex");
}

function isValidDeviceId(value) {
  return typeof value === "string" && /^[A-Z0-9-]{8,64}$/.test(value);
}

function tokenHashFrom(body) {
  const value = body && typeof body.tokenHash === "string" ? body.tokenHash : "";
  return TOKEN_HASH_REGEX.test(value) ? value : "";
}

// When this licence's bot was attached. A group or channel candidate only counts if it spoke
// after that moment, so a chat left over from an earlier bot on the same token cannot be bound.
function botAttachedAtMs(block) {
  const value = Number((block && (block.botSetAtMs || block.updatedAtMs)) || 0);
  return Number.isFinite(value) && value > 0 ? value : 0;
}

function channelStatusForLicense(lic) {
  const tg = lic && lic.telegram ? lic.telegram : null;
  const configured = Boolean(tg && tg.tokenEnc && tg.status !== "disabled");
  return {
    telegram: {
      configured,
      chatType: configured ? String(tg.chatType || "") : "",
      chatTitle: configured ? String(tg.chatTitle || "") : "",
      botUsername: configured ? String(tg.botUsername || "") : ""
    }
  };
}

async function loadLicense(db, tokenHash) {
  const ref = db.collection("licenses").doc(tokenHash);
  const snap = await ref.get();
  return { ref, exists: snap.exists === true, data: snap.exists ? snap.data() || {} : null };
}

// ---------------------------------------------------------------- app facing

async function handleChannelCredentials({ db, key, body, now = Date.now() }) {
  const token = body && typeof body.token === "string" ? body.token.trim() : "";
  const deviceId = body && typeof body.deviceId === "string" ? body.deviceId.trim() : "";
  if (!token.startsWith("HF1.") || token.length > 512 || !isValidDeviceId(deviceId)) {
    return { status: 400, body: { ok: false, reason: "bad_request", error: "بيانات الطلب غير صالحة" } };
  }
  if (!key) {
    return { status: 503, body: { ok: false, reason: "server_not_configured", error: "قناة تليجرام غير مهيأة على السيرفر" } };
  }
  const tokenHash = sha256Hex(token);
  const { ref, exists, data } = await loadLicense(db, tokenHash);
  const license = exists ? data : null;
  const access = telegram.evaluateChannelAccess(license, deviceId, now);
  if (!access.ok) {
    return { status: access.status, body: { ok: false, reason: access.reason, error: "لا يمكن تسليم بيانات القناة" } };
  }
  const lastFetch = Number((license.telegram && license.telegram.lastFetchAtMs) || 0);
  if (lastFetch && now - lastFetch < 15_000) {
    return {
      status: 429,
      body: { ok: false, reason: "throttled", retryAfterMs: 15_000 - (now - lastFetch), error: "تم الطلب قبل قليل" }
    };
  }
  const botToken = telegram.decryptSecret(license.telegram.tokenEnc, key);
  if (!botToken) {
    return { status: 500, body: { ok: false, reason: "decrypt_failed", error: "تعذر قراءة توكين البوت على السيرفر" } };
  }
  await ref.update({
    "telegram.lastFetchAtMs": now,
    "telegram.lastFetchDeviceId": deviceId,
    updatedAtMs: now
  });
  const botUsername = String(license.telegram.botUsername || "");
  return {
    status: 200,
    body: {
      ok: true,
      telegram: {
        botToken,
        chatId: String(license.telegram.chatId || ""),
        chatType: String(license.telegram.chatType || ""),
        chatTitle: String(license.telegram.chatTitle || ""),
        botUsername
      },
      startLink: telegram.buildStartLink(botUsername, telegram.startCodeForLicense(tokenHash)),
      fetchedAtMs: now
    }
  };
}

// The shop completes the connection from the app: open the bot, press Start, then this runs
// getUpdates once, records the chat that used this licence's code and sends a confirmation.
async function handleChannelConnect({ db, key, body, fetchImpl, now = Date.now() }) {
  const token = body && typeof body.token === "string" ? body.token.trim() : "";
  const deviceId = body && typeof body.deviceId === "string" ? body.deviceId.trim() : "";
  const requestedChatId = body && typeof body.chatId === "string" ? body.chatId.trim().slice(0, 40) : "";
  if (!token.startsWith("HF1.") || token.length > 512 || !isValidDeviceId(deviceId)) {
    return { status: 400, body: { ok: false, reason: "bad_request", error: "بيانات الطلب غير صالحة" } };
  }
  if (!key) {
    return { status: 503, body: { ok: false, reason: "server_not_configured", error: "قناة تليجرام غير مهيأة على السيرفر" } };
  }
  const tokenHash = sha256Hex(token);
  const { ref, exists, data } = await loadLicense(db, tokenHash);
  const licenseCheck = telegram.evaluateLicenseOnly(exists ? data : null, deviceId, now);
  if (!licenseCheck.ok) {
    return { status: licenseCheck.status, body: { ok: false, reason: licenseCheck.reason, error: "لا يمكن ربط القناة" } };
  }
  const block = (data && data.telegram) || {};
  if (!block.tokenEnc || block.status === "disabled") {
    return { status: 404, body: { ok: false, reason: "not_configured", error: "لم يربط الدعم بوتاً لهذا الترخيص بعد" } };
  }
  const botToken = telegram.decryptSecret(block.tokenEnc, key);
  if (!botToken) {
    return { status: 500, body: { ok: false, reason: "decrypt_failed", error: "تعذر قراءة توكين البوت على السيرفر" } };
  }

  const code = telegram.startCodeForLicense(tokenHash);
  const found = await telegram.fetchChatCandidates(botToken, {
    code,
    sinceMs: botAttachedAtMs(block),
    fetchImpl
  });
  if (!found.ok) {
    if (found.kind === "webhook_active") {
      return {
        status: 409,
        body: { ok: false, reason: "webhook_active", error: "هذا البوت مرتبط بـ webhook، تواصل مع الدعم" }
      };
    }
    return { status: 502, body: { ok: false, reason: found.reason || "telegram_unreachable", error: "تعذر الوصول لتليجرام" } };
  }
  const candidates = found.candidates;
  if (candidates.length === 0) {
    return {
      status: 404,
      body: { ok: false, reason: "no_chats", error: "افتح البوت واضغط Start ثم أعد المحاولة" }
    };
  }
  let selected = null;
  if (requestedChatId) {
    selected = candidates.find((c) => c.chatId === requestedChatId) || null;
  } else if (candidates.length === 1) {
    selected = candidates[0];
  }
  if (!selected) {
    return { status: 200, body: { ok: false, needsSelection: true, candidates } };
  }

  const probe = await telegram.sendTelegramMessage({
    botToken,
    chatId: selected.chatId,
    text: "تم ربط هذه المحادثة بتطبيق حصن الرسائل. الرسائل المطابقة ستصل هنا.",
    fetchImpl
  });
  await ref.update({
    telegram: {
      ...block,
      chatId: selected.chatId,
      chatType: selected.type,
      chatTitle: selected.title,
      status: probe.ok ? "active" : block.status || "active",
      verifiedAtMs: probe.ok ? now : Number(block.verifiedAtMs || 0),
      lastError: probe.ok ? "" : String(probe.reason || "send_failed"),
      updatedAtMs: now
    },
    updatedAtMs: now
  });
  return {
    status: 200,
    body: {
      ok: true,
      chat: selected,
      verified: probe.ok,
      error: probe.ok ? null : probe.reason || "send_failed",
      telegram: {
        botToken,
        chatId: selected.chatId,
        chatType: selected.type,
        chatTitle: selected.title,
        botUsername: String(block.botUsername || "")
      },
      fetchedAtMs: now
    }
  };
}

// ---------------------------------------------------------------- admin facing

async function handleAdminTelegramSet({ db, key, body, fetchImpl, now = Date.now() }) {
  const tokenHash = tokenHashFrom(body);
  const botToken = telegram.normalizeBotToken(body && body.botToken);
  const requestedChatId = body && typeof body.chatId === "string" ? body.chatId.trim().slice(0, 40) : "";
  if (!tokenHash) return { status: 400, body: { ok: false, error: "معرف الترخيص مفقود" } };
  if (!telegram.isValidBotToken(botToken)) {
    return { status: 400, body: { ok: false, reason: "bad_bot_token", error: "صيغة توكين البوت غير صحيحة" } };
  }
  if (!key) {
    return { status: 503, body: { ok: false, reason: "server_not_configured", error: "مفتاح تشفير القنوات غير مضبوط على السيرفر" } };
  }
  const { ref, exists, data } = await loadLicense(db, tokenHash);
  if (!exists) return { status: 404, body: { ok: false, error: "الترخيص غير موجود" } };

  const identity = await telegram.getBotIdentity(botToken, { fetchImpl });
  if (!identity.ok) {
    const kind = (identity.error && identity.error.kind) || "rejected";
    return {
      status: kind === "credential_invalid" ? 400 : 502,
      body: {
        ok: false,
        reason: (identity.error && identity.error.reason) || "bot_check_failed",
        error: kind === "retry" ? "تعذر الوصول لتليجرام الآن، أعد المحاولة" : "توكين البوت مرفوض من تليجرام"
      }
    };
  }

  const existing = (data && data.telegram) || {};
  const block = {
    tokenEnc: telegram.encryptSecret(botToken, key),
    tokenMasked: telegram.maskBotToken(botToken),
    botId: identity.botId,
    botUsername: identity.username,
    chatId: requestedChatId || String(existing.chatId || ""),
    chatType: String(existing.chatType || ""),
    chatTitle: String(existing.chatTitle || ""),
    status: "active",
    verifiedAtMs: Number(existing.verifiedAtMs || 0),
    lastError: "",
    botSetAtMs: now,
    updatedAtMs: now
  };
  await ref.update({ telegram: block, updatedAtMs: now });
  return {
    status: 200,
    body: {
      ok: true,
      botUsername: identity.username,
      botId: identity.botId,
      chatId: block.chatId,
      startLink: telegram.buildStartLink(identity.username, telegram.startCodeForLicense(tokenHash))
    }
  };
}

async function handleAdminTelegramCapture({ db, key, body, fetchImpl, now = Date.now() }) {
  const tokenHash = tokenHashFrom(body);
  const requestedChatId = body && typeof body.chatId === "string" ? body.chatId.trim().slice(0, 40) : "";
  if (!tokenHash) return { status: 400, body: { ok: false, error: "معرف الترخيص مفقود" } };
  if (!key) {
    return { status: 503, body: { ok: false, reason: "server_not_configured", error: "مفتاح تشفير القنوات غير مضبوط على السيرفر" } };
  }
  const { ref, exists, data } = await loadLicense(db, tokenHash);
  if (!exists) return { status: 404, body: { ok: false, error: "الترخيص غير موجود" } };
  const block = (data && data.telegram) || {};
  if (!block.tokenEnc) return { status: 404, body: { ok: false, error: "لا يوجد بوت مرتبط بهذا الترخيص" } };
  const botToken = telegram.decryptSecret(block.tokenEnc, key);
  if (!botToken) return { status: 500, body: { ok: false, reason: "decrypt_failed", error: "تعذر قراءة توكين البوت" } };

  const code = telegram.startCodeForLicense(tokenHash);
  const found = await telegram.fetchChatCandidates(botToken, {
    code,
    sinceMs: botAttachedAtMs(block),
    fetchImpl
  });
  if (!found.ok) {
    if (found.kind === "webhook_active") {
      return {
        status: 409,
        body: {
          ok: false,
          reason: "webhook_active",
          error: "هذا البوت مرتبط بـ webhook، أزل الـ webhook أولاً ثم أعد المحاولة"
        }
      };
    }
    return {
      status: 502,
      body: { ok: false, reason: found.reason || "telegram_unreachable", error: "تعذر قراءة محادثات البوت من تليجرام" }
    };
  }
  const candidates = found.candidates;
  if (candidates.length === 0) {
    return {
      status: 404,
      body: { ok: false, reason: "no_chats", error: "لا توجد محادثة بعد. افتح رابط البوت واضغط Start ثم أعد المحاولة" }
    };
  }
  let selected = null;
  if (requestedChatId) {
    selected = candidates.find((c) => c.chatId === requestedChatId) || null;
  } else if (candidates.length === 1) {
    selected = candidates[0];
  }
  if (!selected) {
    return { status: 200, body: { ok: false, needsSelection: true, candidates } };
  }

  const probe = await telegram.sendTelegramMessage({
    botToken,
    chatId: selected.chatId,
    text: "تم ربط هذه المحادثة بتطبيق حصن الرسائل. الرسائل المطابقة ستصل هنا.",
    fetchImpl
  });
  await ref.update({
    telegram: {
      ...block,
      chatId: selected.chatId,
      chatType: selected.type,
      chatTitle: selected.title,
      status: probe.ok ? "active" : block.status || "active",
      verifiedAtMs: probe.ok ? now : Number(block.verifiedAtMs || 0),
      lastError: probe.ok ? "" : String(probe.reason || "send_failed"),
      updatedAtMs: now
    },
    updatedAtMs: now
  });
  return {
    status: 200,
    body: { ok: true, chat: selected, verified: probe.ok, error: probe.ok ? null : probe.reason || "send_failed" }
  };
}

async function handleAdminTelegramVerify({ db, key, body, fetchImpl, now = Date.now() }) {
  const tokenHash = tokenHashFrom(body);
  if (!tokenHash) return { status: 400, body: { ok: false, error: "معرف الترخيص مفقود" } };
  if (!key) return { status: 503, body: { ok: false, reason: "server_not_configured", error: "مفتاح التشفير غير مضبوط" } };
  const { ref, exists, data } = await loadLicense(db, tokenHash);
  if (!exists) return { status: 404, body: { ok: false, error: "الترخيص غير موجود" } };
  const block = (data && data.telegram) || {};
  if (!block.tokenEnc) return { status: 404, body: { ok: false, error: "لا يوجد بوت مرتبط بهذا الترخيص" } };
  if (!String(block.chatId || "")) {
    return { status: 400, body: { ok: false, reason: "chat_missing", error: "لم تحدد محادثة الوجهة بعد" } };
  }
  const botToken = telegram.decryptSecret(block.tokenEnc, key);
  if (!botToken) return { status: 500, body: { ok: false, reason: "decrypt_failed", error: "تعذر قراءة توكين البوت" } };

  const probe = await telegram.sendTelegramMessage({
    botToken,
    chatId: String(block.chatId),
    text: "رسالة اختبار من حصن الرسائل. إن وصلتك فهذه المحادثة تعمل.",
    fetchImpl
  });
  await ref.update({
    "telegram.verifiedAtMs": probe.ok ? now : Number(block.verifiedAtMs || 0),
    "telegram.lastError": probe.ok ? "" : String(probe.reason || "send_failed"),
    "telegram.status": probe.kind === "credential_invalid" ? "invalid" : block.status || "active",
    updatedAtMs: now
  });
  if (!probe.ok) {
    return { status: 200, body: { ok: false, reason: probe.reason || "send_failed", kind: probe.kind || "rejected" } };
  }
  return { status: 200, body: { ok: true, verifiedAtMs: now } };
}

async function handleAdminTelegramClear({ db, body, now = Date.now() }) {
  const tokenHash = tokenHashFrom(body);
  if (!tokenHash) return { status: 400, body: { ok: false, error: "معرف الترخيص مفقود" } };
  const { ref, exists } = await loadLicense(db, tokenHash);
  if (!exists) return { status: 404, body: { ok: false, error: "الترخيص غير موجود" } };
  await ref.update({
    telegram: {
      tokenEnc: "",
      tokenMasked: "",
      botId: "",
      botUsername: "",
      chatId: "",
      chatType: "",
      chatTitle: "",
      status: "disabled",
      verifiedAtMs: 0,
      lastError: "",
      botSetAtMs: 0,
      updatedAtMs: now
    },
    updatedAtMs: now
  });
  return { status: 200, body: { ok: true } };
}

module.exports = {
  sha256Hex,
  isValidDeviceId,
  botAttachedAtMs,
  channelStatusForLicense,
  handleChannelCredentials,
  handleChannelConnect,
  handleAdminTelegramSet,
  handleAdminTelegramCapture,
  handleAdminTelegramVerify,
  handleAdminTelegramClear
};
