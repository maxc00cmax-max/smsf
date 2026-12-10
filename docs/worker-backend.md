# The backend on Cloudflare Workers

The licence API runs as a Cloudflare Worker with a D1 database. It replaces the Firebase
functions, which needed a payment card on the project.

The app's contract is unchanged: same `/v1` paths, same request and response shapes, same error
strings, same `HF1.` licence token format. A phone that works against the old backend works
against this one; only the URL it talks to changes, and that is a field in the app's admin screen.

Live URL: `https://hisn-sms-api.hisn-sms.workers.dev`

## What is where

| Piece | Value |
| --- | --- |
| Worker name | `hisn-sms-api` |
| workers.dev subdomain | `hisn-sms` |
| D1 database | `hisn_sms`, id `6d0a258e-4247-41c6-9ea5-882c2db4cd55` |
| Cron | `17 3 * * *` (daily retention sweep) |
| Code | `worker/` in this repo, entry `worker/src/worker.mjs` |
| Config | `worker/wrangler.toml` |

The Worker holds every route: support config, licence activate/status, Telegram channel
credentials and connect, and the whole admin surface (session, issue, revoke, list, Telegram
management, support config).

## Deploy in one command

```bash
cd worker
npx wrangler deploy
```

`wrangler` picks up `CLOUDFLARE_API_TOKEN` and `CLOUDFLARE_ACCOUNT_ID` from the environment, or
uses a token from `npx wrangler login` if you signed in interactively. The token needs
**Workers Scripts: Edit** and **D1: Edit** on this account only.

First time only, in this order:

```bash
cd worker
npx wrangler d1 create hisn_sms                      # prints the database id
# put that id into wrangler.toml, then:
npx wrangler d1 execute hisn_sms --remote --file schema.sql
npx wrangler secret put LICENSE_SIGNING_KEY          # paste the ECDSA P-256 private key PEM
npx wrangler secret put ADMIN_TOKEN_HMAC             # "<keyHex>:<tagHex>", see below
npx wrangler secret put CHANNEL_SECRET_KEY           # 32 random bytes, base64
npx wrangler deploy
```

## Secrets

Three, and none of them belong in the repository.

**LICENSE_SIGNING_KEY** is the ECDSA P-256 private key that signs licence tokens. It is the same
key the Firebase backend used, so licences already issued keep working. Before deploying it,
prove it is the key phones trust:

```bash
node scripts/check-worker-key.js /path/to/private.pem
# must print: signed token verifies against the app key: true
```

**ADMIN_TOKEN_HMAC** is `<keyHex>:<tagHex>`: a 32-byte random key and the HMAC-SHA256 of the
normalized Master Admin Token under that key. Both halves live in one secret so they can never be
deployed out of step. Mint one straight into the secret prompt, with the token on stdin so it
never lands in your shell history:

```bash
printf '%s' "$ADMIN_TOKEN" | node worker/scripts/make-admin-hmac.js | npx wrangler secret put ADMIN_TOKEN_HMAC
```

The admin token itself is never stored anywhere: the server keeps the tag, compares in constant
time, and hands back a 30-minute session.

**CHANNEL_SECRET_KEY** is the AES-256-GCM key that protects each shop's Telegram bot token at
rest. Changing it makes every stored bot token unreadable, so rotate it only with a plan to have
shops reconnect.

## Checking it worked

```bash
node scripts/check-worker.js https://hisn-sms-api.hisn-sms.workers.dev "$ADMIN_TOKEN"
```

It walks the whole lifecycle against the deployed URL and prints one PASS/FAIL line per step:
wrong admin token refused, session opened, issue refused without a session, licence issued, token
verified against the public key compiled into the app, status active, phone activates, second
phone refused, retried issue returns the same token, list shows it without re-serving the token,
revoke, status revoked, activation after revocation refused. Any FAIL is a real problem, not a
flaky check.

## What changed from Firebase, and why

* **Storage.** The handlers were written against Firestore documents. D1 is SQL, so `worker/src/db.js`
  stores each document whole as JSON in one table and answers the three calls the handlers make:
  fetch by id, list a collection newest-first, find by one field. The handlers themselves moved
  unchanged, which is why the contract did not move.
* **No transactions.** Firestore gave licence issuance a read-decide-write nothing could
  interleave with. D1 has no interactive transactions, so the two places that relied on it use one
  conditional statement each: `insertIfAbsent` for the idempotency marker (exactly one retry wins)
  and `bindDeviceIfUnbound` for activation (exactly one phone binds). Both are stronger than the
  transaction they replace, because a single statement cannot interleave at all.
* **Admin token check.** PBKDF2 became HMAC-SHA256. The admin token is a long random string, not a
  password someone chose, so there is no dictionary to slow down; what matters is that the server
  stores no copy of it and compares in constant time.
* **Client address.** `req.ip` became `CF-Connecting-IP`, which Cloudflare sets at the edge and
  overwrites if a caller sends one. `X-Forwarded-For` is caller-controlled and would let a script
  mint a fresh rate-limit bucket per request.
* **Retention.** Firestore TTL policies became the daily cron: sessions, throttle counters, audit
  rows and request markers all carry `expireAt`, and `pruneExpired` deletes what has passed.

## Limits worth knowing

The free plan allows 100,000 Worker requests per day and D1 allows 5 GB per database, 5 million
rows read per day and 100,000 rows written per day. For scale: a shop with one licence calls
`/v1/license/status` every six hours, and the admin app is used in bursts. A thousand shops would
use roughly 8,000 requests a day, well under the ceiling. The number to watch is D1 rows read: the
licence list reads up to 100 documents per open of the admin list.

## Rolling back

The Firebase functions were left in place and untouched. Pointing the app's backend URL back at the
old host returns every phone to the previous backend; nothing in this repo has to be reverted for
that. Licences issued on either backend are valid on both, because the signing key and the token
format are the same.
