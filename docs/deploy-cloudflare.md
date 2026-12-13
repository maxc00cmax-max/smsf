# Deploying the licence API to Cloudflare

This is the runbook for putting the licence backend online without Firebase. It assumes you have
never used `wrangler`. Read it top to bottom once before running anything.

The backend is the code in `worker/`: one Cloudflare Worker plus one D1 database. It speaks the same
API as the old Firebase functions, so the app does not change.

**Cost: nothing.** The Workers Free plan needs no payment method, and D1's free allowance is inside
it. The limits are at the end of this file.

## What you need before you start

| | |
| --- | --- |
| A Cloudflare account | Free plan. No card. |
| Node.js 18 or newer | `node --version`. `wrangler` runs through `npx`, so nothing to install globally. |
| A Cloudflare API token | Only if you are deploying from a machine or CI, not from `wrangler login`. Scopes are below. |
| The licence signing key | The ECDSA P-256 private key (PKCS#8 PEM) for `HF1.` tokens. It lives in the vault entry `smsf licence signing key (ECDSA P-256, new 2026-12-10)` and in the owner's delivery file. It is never in this repository. |
| The Master Admin Token | The string the admin types to open the panel. It lives in the vault entry `smsf master admin token`. |

If you would rather log in interactively than use a token, `npx wrangler login` opens a browser and
stores a session locally. That is fine on your own machine; CI needs the token.

### The API token, if you use one

Cloudflare dashboard, My Profile, API Tokens, Create Token, Custom token:

| Permission | Why |
| --- | --- |
| Account · Workers Scripts · Edit | to deploy the Worker |
| Account · D1 · Edit | to create the database and apply the schema |
| Account · Account Settings · Read | so `wrangler` can find the account |

No zone permissions. No account-wide "All accounts" scope unless you have several accounts.

## Step 1: create the database

From the repository root:

```bash
npx wrangler d1 create hisn_sms
```

It prints a `database_id`. Put that id in `worker/wrangler.toml` where it says `database_id`, or
check whether the id already there belongs to your account. The id in the repository belongs to
whoever created the database first; on a new account it will be different.

## Step 2: create the table

```bash
cd worker
npm run schema
```

That runs `wrangler d1 execute hisn_sms --remote --file schema.sql`. It creates one table, `docs`.
Running it twice is safe.

## Step 3: set the three secrets

Secrets are set once and then live in Cloudflare. They are not in `wrangler.toml`, not in git, and
not in the app. `wrangler secret put NAME` reads the value from stdin, so the value never appears in
your shell history or in `ps`.

**A. The licence signing key.** From a file that holds the PEM, so the key is never typed:

```bash
npx wrangler secret put LICENSE_SIGNING_KEY < /path/to/licence-signing-key.pem
```

The key must be the pair whose public half is already compiled into the app. If you deploy a
different key, every token you issue will be refused by every installed build with "bad signature",
and no phone will activate. Check before you deploy: the public half of this key must match the
public key in `OfflineTokenEngine.kt` (see `docs/licence-issuance.md`).

**B. The admin token verifier.** Derived from the Master Admin Token, never the token itself:

```bash
read -rs ADMIN_TOKEN            # paste the Master Admin Token, it does not echo
printf '%s' "$ADMIN_TOKEN" | node worker/scripts/make-admin-hmac.js | npx wrangler secret put ADMIN_TOKEN_HMAC
unset ADMIN_TOKEN
```

The script prints `<keyHex>:<tagHex>`: a fresh HMAC key and the tag for that token. Cloudflare keeps
the tag, never the token. Running this again mints a new key and **invalidates every open admin
session**; that is the way to kick everyone out, not a thing to do casually.

**C. The channel key.** Protects Telegram bot tokens at rest:

```bash
openssl rand -base64 32 | npx wrangler secret put CHANNEL_SECRET_KEY
```

Keep a copy of this one somewhere you will find it. Changing it makes the stored bot tokens
unreadable, and every shop has to reconnect its bot.

Never create a `.dev.vars` file with these values inside the repository. It is ignored by git, but a
mistake there is one `git add -f` away from a leak.

## Step 4: run the tests before you deploy

```bash
cd worker
npm test
```

That is the same suite CI runs. If it is red, stop.

## Step 5: deploy

```bash
cd worker
npm run deploy
```

The first deploy prints the URL, which looks like:

```
https://hisn-sms-api.<your-account>.workers.dev
```

That is the address the app needs. `workers_dev = true` in `wrangler.toml` is what makes the
`workers.dev` address exist; a custom domain later is optional.

## Step 6: prove it works, do not assume

Three checks, in order. The third is the only one that proves anything to a shop.

**1. The public route answers.**

```bash
curl -s https://hisn-sms-api.<your-account>.workers.dev/v1/support
```

You should get JSON with `"ok":true` and the support button settings. A 404 means the route did not
deploy; a 500 means the database is not reachable, and the reason is in `npx wrangler tail`.

**2. The admin token is accepted.**

```bash
read -rs ADMIN_TOKEN
curl -s -X POST https://hisn-sms-api.<your-account>.workers.dev/v1/admin/session \
  -H 'content-type: application/json' \
  --data "$(printf '{"adminToken":"%s"}' "$ADMIN_TOKEN")"
unset ADMIN_TOKEN
```

You should get `"ok":true`, a `session` string and an `expiresAtMs`. If you get an error, the
`ADMIN_TOKEN_HMAC` secret does not match the token you typed: redo step 3B.

**3. The app activates a licence end to end.** On the phone: open the app, put the URL in, open the
admin panel with the Master Admin Token, issue a licence for one day, copy it, and activate it on a
second phone or after clearing data. If that works, the backend is real. Nothing before this step
proves it.

## Step 7: point the app at it

Two ways, and you want the first one for anything you hand to a shop.

- Bake it in at build time: `./gradlew assembleRelease -PlicenseGate=false -PCLOUD_BACKEND_URL=https://hisn-sms-api.<account>.workers.dev`. The release workflow can carry it as an environment variable of the same name.
- Or type it in the app on the admin screen, which saves it on that phone only.

The app refuses a URL that is not https, that has a port other than 443, that has a query or
fragment, or that points at a bare IP address. A `workers.dev` address passes all of that.

## Free plan limits that matter

| | |
| --- | --- |
| Requests | 100,000 per day. The app's heartbeat is every 6 hours per phone, so 100 shops is about 400 a day. |
| CPU time | **10 ms per request.** Signing a licence is one ECDSA P-256 signature, well under a millisecond, and the database and Telegram calls are I/O which does not count. |
| D1 rows read | 5 million per day |
| D1 rows written | 100,000 per day |
| D1 storage | 5 GB per account, 500 MB per database, 10 databases |
| Cron triggers | 5 per account; this worker uses 1 (03:17 UTC daily retention sweep) |
| Workers Logs | 0.5 GB per day included, 7 days retention, and on Free Cloudflare stops ingesting at the cap rather than charging |

**If a request throws a 1102, that is the CPU limit**, not a bug in the code. Look at
`npx wrangler tail` and the Workers Logs for that request, and if it is the signing route, the fix is
the Workers Paid plan at $5 a month. Nothing else in this worker is close to a limit at a few
hundred shops.

## Undoing a bad deploy

- Previous version back: `npx wrangler rollback` (and check with `npx wrangler deployments list`).
- Database back in time: `npx wrangler d1 time-travel restore hisn_sms --timestamp=<unix-seconds>`. Free plan keeps 7 days of point-in-time recovery.
- Never `wrangler d1 delete` to "start clean": that destroys every licence, session and audit row, and every shop's phone stops being able to check in.

## What not to do

- Do not put any secret in `wrangler.toml`, a commit, a chat message, or an app build.
- Do not deploy a signing key that does not match the public key in the app.
- Do not re-mint `ADMIN_TOKEN_HMAC` unless you intend to end every admin session.
- Do not change `CHANNEL_SECRET_KEY` unless every shop is ready to reconnect its bot.
