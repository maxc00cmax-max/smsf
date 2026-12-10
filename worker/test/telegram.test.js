const { test } = require("node:test");
const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const tg = require("../src/telegram.js");

const KEY = crypto.randomBytes(32);
const KEY_B64 = KEY.toString("base64");
const GOOD_TOKEN = "123456789:AAHk3lPq9ZxVbN7mQ2wErTyUiOpAsDfGhJk";

function jsonResponse(status, body) {
  return { status, json: async () => body };
}

test("bot token validation accepts real shapes and rejects junk", () => {
  assert.equal(tg.isValidBotToken(GOOD_TOKEN), true);
  assert.equal(tg.isValidBotToken(`  ${GOOD_TOKEN}  `), true);
  assert.equal(tg.isValidBotToken("123456789"), false);
  assert.equal(tg.isValidBotToken("123456789:"), false);
  assert.equal(tg.isValidBotToken("abc:AAHk3lPq9ZxVbN7mQ2wErTyUiOpAsDfGhJk"), false);
  assert.equal(tg.isValidBotToken("123456789:short"), false);
  assert.equal(tg.isValidBotToken(null), false);
  assert.equal(tg.isValidBotToken(`${GOOD_TOKEN} extra`), false);
});

test("bot token masking never reveals the secret part", () => {
  const masked = tg.maskBotToken(GOOD_TOKEN);
  assert.equal(masked.startsWith("123456789:"), true);
  assert.equal(masked.endsWith(GOOD_TOKEN.slice(-4)), true);
  assert.equal(masked.includes(GOOD_TOKEN.slice(10, -4)), false);
  assert.equal(tg.maskBotToken("").length, 0);
  assert.equal(tg.maskBotToken("garbage").includes("garbage"), false);
  assert.equal(tg.botIdFromToken(GOOD_TOKEN), "123456789");
  assert.equal(tg.botIdFromToken("garbage"), "");
});

test("channel key must be exactly 32 bytes of base64", () => {
  assert.equal(tg.decodeChannelKey(KEY_B64).length, 32);
  assert.equal(tg.decodeChannelKey(""), null);
  assert.equal(tg.decodeChannelKey("not-base64-at-all"), null);
  assert.equal(tg.decodeChannelKey(crypto.randomBytes(16).toString("base64")), null);
});

test("secrets round trip and reject tampering", () => {
  const blob = tg.encryptSecret(GOOD_TOKEN, KEY);
  assert.equal(blob.split(".")[0], "v1");
  assert.equal(tg.decryptSecret(blob, KEY), GOOD_TOKEN);

  const parts = blob.split(".");
  const flipped = parts[3].slice(0, -2) + (parts[3].slice(-2) === "AA" ? "BB" : "AA");
  assert.equal(tg.decryptSecret([parts[0], parts[1], parts[2], flipped].join("."), KEY), null);

  const otherKey = crypto.randomBytes(32);
  assert.equal(tg.decryptSecret(blob, otherKey), null);
  assert.equal(tg.decryptSecret(blob, null), null);
  assert.equal(tg.decryptSecret("nonsense", KEY), null);
});

test("forwarded text mirrors the SMS header format", () => {
  assert.equal(
    tg.formatForwardedMessage({ section: "VF-Cash", sender: "VF-Cash", body: "تم استلام 500" }),
    "[VF-Cash | VF-Cash]\nتم استلام 500"
  );
  assert.equal(tg.formatForwardedMessage({ section: "", sender: "", body: "hi" }), "[SMS | unknown]\nhi");
  assert.equal(tg.formatForwardedMessage({ section: "WhatsApp", sender: "app", body: "x", includeHeader: false }), "x");
  assert.equal(tg.formatForwardedMessage({ body: "   " }), "");
});

test("message chunking respects the limit, prefers newlines, never splits a surrogate pair", () => {
  assert.deepEqual(tg.chunkMessage("short"), ["short"]);
  assert.deepEqual(tg.chunkMessage(""), []);

  const long = "x".repeat(9000);
  const chunks = tg.chunkMessage(long);
  assert.equal(chunks.length, 3);
  assert.ok(chunks.every((c) => c.length <= tg.MAX_MESSAGE_CHARS));
  assert.equal(chunks.join(""), long);

  const lines = Array.from({ length: 400 }, (_, i) => `line ${i} ${"y".repeat(30)}`).join("\n");
  const lineChunks = tg.chunkMessage(lines);
  assert.ok(lineChunks.every((c) => c.length <= tg.MAX_MESSAGE_CHARS));
  assert.equal(lineChunks.join(""), lines);

  const emoji = "😀".repeat(3000);
  const emojiChunks = tg.chunkMessage(emoji);
  assert.equal(emojiChunks.join(""), emoji);
  assert.ok(emojiChunks.every((c) => !/[\uD800-\uDBFF]$/.test(c)));
});

test("telegram error mapping separates retry, dead credential and rejection", () => {
  assert.equal(tg.mapTelegramError(429, { parameters: { retry_after: 12 } }).retryAfterMs, 12000);
  assert.equal(tg.mapTelegramError(429, {}).kind, "retry");
  assert.equal(tg.mapTelegramError(401, { description: "Unauthorized" }).reason, "token_rejected");
  assert.equal(tg.mapTelegramError(403, { description: "Forbidden: bot was blocked by the user" }).reason, "bot_blocked");
  assert.equal(tg.mapTelegramError(403, { description: "Forbidden: bot is not a member of the group chat" }).reason, "bot_not_in_chat");
  assert.equal(tg.mapTelegramError(400, { description: "Bad Request: chat not found" }).reason, "chat_not_found");
  assert.equal(tg.mapTelegramError(400, { description: "Bad Request: message is too long" }).reason, "too_long");
  assert.equal(tg.mapTelegramError(502, {}).kind, "retry");
  assert.equal(tg.mapTelegramError(0, null).reason, "network");
});

test("send succeeds, chunks long text and reports ids", async () => {
  const calls = [];
  const fetchImpl = async (url, init) => {
    calls.push({ url, body: JSON.parse(init.body) });
    return jsonResponse(200, { ok: true, result: { message_id: calls.length } });
  };
  const res = await tg.sendTelegramMessage({
    botToken: GOOD_TOKEN,
    chatId: "-1001234567890",
    text: "z".repeat(5000),
    fetchImpl
  });
  assert.equal(res.ok, true);
  assert.equal(res.sentChunks, 2);
  assert.equal(calls.length, 2);
  assert.ok(calls[0].url.includes(`/bot${GOOD_TOKEN}/sendMessage`));
  assert.equal(calls[0].body.chat_id, "-1001234567890");
  assert.equal(calls[0].body.disable_web_page_preview, true);
});

test("rate limit surfaces retry_after and a blocked bot surfaces a dead credential", async () => {
  const limited = await tg.sendTelegramMessage({
    botToken: GOOD_TOKEN,
    chatId: "1",
    text: "hi",
    fetchImpl: async () => jsonResponse(429, { ok: false, error_code: 429, parameters: { retry_after: 7 } })
  });
  assert.equal(limited.ok, false);
  assert.equal(limited.kind, "retry");
  assert.equal(limited.retryAfterMs, 7000);

  const blocked = await tg.sendTelegramMessage({
    botToken: GOOD_TOKEN,
    chatId: "1",
    text: "hi",
    fetchImpl: async () => jsonResponse(403, { ok: false, description: "Forbidden: bot was blocked by the user" })
  });
  assert.equal(blocked.kind, "credential_invalid");
  assert.equal(blocked.reason, "bot_blocked");
});

test("a failure midway through a long message is reported as partial so it is not blindly retried", async () => {
  let n = 0;
  const res = await tg.sendTelegramMessage({
    botToken: GOOD_TOKEN,
    chatId: "1",
    text: "q".repeat(5000),
    fetchImpl: async () => {
      n += 1;
      return n === 1 ? jsonResponse(200, { ok: true }) : jsonResponse(400, { ok: false, description: "Bad Request: chat not found" });
    }
  });
  assert.equal(res.ok, false);
  assert.equal(res.kind, "partial");
  assert.equal(res.sentChunks, 1);
  assert.equal(res.totalChunks, 2);
});

test("a network failure is retryable, not a rejection", async () => {
  const res = await tg.sendTelegramMessage({
    botToken: GOOD_TOKEN,
    chatId: "1",
    text: "hi",
    fetchImpl: async () => {
      throw new Error("socket hang up");
    }
  });
  assert.equal(res.ok, false);
  assert.equal(res.kind, "retry");
  assert.equal(res.reason, "network");
});

test("chat capture takes only the chat that used the matching start code", () => {
  const updates = [
    { update_id: 1, message: { date: 100, chat: { id: 11, type: "private", first_name: "Old" }, text: "/start hOTHERCODE1" } },
    { update_id: 2, message: { date: 200, chat: { id: 22, type: "private", first_name: "Shop", username: "shop" }, text: "/start habcdef1234" } }
  ];
  const candidates = tg.collectChatCandidates(updates, { code: "habcdef1234" });
  assert.equal(candidates.length, 1);
  assert.equal(candidates[0].chatId, "22");
  assert.equal(candidates[0].type, "private");
  assert.equal(candidates[0].title, "Shop");
});

test("chat capture handles groups, channel posts and empty pages", () => {
  const updates = [
    { message: { date: 10, chat: { id: -1001, type: "supergroup", title: "Shop payments" }, text: "hello bot" } },
    { channel_post: { date: 20, chat: { id: -1002, type: "channel", title: "Payments channel" }, text: "post" } },
    { message: { date: 30, chat: { id: 55, type: "private" }, text: "no start command" } }
  ];
  // No code supplied: every chat that has talked to the bot is a candidate, newest first,
  // because the admin picks from the list in that path.
  const candidates = tg.collectChatCandidates(updates, {});
  assert.equal(candidates.length, 3);
  assert.deepEqual(candidates.map((c) => c.chatId), ["55", "-1002", "-1001"]);

  // With a code, a private chat that never used the code is excluded, while groups and
  // channels stay candidates because they cannot send /start reliably.
  const withCode = tg.collectChatCandidates(updates, { code: "habcdef1234" });
  assert.deepEqual(withCode.map((c) => c.chatId), ["-1002", "-1001"]);

  assert.deepEqual(tg.collectChatCandidates([], {}), []);
  assert.deepEqual(tg.collectChatCandidates(null, {}), []);
});

test("an active webhook is reported instead of silently returning no chats", async () => {
  const res = await tg.fetchChatCandidates(GOOD_TOKEN, {
    fetchImpl: async () =>
      jsonResponse(409, { ok: false, error_code: 409, description: "Conflict: can't use getUpdates method while webhook is active" })
  });
  assert.equal(res.ok, false);
  assert.equal(res.kind, "webhook_active");
});

test("start link and code are stable and safe", () => {
  const code = tg.startCodeForLicense("a".repeat(64));
  assert.equal(code, "haaaaaaaaaa");
  assert.equal(tg.startCodeForLicense("short"), "");
  assert.equal(tg.buildStartLink("@hisn_bot", code), "https://t.me/hisn_bot?start=haaaaaaaaaa");
  assert.equal(tg.buildStartLink("", code), "");
});

test("credential gating: active, expired, revoked, wrong device, unconfigured, missing chat", () => {
  const now = 1_800_000_000_000;
  const base = {
    status: "active",
    expiresAtMs: now + 86_400_000,
    deviceBound: true,
    targetDeviceId: "DEV-AAAA-BBBB-CCCC",
    boundDeviceId: "DEV-AAAA-BBBB-CCCC",
    telegram: { tokenEnc: "v1.x.y.z", chatId: "-1001", status: "active" }
  };
  assert.equal(tg.evaluateChannelAccess(base, "DEV-AAAA-BBBB-CCCC", now).ok, true);
  assert.equal(tg.evaluateChannelAccess(base, "DEV-ZZZZ-YYYY-XXXX", now).reason, "wrong_device");
  assert.equal(tg.evaluateChannelAccess({ ...base, status: "revoked" }, "DEV-AAAA-BBBB-CCCC", now).reason, "revoked");
  assert.equal(tg.evaluateChannelAccess({ ...base, expiresAtMs: now - 1 }, "DEV-AAAA-BBBB-CCCC", now).reason, "expired");
  assert.equal(tg.evaluateChannelAccess({ ...base, telegram: null }, "DEV-AAAA-BBBB-CCCC", now).reason, "not_configured");
  assert.equal(
    tg.evaluateChannelAccess({ ...base, telegram: { ...base.telegram, chatId: "" } }, "DEV-AAAA-BBBB-CCCC", now).reason,
    "chat_missing"
  );
  assert.equal(tg.evaluateChannelAccess(null, "x", now).reason, "not_found");
  const unbound = { ...base, boundDeviceId: "", deviceBound: false, targetDeviceId: "ANY-DEVICE" };
  assert.equal(tg.evaluateChannelAccess(unbound, "any-device-id", now).ok, true);
});

test("admin summary never contains the encrypted blob or the raw token", () => {
  const summary = tg.summarizeTelegramForAdmin({
    tokenEnc: "v1.secret.blob.here",
    botUsername: "hisn_shop_bot",
    botId: "123456789",
    tokenMasked: "123456789:****AsDf",
    chatId: "-1001",
    chatType: "supergroup",
    chatTitle: "Shop payments",
    status: "active",
    verifiedAtMs: 5
  });
  assert.equal(summary.configured, true);
  assert.equal(summary.botUsername, "hisn_shop_bot");
  const serialized = JSON.stringify(summary);
  assert.equal(serialized.includes("v1.secret"), false);
  assert.equal(serialized.includes(GOOD_TOKEN), false);
  assert.deepEqual(tg.summarizeTelegramForAdmin(null), { configured: false });
});

test("chat capture ignores a group that spoke before this licence's bot was attached", () => {
  const attachedAtMs = 1_700_000_000_000;
  const updates = [
    // Old group message, from before the bot was attached to this licence.
    { message: { chat: { id: -1001, type: "supergroup", title: "Old group" }, text: "hi", date: 1_699_000_000 } },
    // The same group again, after the attach: this is the shop's own destination.
    { message: { chat: { id: -1001, type: "supergroup", title: "Old group" }, text: "hi", date: 1_700_000_100 } },
    // A different group that only spoke before the attach.
    { message: { chat: { id: -1002, type: "group", title: "Stale" }, text: "hi", date: 1_699_500_000 } }
  ];

  // sinceMs is a wall-clock millisecond value, the same unit as message.date * 1000.
  const filtered = tg.collectChatCandidates(updates, { sinceMs: attachedAtMs });
  assert.deepEqual(filtered.map((c) => c.chatId), ["-1001"]);

  // Without a since value every chat in the window stays a candidate, as before.
  const unfiltered = tg.collectChatCandidates(updates, {});
  assert.deepEqual(unfiltered.map((c) => c.chatId), ["-1001", "-1002"]);
});

test("the capture window never drops a message that carries no timestamp", () => {
  const updates = [{ message: { chat: { id: -1009, type: "group", title: "No date" }, text: "hi" } }];
  const candidates = tg.collectChatCandidates(updates, { sinceMs: 1_700_000_000_000 });
  assert.deepEqual(candidates.map((c) => c.chatId), ["-1009"]);
});
