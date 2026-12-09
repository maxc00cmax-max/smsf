# Telegram forwarding channel

Forwarding can deliver through the shop's own Telegram bot, alongside SMS or instead of it.
Each customer creates their own bot with BotFather and gives the token to support. Per-customer
bots are deliberate: a leaked token then costs that customer their own bot, not everyone's.

## Deploy the server first

1. Create the encryption key once per project:

   ```
   openssl rand -base64 32
   firebase functions:secrets:set CHANNEL_SECRET_KEY
   ```

   The function declares `secrets: ["CHANNEL_SECRET_KEY"]`, so a deploy without it fails on
   purpose. Without the key the Telegram endpoints answer 503 instead of storing a token in
   plaintext.

2. Deploy functions. Bot tokens are stored in Firestore encrypted with AES-256-GCM under that
   key, in `licenses/{sha256(token)}.telegram.tokenEnc`. The plaintext token is never written to
   Firestore and never returned by any list endpoint.

## Endpoints

| Route | Auth | Purpose |
| --- | --- | --- |
| `POST /v1/channel/credentials` | licence token + device id | hands the app the bot token and destination chat, throttled to one pull per 15s |
| `POST /v1/channel/connect` | licence token + device id | shop-initiated: records the chat that pressed Start, sends a confirmation |
| `POST /v1/admin/telegram/set` | admin session | validates the bot with getMe, stores it encrypted, returns the start link |
| `POST /v1/admin/telegram/capture` | admin session | server-side capture of the destination chat |
| `POST /v1/admin/telegram/verify` | admin session | sends a live test message |
| `POST /v1/admin/telegram/clear` | admin session | detaches the bot without touching the licence |

## The two flows

Private chat:
1. Support pastes the bot token on the admin screen. The server calls getMe, learns the bot
   username and returns a start link carrying a code derived from the licence hash.
2. The shop opens the link and presses Start.
3. The app calls `/v1/channel/connect`. The server reads one getUpdates page, keeps the chat
   that used that exact code, sends a confirmation message and stores the chat id.

Group or channel: the shop adds the bot to the group (or makes it an admin of the channel) and
sends any message. The same connect call records the chat; if several chats are involved the
server returns the list and the app asks the shop to pick one.

Sharp edges the code handles explicitly:
- getUpdates returns nothing when the customer has set a webhook on their bot, so the server
  answers `webhook_active` instead of silently finding no chats.
- A bot that was removed from the group, blocked by the user, or had its token revoked maps to
  `bot_not_in_chat`, `bot_blocked` or `token_rejected`. The app then stops the Telegram channel
  only, keeps SMS running, tells the shop in Arabic, and the admin sees the state on the licence.
- Telegram rate limits are honoured through `retry_after` instead of a blind retry.

## App behaviour

- One queue row per inbound message per channel, so "both" mode delivers twice without the
  dedupe in one channel suppressing the other.
- Same gates for both channels: licence, security audit, verified rule, verified destination.
- Real send failures use the existing 30s/2m/5m/10m ladder. Environment failures (no internet,
  Telegram down) go to a `DEFERRED` state and are retried for up to 24 hours, because a shop
  that loses signal for twenty minutes must not lose payment notifications.
- The bot token is cached on the device through the Keystore vault (hardware-backed AES-GCM) so
  forwarding survives a backend outage. A failed refresh keeps the cached token; only an
  explicit "no bot attached" answer clears it.
- Telegram is online by nature. SMS keeps working with no data connection.

## Tests

```
cd functions && npm test        # 35 tests, no Firebase needed
```

Kotlin tests for the chunker, channel selection and readiness live in
`app/src/test/java/com/example/TelegramChannelUnitTest.kt` and run with the normal Gradle test
task.

## Known limits

- The bot token has to exist on the phone to call Telegram directly. The alternative is relaying
  every message through the function, which costs per message and puts message bodies on the
  server. Chosen: direct send, per-customer bots, token encrypted at rest in both places.
- The app cannot be built in the agent workspace (no Android SDK), so the Kotlin side is
  reviewed but not compiled there. Run `./gradlew test assembleDebug` before shipping.
