const { test } = require("node:test");
const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const api = require("../src/channelApi.js");
const tg = require("../src/telegram.js");

const KEY = crypto.randomBytes(32);
const BOT = "123456789:AAHk3lPq9ZxVbN7mQ2wErTyUiOpAsDfGhJk";
const DEVICE = "DEV-AAAA-BBBB-CCCC";
const HASH = api.sha256Hex("HF1.payload.signature");
const LICENSE_TOKEN = "HF1.payload.signature";

function setPath(target, path, value) {
  const parts = path.split(".");
  let cursor = target;
  for (let i = 0; i < parts.length - 1; i += 1) {
    if (typeof cursor[parts[i]] !== "object" || cursor[parts[i]] === null) cursor[parts[i]] = {};
    cursor = cursor[parts[i]];
  }
  cursor[parts[parts.length - 1]] = value;
}

function fakeDb(seed = {}) {
  const store = new Map(Object.entries(seed));
  const doc = (id) => ({
    get: async () => ({ exists: store.has(id), data: () => store.get(id) }),
    update: async (patch) => {
      const current = { ...(store.get(id) || {}) };
      for (const [k, v] of Object.entries(patch)) setPath(current, k, v);
      store.set(id, current);
    },
    set: async (value) => store.set(id, value),
    create: async (value) => {
      if (store.has(id)) {
        const err = new Error("ALREADY_EXISTS");
        err.code = 6;
        throw err;
      }
      store.set(id, value);
    },
    delete: async () => store.delete(id)
  });
  return {
    store,
    collection: (name) => ({
      doc: (id) => doc(`${name}/${id}`),
      orderBy: () => ({ limit: () => ({ get: async () => ({ docs: [] }) }) })
    })
  };
}

function license(overrides = {}) {
  return {
    label: "Shop A",
    status: "active",
    expiresAtMs: Date.now() + 86_400_000,
    deviceBound: true,
    targetDeviceId: DEVICE,
    boundDeviceId: DEVICE,
    telegram: {
      tokenEnc: tg.encryptSecret(BOT, KEY),
      tokenMasked: tg.maskBotToken(BOT),
      botId: "123456789",
      botUsername: "hisn_shop_bot",
      chatId: "-1001234567890",
      chatType: "supergroup",
      chatTitle: "Shop payments",
      status: "active",
      verifiedAtMs: 0,
      lastError: "",
      updatedAtMs: 0
    },
    ...overrides
  };
}

function seeded(overrides) {
  const db = fakeDb({ [`licenses/${HASH}`]: license(overrides) });
  return db;
}

function jsonResponse(status, body) {
  return { status, json: async () => body };
}

const getMeOk = async () => jsonResponse(200, { ok: true, result: { id: 123456789, is_bot: true, first_name: "Hisn", username: "hisn_shop_bot" } });

// ------------------------------------------------------------------ credentials

test("credentials are served to the right device and the stored document never holds plaintext", async () => {
  const db = seeded();
  const out = await api.handleChannelCredentials({
    db,
    key: KEY,
    body: { token: LICENSE_TOKEN, deviceId: DEVICE },
    now: Date.now()
  });
  assert.equal(out.status, 200);
  assert.equal(out.body.telegram.botToken, BOT);
  assert.equal(out.body.telegram.chatId, "-1001234567890");
  assert.equal(out.body.telegram.chatType, "supergroup");

  const stored = JSON.stringify(db.store.get(`licenses/${HASH}`));
  assert.equal(stored.includes(BOT), false, "plaintext bot token must never be stored");
  assert.ok(db.store.get(`licenses/${HASH}`).telegram.lastFetchAtMs > 0);
});

test("credentials are refused for revoked, expired, wrong-device, unconfigured and malformed requests", async () => {
  const now = Date.now();
  const cases = [
    [{ status: "revoked" }, DEVICE, "revoked", 403],
    [{ expiresAtMs: now - 1 }, DEVICE, "expired", 403],
    [{ boundDeviceId: "DEV-OTHER-DEVI-CE00" }, DEVICE, "wrong_device", 403],
    [{ telegram: null }, DEVICE, "not_configured", 404]
  ];
  for (const [overrides, deviceId, reason, status] of cases) {
    const out = await api.handleChannelCredentials({
      db: seeded(overrides),
      key: KEY,
      body: { token: LICENSE_TOKEN, deviceId },
      now
    });
    assert.equal(out.status, status, reason);
    assert.equal(out.body.reason, reason);
  }

  const badToken = await api.handleChannelCredentials({ db: seeded(), key: KEY, body: { token: "nope", deviceId: DEVICE }, now });
  assert.equal(badToken.status, 400);
  const badDevice = await api.handleChannelCredentials({ db: seeded(), key: KEY, body: { token: LICENSE_TOKEN, deviceId: "x" }, now });
  assert.equal(badDevice.status, 400);
  const noKey = await api.handleChannelCredentials({ db: seeded(), key: null, body: { token: LICENSE_TOKEN, deviceId: DEVICE }, now });
  assert.equal(noKey.status, 503);
});

test("a second credential pull inside 15 seconds is throttled", async () => {
  const db = seeded();
  const now = Date.now();
  const first = await api.handleChannelCredentials({ db, key: KEY, body: { token: LICENSE_TOKEN, deviceId: DEVICE }, now });
  assert.equal(first.status, 200);
  const second = await api.handleChannelCredentials({ db, key: KEY, body: { token: LICENSE_TOKEN, deviceId: DEVICE }, now: now + 5000 });
  assert.equal(second.status, 429);
  assert.ok(second.body.retryAfterMs > 0);
  const third = await api.handleChannelCredentials({ db, key: KEY, body: { token: LICENSE_TOKEN, deviceId: DEVICE }, now: now + 16000 });
  assert.equal(third.status, 200);
});

test("a licence whose telegram block was cleared reports not_configured", async () => {
  const db = seeded();
  await api.handleAdminTelegramClear({ db, body: { tokenHash: HASH } });
  const out = await api.handleChannelCredentials({ db, key: KEY, body: { token: LICENSE_TOKEN, deviceId: DEVICE }, now: Date.now() });
  assert.equal(out.status, 404);
  assert.equal(out.body.reason, "not_configured");
  assert.equal(api.channelStatusForLicense(db.store.get(`licenses/${HASH}`)).telegram.configured, false);
});

// ------------------------------------------------------------------ admin set

test("attaching a bot verifies it with getMe, encrypts it and returns the start link", async () => {
  const db = seeded();
  const out = await api.handleAdminTelegramSet({
    db,
    key: KEY,
    body: { tokenHash: HASH, botToken: BOT },
    fetchImpl: getMeOk
  });
  assert.equal(out.status, 200);
  assert.equal(out.body.botUsername, "hisn_shop_bot");
  assert.equal(out.body.startLink, `https://t.me/hisn_shop_bot?start=${tg.startCodeForLicense(HASH)}`);

  const stored = db.store.get(`licenses/${HASH}`).telegram;
  assert.equal(stored.botUsername, "hisn_shop_bot");
  assert.equal(tg.decryptSecret(stored.tokenEnc, KEY), BOT);
  assert.equal(JSON.stringify(stored).includes(BOT), false);
});

test("a rejected or unreachable bot token is refused before anything is stored", async () => {
  const before = seeded();
  const rejected = await api.handleAdminTelegramSet({
    db: before,
    key: KEY,
    body: { tokenHash: HASH, botToken: BOT },
    fetchImpl: async () => jsonResponse(401, { ok: false, description: "Unauthorized" })
  });
  assert.equal(rejected.status, 400);
  assert.equal(rejected.body.reason, "token_rejected");
  assert.equal(before.store.get(`licenses/${HASH}`).telegram.botUsername, "hisn_shop_bot");

  const offline = await api.handleAdminTelegramSet({
    db: seeded(),
    key: KEY,
    body: { tokenHash: HASH, botToken: BOT },
    fetchImpl: async () => {
      throw new Error("no route to host");
    }
  });
  assert.equal(offline.status, 502);

  const malformed = await api.handleAdminTelegramSet({ db: seeded(), key: KEY, body: { tokenHash: HASH, botToken: "123:short" } });
  assert.equal(malformed.status, 400);
  assert.equal(malformed.body.reason, "bad_bot_token");

  const missing = await api.handleAdminTelegramSet({ db: seeded(), key: KEY, body: { tokenHash: "deadbeef", botToken: BOT } });
  assert.equal(missing.status, 400);

  const noLicense = await api.handleAdminTelegramSet({ db: fakeDb(), key: KEY, body: { tokenHash: HASH, botToken: BOT }, fetchImpl: getMeOk });
  assert.equal(noLicense.status, 404);

  const noKey = await api.handleAdminTelegramSet({ db: seeded(), key: null, body: { tokenHash: HASH, botToken: BOT }, fetchImpl: getMeOk });
  assert.equal(noKey.status, 503);
});

// ------------------------------------------------------------------ capture

test("capture records the single chat that started the bot and sends a confirmation", async () => {
  const db = seeded();
  const sent = [];
  const fetchImpl = async (url, init) => {
    if (url.includes("/getUpdates")) {
      return jsonResponse(200, {
        ok: true,
        result: [
          {
            message: {
              date: 1000,
              chat: { id: -1001234567890, type: "supergroup", title: "Shop payments" },
              text: "hi"
            }
          }
        ]
      });
    }
    sent.push(JSON.parse(init.body));
    return jsonResponse(200, { ok: true, result: { message_id: 1 } });
  };
  const out = await api.handleAdminTelegramCapture({ db, key: KEY, body: { tokenHash: HASH }, fetchImpl });
  assert.equal(out.status, 200);
  assert.equal(out.body.verified, true);
  assert.equal(out.body.chat.chatId, "-1001234567890");
  assert.equal(sent.length, 1);
  assert.equal(sent[0].chat_id, "-1001234567890");

  const stored = db.store.get(`licenses/${HASH}`).telegram;
  assert.equal(stored.chatType, "supergroup");
  assert.equal(stored.chatTitle, "Shop payments");
  assert.ok(stored.verifiedAtMs > 0);
});

test("capture asks the admin to pick when the bot already talks to several chats", async () => {
  const db = seeded();
  const fetchImpl = async () =>
    jsonResponse(200, {
      ok: true,
      result: [
        { message: { date: 10, chat: { id: -1001, type: "supergroup", title: "A" }, text: "x" } },
        { message: { date: 20, chat: { id: -1002, type: "channel", title: "B" }, text: "y" } }
      ]
    });
  const out = await api.handleAdminTelegramCapture({ db, key: KEY, body: { tokenHash: HASH }, fetchImpl });
  assert.equal(out.status, 200);
  assert.equal(out.body.ok, false);
  assert.equal(out.body.needsSelection, true);
  assert.equal(out.body.candidates.length, 2);

  const picked = await api.handleAdminTelegramCapture({
    db,
    key: KEY,
    body: { tokenHash: HASH, chatId: "-1002" },
    fetchImpl
  });
  assert.equal(picked.status, 200);
  assert.equal(picked.body.chat.chatId, "-1002");
  assert.equal(db.store.get(`licenses/${HASH}`).telegram.chatId, "-1002");
});

test("capture reports a webhook, an empty inbox and a missing bot distinctly", async () => {
  const webhook = await api.handleAdminTelegramCapture({
    db: seeded(),
    key: KEY,
    body: { tokenHash: HASH },
    fetchImpl: async () => jsonResponse(409, { ok: false, description: "Conflict: can't use getUpdates while webhook is active" })
  });
  assert.equal(webhook.status, 409);
  assert.equal(webhook.body.reason, "webhook_active");

  const empty = await api.handleAdminTelegramCapture({
    db: seeded(),
    key: KEY,
    body: { tokenHash: HASH },
    fetchImpl: async () => jsonResponse(200, { ok: true, result: [] })
  });
  assert.equal(empty.status, 404);
  assert.equal(empty.body.reason, "no_chats");

  const noBot = await api.handleAdminTelegramCapture({
    db: seeded({ telegram: null }),
    key: KEY,
    body: { tokenHash: HASH },
    fetchImpl: getMeOk
  });
  assert.equal(noBot.status, 404);
});

test("capture stores the failure reason when the confirmation cannot be delivered", async () => {
  const db = seeded();
  const fetchImpl = async (url) => {
    if (url.includes("/getUpdates")) {
      return jsonResponse(200, {
        ok: true,
        result: [{ message: { date: 5, chat: { id: 77, type: "private", first_name: "Shop" }, text: "/start " + tg.startCodeForLicense(HASH) } }]
      });
    }
    return jsonResponse(403, { ok: false, description: "Forbidden: bot was blocked by the user" });
  };
  const out = await api.handleAdminTelegramCapture({ db, key: KEY, body: { tokenHash: HASH }, fetchImpl });
  assert.equal(out.status, 200);
  assert.equal(out.body.verified, false);
  assert.equal(out.body.error, "bot_blocked");
  assert.equal(db.store.get(`licenses/${HASH}`).telegram.lastError, "bot_blocked");
  assert.equal(db.store.get(`licenses/${HASH}`).telegram.verifiedAtMs, 0);
});

// ------------------------------------------------------------------ verify and clear

test("verify marks the credential invalid when the bot was removed from the chat", async () => {
  const db = seeded();
  const out = await api.handleAdminTelegramVerify({
    db,
    key: KEY,
    body: { tokenHash: HASH },
    fetchImpl: async () => jsonResponse(403, { ok: false, description: "Forbidden: bot is not a member of the group chat" })
  });
  assert.equal(out.status, 200);
  assert.equal(out.body.ok, false);
  assert.equal(out.body.kind, "credential_invalid");
  assert.equal(db.store.get(`licenses/${HASH}`).telegram.status, "invalid");
  assert.equal(db.store.get(`licenses/${HASH}`).telegram.lastError, "bot_not_in_chat");
});

test("verify refuses a licence with no destination chat yet", async () => {
  const db = seeded();
  db.store.get(`licenses/${HASH}`).telegram.chatId = "";
  const out = await api.handleAdminTelegramVerify({ db, key: KEY, body: { tokenHash: HASH }, fetchImpl: getMeOk });
  assert.equal(out.status, 400);
  assert.equal(out.body.reason, "chat_missing");
});

test("clear wipes the bot but leaves the licence itself intact", async () => {
  const db = seeded();
  const out = await api.handleAdminTelegramClear({ db, body: { tokenHash: HASH } });
  assert.equal(out.status, 200);
  const doc = db.store.get(`licenses/${HASH}`);
  assert.equal(doc.telegram.tokenEnc, "");
  assert.equal(doc.telegram.status, "disabled");
  assert.equal(doc.status, "active");
  assert.equal(doc.boundDeviceId, DEVICE);
});

test("channel status shown to the app carries no secret", async () => {
  const status = api.channelStatusForLicense(license());
  assert.equal(status.telegram.configured, true);
  assert.equal(status.telegram.botUsername, "hisn_shop_bot");
  assert.equal(JSON.stringify(status).includes(BOT), false);
  assert.equal(JSON.stringify(status).includes("tokenEnc"), false);
});

// ------------------------------------------------------------------ app-initiated connect

test("the shop connects by pressing Start, and the app records the chat", async () => {
  const db = seeded();
  const sent = [];
  const code = tg.startCodeForLicense(HASH);
  const fetchImpl = async (url, init) => {
    if (url.includes("/getUpdates")) {
      return jsonResponse(200, {
        ok: true,
        result: [
          { message: { date: 50, chat: { id: 9911, type: "private", first_name: "Shop owner" }, text: `/start ${code}` } }
        ]
      });
    }
    sent.push(JSON.parse(init.body));
    return jsonResponse(200, { ok: true, result: { message_id: 3 } });
  };
  const out = await api.handleChannelConnect({ db, key: KEY, body: { token: LICENSE_TOKEN, deviceId: DEVICE }, fetchImpl });
  assert.equal(out.status, 200);
  assert.equal(out.body.ok, true);
  assert.equal(out.body.verified, true);
  assert.equal(out.body.telegram.chatId, "9911");
  assert.equal(out.body.telegram.chatType, "private");
  assert.equal(sent[0].chat_id, "9911");

  const stored = db.store.get(`licenses/${HASH}`).telegram;
  assert.equal(stored.chatId, "9911");
  assert.equal(stored.chatType, "private");
  assert.ok(stored.verifiedAtMs > 0);
});

test("connect says exactly what is missing: no bot, no Start yet, or several chats", async () => {
  const noBot = await api.handleChannelConnect({
    db: seeded({ telegram: null }),
    key: KEY,
    body: { token: LICENSE_TOKEN, deviceId: DEVICE }
  });
  assert.equal(noBot.status, 404);
  assert.equal(noBot.body.reason, "not_configured");

  const noStart = await api.handleChannelConnect({
    db: seeded(),
    key: KEY,
    body: { token: LICENSE_TOKEN, deviceId: DEVICE },
    fetchImpl: async () => jsonResponse(200, { ok: true, result: [] })
  });
  assert.equal(noStart.status, 404);
  assert.equal(noStart.body.reason, "no_chats");

  const many = await api.handleChannelConnect({
    db: seeded(),
    key: KEY,
    body: { token: LICENSE_TOKEN, deviceId: DEVICE },
    fetchImpl: async () =>
      jsonResponse(200, {
        ok: true,
        result: [
          { message: { date: 1, chat: { id: -11, type: "supergroup", title: "A" }, text: "x" } },
          { message: { date: 2, chat: { id: -22, type: "supergroup", title: "B" }, text: "y" } }
        ]
      })
  });
  assert.equal(many.status, 200);
  assert.equal(many.body.needsSelection, true);
  assert.equal(many.body.candidates.length, 2);
});

test("connect is refused on a revoked licence or the wrong device", async () => {
  const revoked = await api.handleChannelConnect({
    db: seeded({ status: "revoked" }),
    key: KEY,
    body: { token: LICENSE_TOKEN, deviceId: DEVICE }
  });
  assert.equal(revoked.status, 403);
  assert.equal(revoked.body.reason, "revoked");

  const wrongDevice = await api.handleChannelConnect({
    db: seeded({ boundDeviceId: "DEV-OTHER-DEVI-CE00" }),
    key: KEY,
    body: { token: LICENSE_TOKEN, deviceId: DEVICE }
  });
  assert.equal(wrongDevice.status, 403);
  assert.equal(wrongDevice.body.reason, "wrong_device");
});

test("credentials carry the start link so the app can open the right bot", async () => {
  const out = await api.handleChannelCredentials({
    db: seeded(),
    key: KEY,
    body: { token: LICENSE_TOKEN, deviceId: DEVICE },
    now: Date.now()
  });
  assert.equal(out.status, 200);
  assert.equal(out.body.startLink, `https://t.me/hisn_shop_bot?start=${tg.startCodeForLicense(HASH)}`);
});

test("capture refuses a group that only spoke before the bot was attached to this licence", async () => {
  const attachedAtMs = Date.now();
  const staleOnly = async (url) => {
    if (url.includes("/getUpdates")) {
      return jsonResponse(200, {
        ok: true,
        result: [
          {
            message: {
              // Ten minutes before this licence's bot was attached: not this shop's chat.
              date: Math.floor((attachedAtMs - 600_000) / 1000),
              chat: { id: -1009, type: "group", title: "Someone else's group" },
              text: "hi"
            }
          }
        ]
      });
    }
    return jsonResponse(200, { ok: true, result: { message_id: 1 } });
  };

  const db = fakeDb({
    [`licenses/${HASH}`]: license({ telegram: { ...license().telegram, botSetAtMs: attachedAtMs } })
  });
  const out = await api.handleAdminTelegramCapture({
    db,
    key: KEY,
    body: { tokenHash: HASH },
    fetchImpl: staleOnly,
    now: attachedAtMs + 1_000
  });

  assert.equal(out.status, 404);
  assert.equal(out.body.reason, "no_chats");
});

test("capture accepts a group that spoke after the bot was attached", async () => {
  const attachedAtMs = Date.now();
  const fresh = async (url) => {
    if (url.includes("/getUpdates")) {
      return jsonResponse(200, {
        ok: true,
        result: [
          {
            message: {
              date: Math.floor((attachedAtMs + 60_000) / 1000),
              chat: { id: -1010, type: "group", title: "Shop group" },
              text: "hi"
            }
          }
        ]
      });
    }
    return jsonResponse(200, { ok: true, result: { message_id: 1 } });
  };

  const db = fakeDb({
    [`licenses/${HASH}`]: license({ telegram: { ...license().telegram, botSetAtMs: attachedAtMs } })
  });
  const out = await api.handleAdminTelegramCapture({
    db,
    key: KEY,
    body: { tokenHash: HASH },
    fetchImpl: fresh,
    now: attachedAtMs + 120_000
  });

  assert.equal(out.status, 200);
  assert.equal(out.body.chat.chatId, "-1010");
});

test("botAttachedAtMs falls back to the block's updatedAtMs for a licence bound before this field existed", () => {
  assert.equal(api.botAttachedAtMs({ botSetAtMs: 5, updatedAtMs: 9 }), 5);
  assert.equal(api.botAttachedAtMs({ updatedAtMs: 9 }), 9);
  assert.equal(api.botAttachedAtMs({}), 0);
  assert.equal(api.botAttachedAtMs(null), 0);
});
