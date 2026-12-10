# Licence issuance: runbook

> **The live backend is a Cloudflare Worker.** This runbook describes the Firebase functions,
> which are kept as the fallback. For the deployed backend see
> [worker-backend.md](worker-backend.md): the same token format and the same routes, different
> deploy steps and different secrets.

Licence tokens are signed on the server. The app verifies them and cannot create them. This file
is the operator side: the two secrets, the key they come from, the deploy order and how to check
it worked.

## What you need before starting

| | |
| --- | --- |
| Master Admin Token | the secret the admin types on the licence screen. It lives in the vault entry **`smsf master admin token`** (password field). Never paste it into a chat, a file or a commit. |
| Signing key | in the delivery file the owner holds, together with the public key and the verifier. It goes straight into Secret Manager and nowhere else. |
| Firebase CLI | `npm i -g firebase-tools`, then `firebase login` (or `firebase login:ci` and export `FIREBASE_TOKEN`) |
| Deploy rights | the deploy needs a Google account or service account with permission on the project. CI cannot deploy: it holds no Firebase credential. |

## Secrets

| Secret | What it is | Where it comes from |
| --- | --- | --- |
| `LICENSE_SIGNING_KEY` | ECDSA P-256 private key (PKCS8 PEM) that signs `HF1.` tokens | the owner's delivery file, see below |
| `ADMIN_TOKEN_VERIFIER` | PBKDF2-SHA256 verifier for the Master Admin Token | the same delivery file, or `scripts/make-admin-verifier.mjs` from the token |
| `CHANNEL_SECRET_KEY` | AES key that protects Telegram bot tokens at rest | unchanged from the previous release |

Neither of the first two is ever written into the repository, the APK or a chat message.

## The signing key

The project has one signing pair, generated on 2026-12-10:

| | |
| --- | --- |
| Algorithm | ECDSA P-256 (prime256v1), SHA-256, DER signatures |
| Public key SHA-256 | `CC:47:B3:D3:23:5B:E2:DD:AA:C8:A0:C1:4F:0D:02:7B:D6:35:FB:CA:B9:90:C3:8F:65:DB:2B:5E:50:8A:40:28` |
| Private key | the owner's delivery file, and Secret Manager `LICENSE_SIGNING_KEY` |
| Public key | compiled into the app (`PUB_MASK_HEX` / `PUB_XOR_HEX` in `OfflineTokenEngine.kt`) |

There is no older key in play. The repository has no releases and no tags, so no phone in the
field is pinned to a previous pair and there is no dual-key window to build. A build from `main`
trusts exactly the pair above.

To load it (the delivery file holds the PEM between the PRIVATE KEY markers):

```bash
# save that PEM block as private.pem, then
firebase functions:secrets:set LICENSE_SIGNING_KEY < private.pem
rm private.pem

openssl ec -in private.pem -pubout -outform DER | openssl dgst -sha256
# must print cc47b3d3235be2ddaac8a0c14f0d027bd635fbcab990c38f65db2b5e508a4028
```

If that fingerprint is not the one in the table above, the private key does not belong to the
public key in the app: stop and do not deploy, because every token it signs would be rejected by
every phone.

## The admin token

The Master Admin Token was generated fresh with the key pair and stored in the vault entry
`smsf master admin token`. The server never sees the token itself, only the PBKDF2 verifier:

```bash
firebase functions:secrets:set ADMIN_TOKEN_VERIFIER   # paste the pbkdf2$... line
```

The verifier is in the delivery file next to the key. To rebuild it from the token instead:

```bash
cd functions
node scripts/make-admin-verifier.mjs        # paste the token, then Ctrl-D
```

It cannot be turned back into the token. The token is compared after normalisation (uppercase
A-Z0-9, Arabic-Indic digits mapped, dashes and spaces dropped), so it does not matter whether it
is pasted into the app with dashes.

## Deploy in one command

```bash
./scripts/deploy.sh --project <firebase-project-id>
```

That is the whole deploy: it runs the same functions lint and tests CI runs, then
deploys `functions` and `firestore:rules` to the project, and writes
`.firebaserc` so later deploys are just `./scripts/deploy.sh`. The project id is
in the Firebase console URL (`console.firebase.google.com/project/<id>/...`).

It needs one credential in the environment: `GOOGLE_APPLICATION_CREDENTIALS`
pointing at a service-account JSON, or `FIREBASE_TOKEN`, or an interactive
`firebase login`. It deliberately does not touch secrets, because the signing key
must never pass through a command line; the three secrets in the next section are
set once, by hand, with `firebase functions:secrets:set`.

After it finishes, run the checks in "Checking it worked" below. A deploy is not
done when the CLI says so; it is done when one licence comes back signed.

## Deploy order

1. `firebase deploy --only functions` — the backend signs tokens and accepts admin sessions.
2. Build and install the new APK on the admin phone.
3. Issue one licence from the new build and check the next section.

Rolling the app out first would leave the admin phone unable to sign in (its build asks for a
session the old backend does not serve), so the backend goes first.

## Checking it worked

Run these against the deployed backend with the Master Admin Token in a shell variable that you
clear afterwards (`unset ADMIN_TOKEN`). `BASE` is the deployed function URL, without a trailing
slash.

```bash
# 1. Admin login. A good answer is {"ok":true,"session":"...","expiresAtMs":...}.
SESSION=$(curl -s -X POST "$BASE/v1/admin/session" \
  -H 'content-type: application/json' \
  -d "{\"adminToken\":\"$ADMIN_TOKEN\"}" | jq -r '.session')
test -n "$SESSION" && echo "session ok"

# 2. Issue a licence for a test device. requestId makes the call safe to repeat.
curl -s -X POST "$BASE/v1/admin/license/issue" \
  -H "x-hisn-session: $SESSION" -H 'content-type: application/json' \
  -d '{"label":"فحص الإصدار","deviceBound":true,"targetDeviceId":"DEV-ABCD-EFGH-JKMN",
       "durationDays":30,"requestId":"manual-check-0001"}' | jq .
```

A good issue answer carries `"ok": true`, a `token` starting with `HF1.`, `tokenHash`, and an
`expiresAtMs` about 30 days out. Send the token through the checker, which verifies it against the
public key compiled into the app:

```bash
echo "$TOKEN" | node functions/scripts/check-issued-token.mjs
# {"valid":true,"issuedAt":"...","expiresAt":"...","deviceBound":true,"deviceHash":"..."}
```

Then the parts a phone exercises:

- **Activation:** entering that token on the matching phone activates it, and
  `POST /v1/license/status` with `{token, deviceId}` answers `active`. A token for a different
  device id answers `WrongDevice` in the app, which is the point of binding.
- **Revocation still bites:** `POST /v1/admin/license/revoke` with the `tokenHash`, then
  `POST /v1/license/status` answers `revoked`, and the shop's dashboard shows the revoked verdict
  after the next heartbeat.
- **Idempotency:** repeat the exact issue call from step 2 with the same `requestId`. A good answer
  is `"ok": true, "duplicate": true` with the same `token`, and the licence list still holds one
  row for it, not two.
- **Admin login failures:** a wrong token answers 401 with "كلمة مرور الأدمن غير صحيحة" and issues
  no session; ten wrong attempts from one address inside ten minutes answer 429.
- **Session expiry:** after 30 minutes the next admin call answers 401 and the app asks for the
  token again. Nothing is lost; the screen just needs the login.
- **Bad deploy signs nothing:** with `LICENSE_SIGNING_KEY` missing, issuance answers 503
  "مفتاح التوقيع غير مهيأ على السيرفر" instead of a token.

Finally, clean up so no test licence is left active: revoke it, then remove the row with the
delete status of the same endpoint.

```bash
curl -s -X POST "$BASE/v1/admin/license/revoke" \
  -H "x-hisn-session: $SESSION" -H 'content-type: application/json' \
  -d "{\"tokenHash\":\"$TOKEN_HASH\",\"status\":\"delete\"}"
unset ADMIN_TOKEN SESSION
```

## Firestore housekeeping

Five collections grow with use. Add TTL policies on their `expireAt` field in the console
(Firestore > TTL):

| Collection | Written by | TTL |
| --- | --- | --- |
| `admin_sessions` | one doc per admin login | `expireAt` = login + 30 min |
| `admin_auth_throttle` | failed admin logins, per source | `expireAt` = last failure + 20 min |
| `license_requests` | one doc per issued licence, keyed by `requestId` | `expireAt` = issue + 30 days |
| `api_rate_limits` | per-minute counters for the public routes | `expireAt` = window start + 2 windows |
| `audit_log` | one doc per admin action that changes state | `expireAt` = action + 180 days |

`license_requests` is the idempotency record: a retry with the same `requestId` is answered with
the token already issued instead of a second licence. Its TTL is the window in which that promise
holds, which is why it is measured in weeks rather than minutes.

`audit_log` is the answer to "who issued this licence". It records the action, a truncated hash of
the admin session (never the session or the token), the caller address, the licence hash and a
small detail object. Nothing in it can be replayed.

`replay_nonces` is unchanged and already carries an `expireAt`.

## Rotating the key

Rotating means a new pair and a new build, because the public half is compiled into the app.

1. Generate a P-256 pair and keep the private half offline.
2. Replace `PUB_MASK_HEX` / `PUB_XOR_HEX` in `OfflineTokenEngine.kt` with the new public key (a
   random mask XOR the DER bytes). `functions/licenseToken.test.js` reads those constants from the
   app source, so the suite fails if the app and the backend disagree.
3. `firebase functions:secrets:set LICENSE_SIGNING_KEY` with the new private key and redeploy.
4. Build and install the new APK, then issue one licence and run the check in the previous
   section.

Every licence issued by the old key stops verifying once the new build is installed, because the
old public key is no longer compiled in. That is why rotation is a release, not a switch.

Treat a leaked private key as a rotation now: anyone holding it can sign tokens for any phone for
any duration, and the heartbeat will happily call them active until the licence is revoked.

## History: the key that used to ship in the app

Until 2026-12-10 the app carried the signing key itself, encrypted under the admin token, and
signed licences offline. That key is retired: it is not in the app, not in Secret Manager, and
nothing verifies against it. `scripts/export-signing-key.mjs` remains in the repository only as a
record of how such a blob can be recovered; it is not part of any live procedure.

## Where things live

| Thing | Location |
| --- | --- |
| Signing key | Secret Manager, secret `LICENSE_SIGNING_KEY` |
| Admin token verifier | Secret Manager, secret `ADMIN_TOKEN_VERIFIER` |
| Master Admin Token itself | the vault entry `smsf master admin token`, nowhere else |
| Private key and verifier backup | the owner's delivery file (private, offline) |
| Token signing and validation | `functions/licenseToken.js` (+ tests) |
| Issue flow, idempotency marker, audit line | `functions/licenseIssue.js` (+ tests) |
| Admin session and throttle | `functions/adminAuth.js` (+ tests) |
| Admin action audit trail | `functions/audit.js` (+ tests) |
| Public-route rate limiting | `functions/rateLimit.js` (+ tests) |
| App-side session rules | `app/src/main/java/com/example/security/AdminSessionPolicy.kt` |
| Issue-request rules | `app/src/main/java/com/example/security/LicenseIssuePolicy.kt` |
| Public key the app trusts | `OfflineTokenEngine` (`PUB_MASK_HEX` / `PUB_XOR_HEX`) |
